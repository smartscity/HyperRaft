package io.hyperraft.runtime.state;

import io.hyperraft.transport.rpc.AdminReplicaState;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Publishes immutable State-owner progress independently of Replica sampling.
 *
 * <p>The State owner publishes before each local result notification, after a
 * batch, or on a lifecycle transition. Publication stores the original clock
 * values without formatting or constructing the administrative wire view.
 * Readers capture one immutable publication before projecting that view; reading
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
        long nextRevision = Math.incrementExact(revision);
        snapshot = new Snapshot(nextRevision, Instant.now(), System.nanoTime(),
                appliedIndex, status);
        revision = nextRevision;
    }

    AdminReplicaState.Apply sample() {
        Snapshot value = snapshot;
        return value.sample(incarnation);
    }

    /**
     * Retains the original publication identity and clocks across reader races.
     *
     * <p>Index and status validation remains on publication. ISO timestamp and
     * administrative DTO validation belong to the reader's projection instead
     * of the serial business Apply path.
     */
    private record Snapshot(long revision, Instant observedAt, long atNanos,
                            long appliedIndex, ApplyStatus status) {
        private Snapshot {
            Objects.requireNonNull(observedAt, "observedAt");
            Objects.requireNonNull(status, "status");
            if (revision < 1 || appliedIndex < 0) {
                throw new IllegalArgumentException("invalid apply sample");
            }
        }

        private AdminReplicaState.Apply sample(UUID incarnation) {
            return new AdminReplicaState.Apply(incarnation, revision, observedAt.toString(),
                    TimeUnit.NANOSECONDS.toMillis(Math.max(0, System.nanoTime() - atNanos)),
                    appliedIndex, status.name());
        }
    }
}
