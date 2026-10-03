package io.hyperraft.control.placement;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Functional scale verification; this is not a throughput benchmark.
 */
final class PlacementScaleTest {
    @Test
    void tenThousandGroupsOnFiftyNodesRemainDistributedAndValid() {
        List<PlacementNode> nodes = new ArrayList<>();
        for (int index = 0; index < 50; index++) {
            nodes.add(new PlacementNode(new ClusterId("scale-cluster"),
                    new NodeId("node-%02d".formatted(index)),
                    NodePlacementState.ACTIVE, new NodeLoad(0, 0), null));
        }
        List<GroupPlacementRequest> groups = new ArrayList<>();
        for (int index = 0; index < 10_000; index++) {
            groups.add(GroupPlacementRequest.newGroup(
                    new GroupId("group-%05d".formatted(index))));
        }
        PlacementPlan plan = new PlacementPlanner().plan(new PlacementInput(
                new ClusterId("scale-cluster"), nodes, groups, PlacementPolicy.DEFAULT));
        assertEquals(10_000, plan.targets().size());
        assertEquals(50_000, plan.diagnostics().targetReplicaAssignments());
        assertTrue(plan.targets().values().stream().allMatch(target ->
                target.voters().size() == 3 && target.learners().size() == 2
                        && target.nodes().size() == 5));
        NodeDistribution distribution = plan.diagnostics().targetDistribution();
        assertTrue(distribution.total().skew() <= 2);
        assertTrue(distribution.voters().skew() <= 2);
        assertTrue(distribution.learners().skew() <= 2);
    }
}
