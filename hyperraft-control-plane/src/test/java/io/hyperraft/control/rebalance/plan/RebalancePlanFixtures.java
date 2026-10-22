package io.hyperraft.control.rebalance.plan;

import io.hyperraft.core.governance.CanonicalGovernanceEncoding;
import io.hyperraft.core.governance.HostingVersion;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.MembershipDigest;
import io.hyperraft.core.membership.model.StableMembership;
import java.util.List;
import java.util.UUID;
import java.util.stream.Collectors;

final class RebalancePlanFixtures {
    static final List<String> VOTERS = List.of("n1", "n2", "n3");
    static final List<String> LEARNERS = List.of("n4", "n5");
    static final List<String> NODES = List.of("n1", "n2", "n3", "n4", "n5");
    static final UUID EPOCH = new UUID(1, 1);
    static final String HASH = hash("sample");

    static PreparedRebalancePlan plan(long now) {
        var members = new GroupMembership(new StableMembership(new GroupMembershipConfig(
                VOTERS.stream().map(NodeId::new).collect(Collectors.toSet()),
                LEARNERS.stream().map(NodeId::new).collect(Collectors.toSet()))), 9_007_199_254_740_999L);
        var group = new PreparedRebalancePlan.GroupDependency("g1", members.configurationLogIndex(),
                MembershipDigest.of(members), VOTERS, LEARNERS, NODES, "n1", now);
        var nodes = NODES.stream().map(node -> new PreparedRebalancePlan.NodeDependency(node, HASH,
                "ACTIVE", new HostingVersion(EPOCH, 9_007_199_254_741_000L),
                VOTERS.contains(node) ? 1 : 0, LEARNERS.contains(node) ? 1 : 0, 1, now, "FRESH")).toList();
        var dependencies = new PreparedRebalancePlan.Dependencies(HASH, true, List.of(group), nodes);
        var target = new PreparedRebalancePlan.GroupTarget("g1", List.of("n2", "n3", "n4"),
                List.of("n1", "n5"), List.of(), List.of(),
                new PreparedRebalancePlan.TransferPermission(1, List.of("n2", "n3", "n4")),
                5, "CONDITIONAL_LEADER_TRANSFER", PreparedRebalancePlan.Estimate.unknown());
        var targets = List.of(target);
        return new PreparedRebalancePlan(1, UUID.randomUUID(), 1, "c1", "admin",
                now, now + RebalancePlanBudget.DEFAULT.ttlMillis(), List.of("g1"), List.of("g1"),
                "placement-v1", "3v2l-v1", RebalancePlanRequest.Constraints.NONE,
                dependencies, targets, RebalancePlanEffects.predict(dependencies, List.of("g1"), targets),
                RebalancePlanBudget.DEFAULT, PreparedRebalancePlan.Eligibility.EXECUTABLE, List.of());
    }

    static String hash(String value) {
        return CanonicalGovernanceEncoding.digest("hyperraft-test-key-v1", value);
    }
}
