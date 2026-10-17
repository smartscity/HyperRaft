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
 * result; only the RPC poller observes it after applied progress. No future or user callback
 * runs from this object. Closing waiting state never cancels committed business apply.
 */
public final class WriteApplication implements AutoCloseable {
    public enum State {
        WAITING,
        READY,
        ENCODE_FAILED,
        CLOSED
    }

    private final PendingApplyResults owner;
    private final long deadline;
    private final BooleanSupplier eligible;
    private LogEntry entry;
    private State state = State.WAITING;
    private byte[] bytes;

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
            state = State.CLOSED;
            bytes = null;
            owner.release(entry, this);
            entry = null;
        }
    }
}
