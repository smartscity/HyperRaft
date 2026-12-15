package io.hyperraft.runtime.replica;

/**
 * Startup selection for internal scheduling experiments. The assembler and
 * flows consult these options only for a pipeline-capable storage owner.
 */
final class WriteTuning {
    private WriteTuning() {}

    static boolean adaptiveAck() {
        return Boolean.getBoolean("hyperraft.experimental.adaptiveAck");
    }

    static boolean followerCoalescing() {
        return Boolean.getBoolean("hyperraft.experimental.followerCoalescing");
    }

    /**
     * Only a qualified older prefix can use the configured carrier rule.
     * DUE respects the same admission deadline as an ordinary append.
     */
    static AppendMailbox.Seal carrier(ReplicaStorage storage) {
        if (storage.commitSharing()) {
            return AppendMailbox.Seal.DUE;
        }
        return storage.pipeline() && Boolean.getBoolean("hyperraft.experimental.batchPolicy")
                ? AppendMailbox.Seal.COMMIT_CARRIER : AppendMailbox.Seal.FULL;
    }

    static boolean multiReserve() {
        return Boolean.getBoolean("hyperraft.experimental.multiReserve");
    }

    static boolean commitSharing() {
        return Boolean.getBoolean("hyperraft.experimental.commitSharing");
    }

    static boolean pairedAcks() {
        return Boolean.getBoolean("hyperraft.experimental.pairedAcks");
    }

    static boolean commitCarry() {
        return Boolean.getBoolean("hyperraft.experimental.commitCarry");
    }
}
