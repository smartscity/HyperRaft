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

    static boolean batchPolicy() {
        return Boolean.getBoolean("hyperraft.experimental.batchPolicy");
    }
}
