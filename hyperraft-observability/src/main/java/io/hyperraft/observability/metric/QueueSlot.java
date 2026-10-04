package io.hyperraft.observability.metric;

/**
 * One bounded queue's contribution to a node-aggregated queue family.
 *
 * <p>Its owner records successful admission, consumption, rejection, and
 * terminal clearing at the queue boundary. Closing removes its capacity and
 * any remaining depth when a Group is unhosted.
 */
public interface QueueSlot extends AutoCloseable {
    QueueSlot DISABLED = new QueueSlot() {
        @Override public void admitted() {}
        @Override public void drained() {}
        @Override public void cleared(long count) {}
        @Override public void rejected() {}
        @Override public void close() {}
    };

    void admitted();

    void drained();

    void cleared(long count);

    void rejected();

    @Override
    void close();
}
