package io.hyperraft.observability.metric;

/**
 * Read-only source for shared Server executors and State mailboxes.
 *
 * <p>Sampling runs on the node's observation worker, never on a protocol or
 * State owner. Depth is a point-in-time operational value, not an admission
 * decision.
 */
@FunctionalInterface
public interface ExecutorQueueSource {
    enum Lane {
        PROTOCOL("protocol_worker"),
        STATE("state_worker"),
        STATE_MAILBOX("state_work"),
        SNAPSHOT("snapshot_worker"),
        ADMIN("admin_worker");

        private final String label;

        Lane(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    @FunctionalInterface
    interface Consumer {
        void accept(Lane lane, int depth, int capacity, long rejections);
    }

    void sample(Consumer consumer);
}
