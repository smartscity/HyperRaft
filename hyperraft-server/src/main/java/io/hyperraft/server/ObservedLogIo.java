package io.hyperraft.server;

import io.hyperraft.observability.metric.StorageIoObservation;
import io.hyperraft.storage.log.LogIoObserver;

import java.util.Objects;

/**
 * Adapts storage-owned physical I/O facts to node-level metrics.
 */
final class ObservedLogIo implements LogIoObserver {
    private final StorageIoObservation observation;

    ObservedLogIo(StorageIoObservation observation) {
        this.observation = Objects.requireNonNull(observation, "observation");
    }

    @Override
    public void forced(long durationNanos) {
        observation.forced(durationNanos);
    }

    @Override
    public void wrote(long bytes) {
        observation.wrote(bytes);
    }

    @Override
    public void rotated() {
        observation.rotated();
    }

    @Override
    public void truncated(long bytes) {
        observation.truncated(bytes);
    }
}
