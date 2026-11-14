package io.hyperraft.runtime.state;

import io.hyperraft.core.command.Command;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.rpc.WriteRpcCodec;
import java.util.function.BooleanSupplier;

/**
 * Owns one bounded local write result from pre-append reservation to terminal release.
 *
 * <p>The protocol owner binds before durable append. The State stripe encodes a matching
 * result; the State owner signals its mailbox after publishing applied progress.
 * No future or user callback runs from this object. Closing waiting state never cancels committed business apply.
 */
public final class WriteApplication implements AutoCloseable {
    public enum State {
        WAITING,
        READY,
        ENCODE_FAILED,
        CLOSED
    }

    private final PendingApplyResults owner;
    private final ApplyResultNotification notification = new ApplyResultNotification();
    private final long deadline;
    private final BooleanSupplier eligible;
    private LogEntry entry;
    private State state = State.WAITING;
    private byte[] bytes;

    /**
     * Prepares local result types without reserving credit or creating a business result.
     */
    static void initialize() {
        ApplyResultNotification.initialize();
        State.values();
    }

    WriteApplication(PendingApplyResults owner, long deadline, BooleanSupplier eligible) {
        this.owner = owner;
        this.deadline = deadline;
        this.eligible = eligible;
    }

    /**
     * Called before this exact index/term/payload can become visible to committed apply.
     */
    public synchronized void bind(LogEntry value) {
        if (state == State.CLOSED) {
            return;
        }
        if (entry != null) {
            throw new IllegalStateException("write already bound");
        }
        owner.bind(value, this);
        entry = value;
    }

    synchronized <R> void applied(Command<R> command, R result, CommandCodec codec) {
        if (state != State.WAITING || System.nanoTime() >= deadline || !eligible.getAsBoolean()) {
            return;
        }
        try {
            byte[] encoded = codec.encodeResult(command, result);
            if (encoded == null || encoded.length > WriteRpcCodec.MAX_RESULT_BYTES) {
                throw new IllegalArgumentException("write result exceeds bound");
            }
            bytes = encoded.clone();
            state = State.READY;
        } catch (RuntimeException failure) {
            state = State.ENCODE_FAILED;
        }
    }

    /**
     * Subscribes one nonblocking infrastructure mailbox signal.
     *
     * <p>The signal may run on a State or protocol owner and must only enqueue
     * work. Client callbacks and result delivery belong to the receiving worker.
     * A publication preceding subscription is delivered immediately.
     * Later publications may signal again; the receiver owns coalescing and
     * exactly-once terminal delivery. Closure prevents subsequent signals.
     */
    public void onCompletion(Runnable signal) {
        notification.subscribe(signal);
    }

    void published() {
        notification.publish();
    }

    /**
     * Reports that Apply progress or a terminal invalidation has been published.
     * The response owner must still validate term, deadline and result state.
     */
    public boolean completionPublished() {
        return notification.published();
    }

    public synchronized State state() {
        return state;
    }

    public synchronized byte[] bytes() {
        if (state != State.READY) {
            throw new IllegalStateException("write result not ready");
        }
        return bytes.clone();
    }

    @Override
    public synchronized void close() {
        if (state != State.CLOSED) {
            notification.close();
            state = State.CLOSED;
            bytes = null;
            owner.release(entry, this);
            entry = null;
        }
    }
}
