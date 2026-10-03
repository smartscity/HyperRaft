package io.hyperraft.runtime.recovery;

/**
 * Identifies why a local Replica cannot safely enter the Raft protocol.
 *
 * <p>The index is zero for failures outside an individual log position. A failed
 * recovery must abort Server assembly before peer or client admission starts.
 */
public final class RecoveryFailure extends IllegalStateException {
    public enum Reason {
        METADATA_CORRUPTION,
        LOG_CORRUPTION,
        MISSING_COMMITTED_ENTRY,
        UNSAFE_COMMITTED_BOUNDARY,
        COMMAND_DECODE_FAILURE,
        STATE_REPLAY_FAILURE,
        STORAGE_IO_FAILURE,
        SNAPSHOT_CORRUPTION,
        SNAPSHOT_BOUNDARY_CONFLICT,
        SNAPSHOT_RESTORE_FAILURE,
        MEMBERSHIP_CORRUPTION
    }

    private final Reason reason;
    private final long index;

    public RecoveryFailure(Reason reason, long index, Throwable cause) {
        super(reason + (index > 0 ? " at index " + index : ""), cause);
        this.reason = reason;
        this.index = index;
    }

    public RecoveryFailure(Reason reason, long index) {
        this(reason, index, null);
    }

    public Reason reason() {
        return reason;
    }

    public long index() {
        return index;
    }
}
