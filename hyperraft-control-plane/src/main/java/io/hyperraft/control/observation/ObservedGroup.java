package io.hyperraft.control.observation;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.StableMembership;
import io.hyperraft.transport.rpc.AdminNodeView;
import java.time.Instant;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

/**
 * Immutable bounded Group sample with explicit observation completeness.
 *
 * <p>Only a unique observed Leader supplies membership/indices. Its effective
 * membership can be uncommitted and is labeled accordingly. Failed readings
 * never retain a previous successful sample as if it were current.
 */
public record ObservedGroup(GroupId groupId, Instant observedAt,
                            ObservationHealth health, boolean complete,
                            int respondingNodes, int configuredNodes,
                            NodeId leader, Long term, Long commitIndex, Long appliedIndex,
                            String membershipKind, boolean membershipCommitted,
                            Set<NodeId> voters, Set<NodeId> learners,
                            Set<NodeId> hostedNodes, Set<NodeId> stoppedNodes) {
    public ObservedGroup {
        Objects.requireNonNull(groupId, "groupId");
        Objects.requireNonNull(observedAt, "observedAt");
        Objects.requireNonNull(health, "health");
        voters = Set.copyOf(voters);
        learners = Set.copyOf(learners);
        hostedNodes = Set.copyOf(hostedNodes);
        stoppedNodes = Set.copyOf(stoppedNodes);
        if (configuredNodes < 1 || respondingNodes < 0 || respondingNodes > configuredNodes
                || complete != (respondingNodes == configuredNodes)) {
            throw new IllegalArgumentException("invalid observation coverage");
        }
    }

    /**
     * Derives a conservative view from independent responses in one bounded attempt.
     */
    public static ObservedGroup from(GroupId id, Instant at, Set<NodeId> configured,
                                     Map<NodeId, AdminNodeView> replies) {
        if (!configured.containsAll(replies.keySet()) || replies.entrySet().stream()
                .anyMatch(entry -> !entry.getKey().equals(entry.getValue().nodeId()))) {
            throw new IllegalArgumentException("observation identity mismatch");
        }
        List<AdminNodeView> leaders = replies.values().stream()
                .filter(view -> view.hosted() && view.running() && view.leader()).toList();
        AdminNodeView reference = leaders.size() == 1 ? leaders.getFirst() : null;
        long maxTerm = replies.values().stream().filter(AdminNodeView::hosted)
                .mapToLong(AdminNodeView::term).max().orElse(0);
        if (reference != null && reference.term() < maxTerm) {
            reference = null;
        }
        Set<NodeId> hosted = replies.values().stream().filter(AdminNodeView::hosted)
                .map(AdminNodeView::nodeId).collect(Collectors.toUnmodifiableSet());
        Set<NodeId> stopped = replies.values().stream()
                .filter(view -> view.hosted() && !view.running())
                .map(AdminNodeView::nodeId).collect(Collectors.toUnmodifiableSet());
        boolean complete = replies.size() == configured.size();
        if (reference == null) {
            return new ObservedGroup(id, at, complete ? ObservationHealth.DEGRADED
                    : ObservationHealth.UNKNOWN, complete, replies.size(), configured.size(),
                    null, null, null, null, null, false,
                    Set.of(), Set.of(), hosted, stopped);
        }
        var membership = reference.membership();
        boolean committed = membership.configurationLogIndex() <= reference.commitIndex();
        boolean stable = membership.configuration() instanceof StableMembership;
        Set<NodeId> participants = membership.configuration().participants();
        boolean ready = configured.containsAll(participants)
                && participants.stream().allMatch(node -> replies.containsKey(node)
                && replies.get(node).hosted() && replies.get(node).running());
        ObservationHealth health = !complete ? ObservationHealth.UNKNOWN
                : ready && committed && stable && !reference.membershipChangeInProgress()
                ? ObservationHealth.HEALTHY : ObservationHealth.DEGRADED;
        return new ObservedGroup(id, at, health, complete, replies.size(), configured.size(),
                reference.nodeId(), reference.term(), reference.commitIndex(),
                reference.appliedIndex(), stable ? "STABLE" : "JOINT", committed,
                membership.configuration().voters(), membership.configuration().learners(),
                hosted, stopped);
    }
}
