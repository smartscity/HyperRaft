package io.hyperraft.control.observation;

import io.hyperraft.control.operation.ControlFailure;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.rpc.AdminReplicaState;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/**
 * Projects compatible local samples into one immutable, paginated Group view.
 *
 * <p>Roles remain local facts. A conflicting Leader only invalidates merged
 * progress; it does not erase a known Learner identity. A view is diagnostic
 * and never a quorum certificate or governance admission decision.
 */
public final class GroupReplicaState {
    private final ReplicaStateObservation observation;
    private final String viewId = UUID.randomUUID().toString();
    private final long receivedAt = System.nanoTime();
    private final String observedAt = Instant.now().toString();
    private final Set<NodeId> knownNodes;
    private final boolean membershipKnown;

    GroupReplicaState(ReplicaStateObservation observation, Set<NodeId> fallback) {
        this(observation, fallback, false);
    }

    GroupReplicaState(ReplicaStateObservation observation, Set<NodeId> fallback,
                      boolean fallbackMembershipKnown) {
        this.observation = observation;
        Set<NodeId> nodes = new HashSet<>();
        observation.replies().values().forEach(sample -> {
            nodes.add(new NodeId(sample.nodeId()));
            sample.membership().voters().forEach(node -> nodes.add(new NodeId(node)));
            sample.membership().learners().forEach(node -> nodes.add(new NodeId(node)));
        });
        membershipKnown = !nodes.isEmpty() || fallbackMembershipKnown;
        if (nodes.isEmpty()) {
            if (fallbackMembershipKnown || fallback.size() <= 256) {
                nodes.addAll(fallback);
            }
        }
        knownNodes = Set.copyOf(nodes);
    }

    Set<NodeId> knownNodes() {
        return knownNodes;
    }

    boolean membershipKnown() {
        return membershipKnown;
    }

    Map<NodeId, io.hyperraft.transport.rpc.AdminCapabilities> capabilities() {
        return System.nanoTime() - receivedAt < TimeUnit.SECONDS.toNanos(30)
                ? observation.capabilities() : Map.of();
    }

    public Map<String, Object> page(String clusterId, Map<String, String> query) {
        if (!Set.of("offset", "limit", "viewId").containsAll(query.keySet())) {
            throw new IllegalArgumentException("unknown state query");
        }
        int offset = Integer.parseInt(query.getOrDefault("offset", "0"));
        int limit = Integer.parseInt(query.getOrDefault("limit", "50"));
        if (offset < 0 || offset > 256 || limit < 1 || limit > 100) {
            throw new IllegalArgumentException("state page bounds");
        }
        if (query.containsKey("viewId") && !viewId.equals(query.get("viewId"))) {
            throw new ControlFailure(ControlFailure.Code.VIEW_EXPIRED);
        }
        if (knownNodes.size() > 256) {
            // Incompatible memberships can exceed the representable view.
            // Reject explicitly rather than presenting a truncated membership.
            throw new ControlFailure(ControlFailure.Code.BACKPRESSURE);
        }
        long age = TimeUnit.NANOSECONDS.toMillis(Math.max(0, System.nanoTime() - receivedAt));
        List<AdminReplicaState> leaders = observation.replies().values().stream()
                .filter(sample -> sample.role() == AdminReplicaState.Role.LEADER
                        && sample.lifecycle() == AdminReplicaState.Lifecycle.RUNNING
                        && sampleAge(sample.sourceAgeMillis(), age) < 30_000).toList();
        var leader = leaders.size() == 1 ? leaders.getFirst() : null;
        if (leader != null) {
            long leaderTerm = leader.term();
            if (observation.replies().values().stream().anyMatch(sample ->
                    sampleAge(sample.sourceAgeMillis(), age) < 30_000 && sample.term() > leaderTerm)) {
                leader = null;
            }
        }
        List<Map<String, Object>> rows = new ArrayList<>();
        for (NodeId node : knownNodes.stream().sorted(java.util.Comparator.comparing(NodeId::value)).toList()) {
            rows.add(row(node, observation.replies().get(node), leader, age));
        }
        Long oldest = observation.replies().values().stream()
                .mapToLong(sample -> sampleAge(sample.sourceAgeMillis(), age)).max().stream().boxed()
                .findFirst().orElse(null);
        long unsupported = knownNodes.stream().filter(observation.unsupported()::contains).count();
        Map<String, Object> result = values("schemaVersion", 1, "clusterId", clusterId,
                "groupId", observation.groupId().value(), "viewId", viewId, "observedAt", observedAt,
                "ageMillis", oldest, "stale", oldest == null || oldest >= 30_000,
                "coverage", values("expected", membershipKnown ? knownNodes.size() : null,
                        "received", observation.replies().size(), "unsupported", unsupported,
                        "unavailable", membershipKnown ? Math.max(0, knownNodes.size()
                                - observation.replies().size() - unsupported) : null),
                "membership", leader == null ? values("kind", "UNKNOWN",
                        "configurationLogIndex", null, "configurationDigest", null, "committed", null)
                        : values("kind", leader.membership().kind(),
                        "configurationLogIndex", decimal(leader.membership().configurationLogIndex()),
                        "configurationDigest", leader.membership().configurationDigest(),
                        "committed", leader.membership().committed()),
                "leader", values("nodeId", leader == null ? null : leader.nodeId(),
                        "term", leader == null ? null : decimal(leader.term()),
                        "evidence", leader != null ? "OBSERVED" : leaders.size() > 1 ? "CONFLICTING" : "UNKNOWN"),
                "transferAdmission", values("status", "UNKNOWN", "reason", "CAPABILITY_NOT_AVAILABLE",
                        "blockingOperationId", null),
                "replicas", rows.stream().skip(offset).limit(limit).toList(),
                "offset", offset, "limit", limit, "total", rows.size());
        return result;
    }

    private Map<String, Object> row(NodeId node, AdminReplicaState state,
                                    AdminReplicaState leader, long elapsed) {
        boolean fresh = state != null && sampleAge(state.sourceAgeMillis(), elapsed) < 30_000;
        String unavailable = observation.unsupported().contains(node) ? "UNSUPPORTED"
                : observation.unhosted().contains(node) ? "NOT_HOSTED" : "NODE_UNREACHABLE";
        boolean voter = fresh && state.membership().voters().contains(node.value());
        return values("nodeId", node.value(), "incarnation", state == null ? null : state.incarnation().toString(),
                "sampleRevision", state == null ? null : decimal(state.sampleRevision()),
                "observedAt", state == null ? null : state.observedAt(),
                "sourceAgeMillis", state == null ? null : sampleAge(state.sourceAgeMillis(), elapsed),
                "role", fresh ? state.role().name() : "UNKNOWN",
                "lifecycle", fresh ? state.lifecycle().name() : "UNKNOWN",
                "availability", fresh ? "AVAILABLE" : state == null
                        ? observation.unsupported().contains(node) ? "UNSUPPORTED" : "UNAVAILABLE" : "STALE",
                "reason", fresh ? "OBSERVED" : state == null ? unavailable : "SAMPLE_EXPIRED",
                "term", fresh ? decimal(state.term()) : null,
                "configurationLogIndex", fresh ? decimal(state.membership().configurationLogIndex()) : null,
                "configurationDigest", fresh ? state.membership().configurationDigest() : null,
                "eligibility", values("voter", fresh ? voter : null, "campaignEligible", fresh ? voter : null),
                "election", fresh ? values("phase", state.election().phase().name(),
                        "round", decimal(state.election().round()), "votedFor", state.election().votedFor(),
                        "elapsedMillis", state.election().elapsedMillis()) : values("phase", "UNKNOWN"),
                "catchUp", catchUp(fresh ? state : null, leader, elapsed),
                "readiness", values("status", fresh ? state.readiness().name() : "UNKNOWN",
                        "reason", fresh ? state.readinessReason() : unavailable));
    }

    private Map<String, Object> catchUp(AdminReplicaState target, AdminReplicaState leader, long age) {
        if (target == null) {
            return values("phase", "UNKNOWN", "reason", "TARGET_SAMPLE_UNAVAILABLE",
                    "matchIndex", null, "barrierIndex", null, "commitIndex", null, "appliedIndex", null,
                    "sourceNodeId", null, "sourceTerm", null, "observedAt", null,
                    "samples", List.of(), "durability", "UNKNOWN");
        }
        boolean compatible = leader != null && leader.term() == target.term()
                && leader.nodeId().equals(target.leaderId())
                && leader.membership().configurationDigest().equals(target.membership().configurationDigest());
        Long match = compatible ? leader.replication().matchIndices().get(target.nodeId()) : null;
        Long barrier = compatible ? leader.replication().barriers().get(target.nodeId()) : null;
        String phase = target.replication().phase().name();
        String reason = target.replication().reason();
        // Until an ACK carries the target incarnation, independently confirm the
        // boundary on the current target. A previous instance's match alone is insufficient.
        if (compatible && barrier != null && match != null && match >= barrier
                && target.replication().commitIndex() >= barrier
                && phase.equals("LOG_CATCHING_UP")) {
            phase = "CAUGHT_UP";
        } else if (phase.equals("UNKNOWN") && !reason.equals("NOT_APPLICABLE")) {
            reason = "SOURCE_UNKNOWN";
        } else if (!compatible && !reason.equals("NOT_APPLICABLE")) {
            phase = "UNKNOWN";
            reason = "SOURCE_SAMPLE_INCOMPATIBLE";
        } else if (barrier == null && !reason.equals("NOT_APPLICABLE")) {
            reason = "NO_ACTIVE_TARGET";
        }
        if (compatible && barrier != null && match != null && match >= barrier
                && target.replication().commitIndex() < barrier) {
            phase = "UNKNOWN";
            reason = "TARGET_PROGRESS_UNCONFIRMED";
        }
        List<Map<String, Object>> samples = new ArrayList<>();
        samples.add(sample("TARGET_REPLICATION", target, age));
        if (compatible && !target.nodeId().equals(leader.nodeId())) {
            samples.add(sample("SOURCE_PROGRESS", leader, age));
        }
        var applied = target.apply();
        if (applied != null) {
            samples.add(values("component", "TARGET_APPLY", "nodeId", target.nodeId(),
                    "incarnation", applied.incarnation().toString(),
                    "sampleRevision", decimal(applied.sampleRevision()), "observedAt", applied.observedAt(),
                    "ageMillis", sampleAge(applied.ageMillis(), age)));
        }
        boolean expired = samples.stream()
                .anyMatch(sample -> (long) sample.get("ageMillis") >= 30_000);
        if (expired && !reason.equals("NOT_APPLICABLE")) {
            phase = "UNKNOWN";
            reason = "SAMPLE_EXPIRED";
        }
        return values("phase", phase, "reason", reason, "sourceNodeId", target.replication().sourceNodeId(),
                "sourceTerm", decimal(target.replication().sourceTerm()), "barrierIndex", decimal(barrier),
                "matchIndex", decimal(match), "commitIndex", decimal(target.replication().commitIndex()),
                "appliedIndex", applied == null ? null : decimal(applied.appliedIndex()),
                "observedAt", compatible && !expired ? observedAt : null, "samples", samples,
                "durability", target.replication().durability().name());
    }

    private static Map<String, Object> sample(String component, AdminReplicaState state, long age) {
        return values("component", component, "nodeId", state.nodeId(),
                "incarnation", state.incarnation().toString(), "sampleRevision", decimal(state.sampleRevision()),
                "observedAt", state.observedAt(), "ageMillis", sampleAge(state.sourceAgeMillis(), age));
    }

    private static long sampleAge(long sourceAge, long elapsed) {
        return sourceAge > Long.MAX_VALUE - elapsed ? Long.MAX_VALUE : sourceAge + elapsed;
    }

    private static String decimal(Long value) {
        return value == null ? null : Long.toString(value);
    }

    private static Map<String, Object> values(Object... pairs) {
        Map<String, Object> result = new LinkedHashMap<>();
        for (int index = 0; index < pairs.length; index += 2) {
            result.put((String) pairs[index], pairs[index + 1]);
        }
        return result;
    }
}
