package io.hyperraft.observability;

import java.util.concurrent.CompletionStage;
import java.util.function.Supplier;

/**
 * Binds an opt-in benchmark attempt to its existing synchronous RPC submission.
 *
 * <p>The thread-local exists only inside {@link #execute}; it is always restored
 * before returning. The future callback retains one span until completion, with
 * no global request map and no changes to bytes, retries or result semantics.
 */
public final class ClientAttemptTrace {
    private static final ThreadLocal<DiagnosticSpan> CURRENT = new ThreadLocal<>();

    private ClientAttemptTrace() {
    }

    public static <R> CompletionStage<R> execute(String group, Supplier<CompletionStage<R>> action) {
        if (!DiagnosticSpan.enabled()) {
            return action.get();
        }
        var span = DiagnosticSpan.start("CLIENT_EXECUTE", "client", group, 0, 0);
        var previous = CURRENT.get();
        CURRENT.set(span);
        try {
            var result = action.get();
            return result.whenComplete((value, failure) -> span.close());
        } catch (RuntimeException | Error failure) {
            span.close();
            throw failure;
        } finally {
            if (previous == null) {
                CURRENT.remove();
            } else {
                CURRENT.set(previous);
            }
        }
    }

    public static void bind(long requestId) {
        if (DiagnosticSpan.enabled()) {
            var span = CURRENT.get();
            if (span != null) {
                span.bindRequest(requestId);
            }
        }
    }
}
