package io.hyperraft.runtime.state;

import io.hyperraft.transport.rpc.AdminReplicaState;
import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Publishes immutable State-owner progress independently of Replica sampling.
 *
 * <p>Publication occurs after an apply batch or lifecycle transition. Reading
 * an old publication only increases its age and never refreshes its timestamp.
 */
final class ApplyProgressPublication {
    private final UUID incarnation = UUID.randomUUID();
    private volatile Snapshot snapshot;
    private long revision;

    ApplyProgressPublication() {
        publish(0, ApplyStatus.RUNNING);
    }

    synchronized void publish(long appliedIndex, ApplyStatus status) {
        snapshot = new Snapshot(new AdminReplicaState.Apply(incarnation,
                Math.incrementExact(revision), Instant.now().toString(), 0,
                appliedIndex, status.name()), System.nanoTime());
        revision = snapshot.value().sampleRevision();
    }

    AdminReplicaState.Apply sample() {
        Snapshot value = snapshot;
        return new AdminReplicaState.Apply(value.value().incarnation(),
                value.value().sampleRevision(), value.value().observedAt(),
                TimeUnit.NANOSECONDS.toMillis(Math.max(0, System.nanoTime() - value.atNanos())),
                value.value().appliedIndex(), value.value().status());
    }

    private record Snapshot(AdminReplicaState.Apply value, long atNanos) {}
}
