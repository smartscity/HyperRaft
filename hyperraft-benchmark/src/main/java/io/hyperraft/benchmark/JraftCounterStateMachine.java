package io.hyperraft.benchmark;

import com.alipay.sofa.jraft.Closure;
import com.alipay.sofa.jraft.Iterator;
import com.alipay.sofa.jraft.Status;
import com.alipay.sofa.jraft.core.StateMachineAdapter;
import com.alipay.sofa.jraft.error.RaftException;
import java.nio.ByteBuffer;
import java.util.concurrent.CompletableFuture;

/**
 * Adapts JRaft committed entries to the shared Counter business state.
 *
 * <p>Only JRaft's FSM thread mutates the counter. Completion wakes the bounded
 * RPC worker after application; it never performs network I/O on the FSM thread.
 */
final class JraftCounterStateMachine extends StateMachineAdapter {
    private final CounterValue counter = new CounterValue();
    private final CounterCodec codec = new CounterCodec();
    private volatile long leaderTerm;
    private volatile String failure;

    @Override
    public void onApply(Iterator iterator) {
        while (iterator.hasNext()) {
            try {
                ByteBuffer input = iterator.getData().duplicate();
                if (input.remaining() < 12 || input.remaining() > 16384) {
                    throw new IllegalArgumentException("counter payload outside bounds");
                }
                byte[] bytes = new byte[input.remaining()];
                input.get(bytes);
                var command = (BenchmarkCluster.IncrementCommand) codec.decode(bytes);
                long value = counter.increment(command.delta());
                if (iterator.done() instanceof Completion completion) {
                    completion.applied(value);
                }
                iterator.next();
            } catch (RuntimeException invalid) {
                failure = invalid.toString();
                iterator.setErrorAndRollback(1, new Status(5, "counter application failed"));
                return;
            }
        }
    }

    @Override
    public void onLeaderStart(long term) {
        leaderTerm = term;
    }

    @Override
    public void onLeaderStop(Status status) {
        leaderTerm = 0;
    }

    @Override
    public void onError(RaftException error) {
        failure = error.toString();
    }

    long value() {
        return counter.value();
    }

    long leaderTerm() {
        return leaderTerm;
    }

    String failure() {
        return failure;
    }

    /**
     * One accepted task's apply result; native errors never become successes.
     */
    static final class Completion implements Closure {
        private final CompletableFuture<Long> result = new CompletableFuture<>();

        void applied(long value) {
            result.complete(value);
        }

        CompletableFuture<Long> result() {
            return result;
        }

        @Override
        public void run(Status status) {
            result.completeExceptionally(new IllegalStateException(
                    "native task did not complete through Counter apply: " + status));
        }
    }
}
