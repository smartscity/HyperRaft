package io.hyperraft.control.rebalance.plan;

import io.hyperraft.core.governance.CanonicalGovernanceEncoding;
import io.hyperraft.core.governance.HostingVersion;
import java.util.List;
import java.util.Objects;
import java.util.ArrayList;
import java.util.HashSet;

/**
 * Holds only attributed baseline changes, completed Group summaries and consumed permits.
 *
 * <p>Unchanged dependencies remain in the immutable plan. A compact history
 * digest and monotonic step count retain send history after a settled step's
 * full evidence has been incorporated into these authoritative baselines.
 */
public record RebalanceProgress(List<PreparedRebalancePlan.GroupDependency> groups,
                                List<NodeVersion> nodes, List<String> completedGroups,
                                List<String> transferConsumedGroups, long settledSteps,
                                String evidenceDigest, HistoricalOutcome historicalOutcome) {
    public enum HistoricalOutcome { KNOWN, UNKNOWN }
    public static RebalanceProgress empty() {
        return new RebalanceProgress(List.of(), List.of(), List.of(), List.of(), 0,
                CanonicalGovernanceEncoding.digest("hyperraft-rebalance-history-v1", List.of()), HistoricalOutcome.KNOWN);
    }

    public RebalanceProgress {
        groups = List.copyOf(groups);
        nodes = List.copyOf(nodes);
        completedGroups = List.copyOf(completedGroups);
        transferConsumedGroups = RebalancePlanRequest.identities(transferConsumedGroups);
        CanonicalGovernanceEncoding.requireDigest(evidenceDigest);
        Objects.requireNonNull(historicalOutcome);
        if (groups.size() > 128 || nodes.size() > 10_000 || completedGroups.size() > 128
                || transferConsumedGroups.size() > 128 || settledSteps < 0
                || groups.stream().map(PreparedRebalancePlan.GroupDependency::groupId).distinct().count() != groups.size()
                || nodes.stream().map(NodeVersion::nodeId).distinct().count() != nodes.size()
                || completedGroups.stream().distinct().count() != completedGroups.size()) {
            throw new IllegalArgumentException("invalid execution progress");
        }
        completedGroups.forEach(CanonicalGovernanceEncoding::identity);
    }

    /**
     * Advances only the hard facts explained by this completed, associated step.
     */
    public RebalanceProgress advance(PreparedRebalancePlan plan, RebalanceStep.Settled step,
                                    RebalanceSnapshot snapshot) {
        var evidence = step.evidence();
        if (!evidence.attributedEffectMatchesActual()
                || !snapshot.leader().equals(evidence.leader())) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.NEEDS_RECONCILIATION);
        }
        String group = step.intent().groupId().value();
        var expected = RebalancePreconditions.group(plan, this, group);
        var hosted = new HashSet<>(expected.hosted());
        var voters = expected.voters();
        var learners = expected.learners();
        long index = expected.configurationLogIndex();
        String digest = expected.membershipDigest();
        var nextNodes = new ArrayList<>(nodes);
        if (evidence.owner().outcome() instanceof io.hyperraft.core.governance.AdminStepEffect.Membership effect) {
            voters = effect.members().voters().stream().map(node -> node.value()).toList();
            learners = effect.members().learners().stream().map(node -> node.value()).toList();
            index = effect.configurationLogIndex();
            digest = effect.membershipDigest();
        } else if (evidence.owner().outcome() instanceof io.hyperraft.core.governance.AdminStepEffect.Hosting effect) {
            String node = step.intent().issuerNodeId().value();
            if (effect.state() == io.hyperraft.core.governance.HostingState.HOSTED) {
                hosted.add(node);
            } else {
                hosted.remove(node);
            }
            nextNodes.removeIf(value -> value.nodeId().equals(node));
            nextNodes.add(new NodeVersion(node, effect.version()));
        }
        var nextGroup = new PreparedRebalancePlan.GroupDependency(group, index, digest,
                voters, learners, List.copyOf(hosted), snapshot.leader().nodeId().value(), snapshot.observedAt());
        RebalancePreconditions.compareGroup(nextGroup, snapshot.dependency());
        var nextGroups = new ArrayList<>(groups);
        nextGroups.removeIf(value -> value.groupId().equals(group));
        nextGroups.add(nextGroup);
        var next = new RebalanceProgress(nextGroups, nextNodes, completedGroups, transferConsumedGroups,
                Math.incrementExact(settledSteps),
                RebalancePlanCodec.evidenceDigest(List.of(evidenceDigest, step)), historicalOutcome);
        for (var node : snapshot.nodes().values()) {
            if (!RebalancePreconditions.hosting(plan, next, node.nodeId().value()).equals(node.hosting().version())
                    || node.cleanupPending() || node.hostingBlocked()) {
                throw new RebalancePlanFailure(RebalancePlanFailure.Reason.REPLAN_REQUIRED);
            }
        }
        return next;
    }

    public RebalanceProgress consumeTransfer(PreparedRebalancePlan plan, String group) {
        if (plan.target(group).transferPolicy().maximum() != 1 || transferConsumedGroups.contains(group)) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.NEEDS_RECONCILIATION);
        }
        var consumed = new ArrayList<>(transferConsumedGroups);
        consumed.add(group);
        return new RebalanceProgress(groups, nodes, completedGroups, consumed, settledSteps, evidenceDigest, historicalOutcome);
    }

    public RebalanceProgress recordTransfer(RebalanceStage.Transfer transfer) {
        if (!transfer.safeToClose()) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.NEEDS_RECONCILIATION);
        }
        return new RebalanceProgress(groups, nodes, completedGroups, transferConsumedGroups,
                Math.incrementExact(settledSteps),
                RebalancePlanCodec.evidenceDigest(List.of(evidenceDigest, transfer)),
                transfer.proof() != null && transfer.proof().stage() instanceof io.hyperraft.control.leadership.TransferStage.Finished finished
                        && finished.result() == io.hyperraft.control.leadership.TransferStage.Result.UNKNOWN_OUTCOME
                        ? HistoricalOutcome.UNKNOWN : historicalOutcome);
    }

    /**
     * Compacts a proven unexecuted step without erasing whether its Start might have been sent.
     */
    public RebalanceProgress recordUnexecuted(RebalanceStep step) {
        if (!step.safeToClose() || step.mayHaveBeenSent()
                && (!(step instanceof RebalanceStep.Settled settled)
                || settled.evidence().owner().effectState()
                != io.hyperraft.core.governance.AdminStepObservation.EffectState.NOT_STARTED)) {
            throw new RebalancePlanFailure(RebalancePlanFailure.Reason.NEEDS_RECONCILIATION);
        }
        return new RebalanceProgress(groups, nodes, completedGroups, transferConsumedGroups,
                Math.incrementExact(settledSteps),
                RebalancePlanCodec.evidenceDigest(List.of(evidenceDigest, step)), historicalOutcome);
    }

    public RebalanceProgress complete(String group, RebalanceSnapshot actual) {
        if (!actual.leader().groupId().value().equals(group)) {
            throw new IllegalArgumentException("completion sample belongs to another Group");
        }
        var confirmed = new ArrayList<>(groups);
        confirmed.removeIf(value -> value.groupId().equals(group));
        confirmed.add(actual.dependency());
        var completed = new ArrayList<>(completedGroups);
        completed.add(group);
        return new RebalanceProgress(confirmed, nodes, completed, transferConsumedGroups, settledSteps,
                RebalancePlanCodec.evidenceDigest(List.of(evidenceDigest, "GROUP_COMPLETED", group)), historicalOutcome);
    }

    public record NodeVersion(String nodeId, HostingVersion version) {
        public NodeVersion {
            CanonicalGovernanceEncoding.identity(nodeId);
            Objects.requireNonNull(version);
        }
    }
}
