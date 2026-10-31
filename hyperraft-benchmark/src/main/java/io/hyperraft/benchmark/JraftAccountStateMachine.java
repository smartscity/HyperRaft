package io.hyperraft.benchmark;

import com.alipay.sofa.jraft.Closure;
import com.alipay.sofa.jraft.Iterator;
import com.alipay.sofa.jraft.Status;
import com.alipay.sofa.jraft.core.StateMachineAdapter;
import com.alipay.sofa.jraft.error.RaftException;
import io.hyperraft.benchmark.account.AccountCodec;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.benchmark.account.AccountStateMachine;
import io.hyperraft.core.command.Command;
import java.util.concurrent.CompletableFuture;

/**
 * Applies the shared account codec and business state on JRaft's FSM owner.
 *
 * <p>Leader and Followers always decode the committed bytes. A completion carries
 * encoded results only after business application; native errors remain failures.
 */
final class JraftAccountStateMachine extends StateMachineAdapter {
    private final String diagnosticNode;
    private final AccountStateMachine account;
    private final CommandCodec codec;
    private volatile long term;
    private volatile String failure;

    JraftAccountStateMachine(long balance, String node) {
        this(balance, node, new AccountCodec());
    }

    JraftAccountStateMachine(long balance, String node, CommandCodec codec) {
        this.codec = codec;
        diagnosticNode = node;
        account = new AccountStateMachine(balance, node);
    }

    @Override
    public void onApply(Iterator iterator) {
        while (iterator.hasNext()) {
            try {
                var data = iterator.getData().duplicate();
                if (data.remaining() < 1 || data.remaining() > 32768) {
                    throw new IllegalArgumentException("account payload bounds");
                }
                byte[] bytes = new byte[data.remaining()];
                data.get(bytes);
                var command = codec.decode(bytes);
                if (command instanceof io.hyperraft.benchmark.account.AccountModel.Request request) {
                    io.hyperraft.benchmark.diagnostics.AccountStageTrace.emit("BIND", diagnosticNode,
                            request.id(), iterator.getIndex(), iterator.getIndex(), 0, 0);
                }
                apply(command, iterator.done());
                iterator.next();
            } catch (RuntimeException invalid) {
                failure = invalid.toString();
                iterator.setErrorAndRollback(1, new Status(5, "account apply failed"));
                return;
            }
        }
    }

    private <R> void apply(Command<R> command, Closure done) {
        R result = account.apply(command);
        if (done instanceof Completion completion) {
            completion.result.complete(codec.encodeResult(command, result));
        }
    }

    @Override
    public void onLeaderStart(long value) {
        term = value;
    }

    @Override
    public void onLeaderStop(Status status) {
        term = 0;
    }

    @Override
    public void onError(RaftException error) {
        failure = error.toString();
    }

    AccountStateMachine account() {
        return account;
    }

    long term() {
        return term;
    }

    String failure() {
        return failure;
    }

    /**
     * One native task receipt; a callback without applied bytes is never success.
     */
    static final class Completion implements Closure {
        final CompletableFuture<byte[]> result = new CompletableFuture<>();

        @Override
        public void run(Status status) {
            result.completeExceptionally(new IllegalStateException("UNKNOWN_OUTCOME: JRaft task " + status));
        }
    }
}
