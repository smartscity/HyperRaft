package io.hyperraft.transport.rpc;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * Immutable observation captured by one Replica owner.
 *
 * <p>Source age is computed inside the source process. Consumers add their
 * local elapsed time; they never compare monotonic clocks between Nodes.
 * Null progress means unavailable evidence, not index zero.
 */
public record AdminReplicaState(
        int schemaVersion, String clusterId, String groupId, String nodeId,
        UUID incarnation, long sampleRevision, String observedAt, long sourceAgeMillis,
        Role role, Lifecycle lifecycle, long term, String leaderId,
        Membership membership, Election election, Replication replication,
        Apply apply, Readiness readiness, String readinessReason) implements AdminPayload {

    public enum Role {
        LEARNER, FOLLOWER, CANDIDATE, LEADER, UNKNOWN
    }

    public enum Lifecycle {
        PREPARED, RUNNING, STOPPING, REMOVED, FAILED, UNKNOWN
    }

    public enum ElectionPhase {
        NONE, PRE_VOTE, PERSISTING, VOTING, UNKNOWN
    }

    public enum ReplicationPhase {
        SNAPSHOT_INSTALLING, LOG_CATCHING_UP, UNKNOWN
    }

    public enum Readiness {
        READY, NOT_READY, UNKNOWN
    }

    public enum Durability {
        SYNC_CONFIRMED, NON_SYNC, UNKNOWN
    }

    public AdminReplicaState {
        if (schemaVersion != 1 || sampleRevision < 1 || sourceAgeMillis < 0 || term < 0) {
            throw new IllegalArgumentException("invalid Replica sample version");
        }
        text(clusterId);
        text(groupId);
        text(nodeId);
        optionalText(leaderId);
        Objects.requireNonNull(incarnation, "incarnation");
        Instant.parse(observedAt);
        Objects.requireNonNull(role, "role");
        Objects.requireNonNull(lifecycle, "lifecycle");
        Objects.requireNonNull(membership, "membership");
        Objects.requireNonNull(election, "election");
        Objects.requireNonNull(replication, "replication");
        Objects.requireNonNull(readiness, "readiness");
        text(readinessReason);
        if (role == Role.LEARNER && !membership.learners().contains(nodeId)
                || (role == Role.LEADER || role == Role.CANDIDATE || role == Role.FOLLOWER)
                && !membership.voters().contains(nodeId)) {
            throw new IllegalArgumentException("inconsistent participation");
        }
        if (lifecycle == Lifecycle.PREPARED && (role != Role.LEARNER && role != Role.UNKNOWN
                || election.phase() != ElectionPhase.NONE)) {
            throw new IllegalArgumentException("prepared receiver cannot participate in election");
        }
        if (role == Role.CANDIDATE && (election.phase() != ElectionPhase.VOTING
                || !nodeId.equals(election.votedFor()))) {
            throw new IllegalArgumentException("candidate lacks durable self vote");
        }
    }

    /**
     * Adds elapsed source time without altering the captured observation.
     */
    public AdminReplicaState aged(long elapsedMillis) {
        return new AdminReplicaState(schemaVersion, clusterId, groupId, nodeId,
                incarnation, sampleRevision, observedAt, Math.addExact(sourceAgeMillis, elapsedMillis),
                role, lifecycle, term, leaderId, membership, election, replication,
                apply == null ? null : apply.aged(elapsedMillis), readiness, readinessReason);
    }

    public record Membership(String kind, long configurationLogIndex,
                             String configurationDigest, boolean committed,
                             List<String> voters, List<String> learners) {
        public Membership {
            if (!List.of("STABLE", "JOINT").contains(kind) || configurationLogIndex < 0
                    || configurationDigest == null
                    || !configurationDigest.matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException("invalid membership sample");
            }
            voters = List.copyOf(voters);
            learners = List.copyOf(learners);
            if (voters.isEmpty() || voters.size() + learners.size() > 256
                    || voters.stream().distinct().count() != voters.size()
                    || learners.stream().distinct().count() != learners.size()
                    || voters.stream().anyMatch(learners::contains)) {
                throw new IllegalArgumentException("invalid sampled members");
            }
            voters.forEach(AdminReplicaState::text);
            learners.forEach(AdminReplicaState::text);
        }
    }

    public record Election(ElectionPhase phase, Long round, String votedFor, Long elapsedMillis) {
        public Election {
            Objects.requireNonNull(phase, "phase");
            nonnegative(round);
            nonnegative(elapsedMillis);
            optionalText(votedFor);
        }
    }

    public record Replication(ReplicationPhase phase, String reason, String sourceNodeId,
                              Long sourceTerm, long commitIndex, long lastLogIndex,
                              Map<String, Long> matchIndices, Map<String, Long> barriers,
                              Durability durability) {
        public Replication {
            Objects.requireNonNull(phase, "phase");
            Objects.requireNonNull(durability, "durability");
            text(reason);
            optionalText(sourceNodeId);
            nonnegative(sourceTerm);
            if (commitIndex < 0 || lastLogIndex < commitIndex) {
                throw new IllegalArgumentException("invalid replication sample");
            }
            matchIndices = Map.copyOf(matchIndices);
            barriers = Map.copyOf(barriers);
            if (matchIndices.size() > 256 || barriers.size() > 256) {
                throw new IllegalArgumentException("too many progress samples");
            }
            matchIndices.forEach((node, index) -> {
                text(node);
                nonnegative(Objects.requireNonNull(index));
            });
            barriers.forEach((node, index) -> {
                text(node);
                nonnegative(Objects.requireNonNull(index));
            });
        }
    }

    public record Apply(UUID incarnation, long sampleRevision, String observedAt,
                        long ageMillis, long appliedIndex, String status) {
        public Apply {
            Objects.requireNonNull(incarnation, "incarnation");
            Instant.parse(observedAt);
            if (sampleRevision < 1 || ageMillis < 0 || appliedIndex < 0) {
                throw new IllegalArgumentException("invalid apply sample");
            }
            text(status);
        }

        Apply aged(long elapsedMillis) {
            return new Apply(incarnation, sampleRevision, observedAt,
                    Math.addExact(ageMillis, elapsedMillis), appliedIndex, status);
        }
    }

    private static void nonnegative(Long value) {
        if (value != null && value < 0) {
            throw new IllegalArgumentException("negative sample value");
        }
    }

    private static void text(String value) {
        if (value == null || value.isBlank()
                || value.getBytes(java.nio.charset.StandardCharsets.UTF_8).length > 1024
                || value.codePoints().anyMatch(codePoint -> Character.isISOControl(codePoint)
                || codePoint >= Character.MIN_SURROGATE && codePoint <= Character.MAX_SURROGATE)) {
            throw new IllegalArgumentException("invalid sample identity");
        }
    }

    private static void optionalText(String value) {
        if (value != null) {
            text(value);
        }
    }
}
