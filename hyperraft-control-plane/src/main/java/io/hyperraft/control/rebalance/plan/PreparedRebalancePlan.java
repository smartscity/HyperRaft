package io.hyperraft.control.rebalance.plan;

import io.hyperraft.core.governance.CanonicalGovernanceEncoding;
import io.hyperraft.core.governance.HostingVersion;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.control.placement.GroupPlacementTarget;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * Immutable preview authority: scope, dependencies, permitted effects and execution bounds.
 *
 * <p>Runtime observations and later operation progress never mutate this value.
 * Unknown estimates stay null with their reason; a blocked draft cannot execute.
 * Each before-state fact belongs to its dependency, not a second mutable model.
 */
public record PreparedRebalancePlan(
        int schemaVersion, UUID planId, long planRevision, String clusterId, String creatorId,
        long createdAt, long expiresAt, List<String> scope, List<String> groupOrder,
        String plannerVersion, String policyVersion, RebalancePlanRequest.Constraints constraints,
        Dependencies dependencies, List<GroupTarget> targets, List<NodeEffect> effects,
        RebalancePlanBudget executionBudget, Eligibility eligibility, List<String> blockers) {
    public enum Eligibility { EXECUTABLE, DRAFT_BLOCKED }

    public PreparedRebalancePlan {
        Objects.requireNonNull(planId);
        CanonicalGovernanceEncoding.identity(clusterId);
        CanonicalGovernanceEncoding.identity(creatorId);
        CanonicalGovernanceEncoding.identity(plannerVersion);
        CanonicalGovernanceEncoding.identity(policyVersion);
        scope = RebalancePlanRequest.identities(scope);
        groupOrder = List.copyOf(groupOrder);
        targets = List.copyOf(targets);
        effects = List.copyOf(effects);
        blockers = List.copyOf(blockers);
        Objects.requireNonNull(constraints);
        Objects.requireNonNull(dependencies);
        Objects.requireNonNull(executionBudget);
        Objects.requireNonNull(eligibility);
        if (schemaVersion != 1 || planRevision != 1 || scope.isEmpty() || scope.size() > 128
                || createdAt < 0 || expiresAt <= createdAt
                || expiresAt - createdAt != executionBudget.ttlMillis()
                || groupOrder.size() != scope.size() || !new HashSet<>(groupOrder).equals(Set.copyOf(scope))
                || targets.size() != scope.size()
                || !targets.stream().map(GroupTarget::groupId).collect(Collectors.toSet()).equals(Set.copyOf(scope))
                || eligibility == Eligibility.EXECUTABLE && !blockers.isEmpty()
                || eligibility == Eligibility.DRAFT_BLOCKED && blockers.isEmpty()) {
            throw new IllegalArgumentException("inconsistent immutable plan");
        }
        blockers.forEach(CanonicalGovernanceEncoding::identity);
        var nodes = dependencies.nodes().stream().map(NodeDependency::nodeId).collect(Collectors.toSet());
        if (effects.size() != nodes.size() || !effects.stream().map(NodeEffect::nodeId)
                .collect(Collectors.toSet()).equals(nodes)) {
            throw new IllegalArgumentException("plan effect inventory mismatch");
        }
        if (eligibility == Eligibility.EXECUTABLE) {
            if (!dependencies.completeInventory()
                    || dependencies.nodes().stream().anyMatch(node -> node.hostingVersion() == null)
                    || !effects.equals(RebalancePlanEffects.predict(dependencies, groupOrder, targets))) {
                throw new IllegalArgumentException("executable plan lacks verified inventory or effects");
            }
            for (var target : targets) {
                if (target.voters().size() != 3 || target.learners().size() != 2
                        || !nodes.containsAll(target.voters()) || !nodes.containsAll(target.learners())
                        || dependencies.groups().stream().noneMatch(group -> group.groupId().equals(target.groupId()))) {
                    throw new IllegalArgumentException("executable plan lacks complete placement");
                }
                var before = dependencies.groups().stream()
                        .filter(group -> group.groupId().equals(target.groupId())).findFirst().orElseThrow();
                var desired = new HashSet<>(target.voters());
                desired.addAll(target.learners());
                var prepare = new HashSet<>(desired);
                prepare.removeAll(before.hosted());
                var cleanup = new HashSet<>(before.hosted());
                cleanup.removeAll(desired);
                var temporary = new HashSet<>(before.hosted());
                temporary.addAll(desired);
                if (!before.hosted().containsAll(before.voters())
                        || !before.hosted().containsAll(before.learners())
                        || !Set.copyOf(target.prepareNodes()).equals(prepare)
                        || !Set.copyOf(target.cleanupNodes()).equals(cleanup)
                        || target.temporaryHostedPeak() != temporary.size()) {
                    throw new IllegalArgumentException("inconsistent hosting effects");
                }
            }
        }
    }

    public GroupTarget target(String group) {
        return targets.stream().filter(value -> value.groupId().equals(group)).findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Group outside plan"));
    }

    /**
     * Owns stable baselines for selected and load-contributing Groups and Node inventory.
     */
    public record Dependencies(String inventoryDigest, boolean completeInventory,
                               List<GroupDependency> groups, List<NodeDependency> nodes) {
        public Dependencies {
            CanonicalGovernanceEncoding.requireDigest(inventoryDigest);
            groups = List.copyOf(groups);
            nodes = List.copyOf(nodes);
            if (groups.size() > 10_000 || nodes.size() > 10_000
                    || groups.stream().map(GroupDependency::groupId).distinct().count() != groups.size()
                    || nodes.stream().map(NodeDependency::nodeId).distinct().count() != nodes.size()) {
                throw new IllegalArgumentException("invalid plan dependency inventory");
            }
        }
    }

    /**
     * Committed configuration identity and observed hosted roster at preview time.
     */
    public record GroupDependency(String groupId, long configurationLogIndex, String membershipDigest,
                                  List<String> voters, List<String> learners, List<String> hosted,
                                  String leader, long observedAt) {
        public GroupDependency {
            CanonicalGovernanceEncoding.identity(groupId);
            CanonicalGovernanceEncoding.requireDigest(membershipDigest);
            voters = RebalancePlanRequest.identities(voters);
            learners = RebalancePlanRequest.identities(learners);
            hosted = RebalancePlanRequest.identities(hosted);
            if (leader != null) {
                CanonicalGovernanceEncoding.identity(leader);
            }
            if (configurationLogIndex < 0 || observedAt < 0 || voters.isEmpty()
                    || voters.size() + learners.size() > 256
                    || voters.stream().anyMatch(learners::contains)
                    || leader != null && !voters.contains(leader)) {
                throw new IllegalArgumentException("invalid Group baseline");
            }
            var members = new io.hyperraft.core.membership.model.GroupMembershipConfig(
                    voters.stream().map(NodeId::new).collect(Collectors.toSet()),
                    learners.stream().map(NodeId::new).collect(Collectors.toSet()));
            String actual = io.hyperraft.core.membership.model.MembershipDigest.of(
                    new io.hyperraft.core.membership.model.GroupMembership(
                            new io.hyperraft.core.membership.model.StableMembership(members), configurationLogIndex));
            if (!actual.equals(membershipDigest)) {
                throw new IllegalArgumentException("Group dependency digest mismatch");
            }
        }
    }

    /**
     * Durable hosting version and role-count baseline; null catalog means evidence unavailable.
     */
    public record NodeDependency(String nodeId, String inventoryVersion, String placementState,
                                 HostingVersion hostingVersion, long voters, long learners, long hosted,
                                 long observedAt, String evidence) {
        public NodeDependency {
            CanonicalGovernanceEncoding.identity(nodeId);
            CanonicalGovernanceEncoding.requireDigest(inventoryVersion);
            CanonicalGovernanceEncoding.identity(placementState);
            io.hyperraft.control.placement.NodePlacementState.valueOf(placementState);
            CanonicalGovernanceEncoding.identity(evidence);
            if (voters < 0 || learners < 0 || hosted < 0 || observedAt < 0) {
                throw new IllegalArgumentException("invalid Node dependency counts");
            }
        }
    }

    /**
     * Bounds one Group's target and the sole optional ordinary transfer.
     */
    public record GroupTarget(String groupId, List<String> voters, List<String> learners,
                              List<String> prepareNodes, List<String> cleanupNodes,
                              TransferPermission transferPolicy, long temporaryHostedPeak,
                              String writeImpact, Estimate migrationEstimate) {
        public GroupTarget {
            CanonicalGovernanceEncoding.identity(groupId);
            voters = RebalancePlanRequest.identities(voters);
            learners = RebalancePlanRequest.identities(learners);
            prepareNodes = RebalancePlanRequest.identities(prepareNodes);
            cleanupNodes = RebalancePlanRequest.identities(cleanupNodes);
            Objects.requireNonNull(transferPolicy);
            Objects.requireNonNull(migrationEstimate);
            CanonicalGovernanceEncoding.identity(writeImpact);
            if (voters.stream().anyMatch(learners::contains) || temporaryHostedPeak < 0
                    || !voters.containsAll(transferPolicy.candidates())) {
                throw new IllegalArgumentException("invalid Group target");
            }
        }

        public GroupPlacementTarget placement() {
            return new GroupPlacementTarget(new GroupId(groupId),
                    voters.stream().map(NodeId::new).collect(Collectors.toSet()),
                    learners.stream().map(NodeId::new).collect(Collectors.toSet()));
        }
    }

    /**
     * Candidate order is semantic and therefore is not sorted by canonical encoding.
     */
    public record TransferPermission(int maximum, List<String> candidates) {
        public TransferPermission {
            candidates = List.copyOf(candidates);
            candidates.forEach(CanonicalGovernanceEncoding::identity);
            if (maximum < 0 || maximum > 1 || candidates.size() > 256
                    || candidates.stream().distinct().count() != candidates.size()
                    || maximum == 0 && !candidates.isEmpty()) {
                throw new IllegalArgumentException("invalid transfer allowance");
            }
        }
    }

    /**
     * Preserves unknown movement cost instead of inventing byte or duration estimates.
     */
    public record Estimate(String status, Long bytes, Long durationMillis, String reason) {
        public static Estimate unknown() {
            return new Estimate("UNKNOWN", null, null, "EXECUTION_SELECTS_SNAPSHOT_OR_AVAILABLE_LOG");
        }

        public Estimate {
            CanonicalGovernanceEncoding.identity(reason);
            if (!"UNKNOWN".equals(status) || bytes != null || durationMillis != null) {
                throw new IllegalArgumentException("no measured migration estimator is enabled");
            }
        }
    }

    /**
     * Compares node counts using the immutable baseline; peak covers sequential temporary replicas.
     */
    public record NodeEffect(String nodeId, long beforeVoters, long afterVoters, long voterDelta,
                             long beforeLearners, long afterLearners, long learnerDelta,
                             long beforeHosted, long afterHosted, long hostedDelta, long temporaryHostedPeak) {
        public NodeEffect {
            CanonicalGovernanceEncoding.identity(nodeId);
            if (beforeVoters < 0 || afterVoters < 0 || beforeLearners < 0 || afterLearners < 0
                    || beforeHosted < 0 || afterHosted < 0 || temporaryHostedPeak < Math.max(beforeHosted, afterHosted)
                    || afterVoters - beforeVoters != voterDelta || afterLearners - beforeLearners != learnerDelta
                    || afterHosted - beforeHosted != hostedDelta) {
                throw new IllegalArgumentException("invalid predicted Node effect");
            }
        }
    }
}
