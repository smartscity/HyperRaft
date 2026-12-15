package io.hyperraft.integration;

import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Real transport regression for ReadIndex confirmation after every voter compacts its prefix.
 */
final class SnapshotReadIndexIntegrationTest {
    @Test
    void queriesSucceedAtSnapshotBoundaryAndAfterNewWrites(@TempDir Path root) throws Exception {
        try (var cluster = new RaftClusterHarness(root, 3)) {
            cluster.startCluster();
            int leader = cluster.awaitCommittedLeader();
            cluster.connectClient(leader);
            assertEquals(7L, cluster.write(7));
            cluster.awaitApplied(cluster.applyView(leader).appliedIndex());
            for (int node = 0; node < 3; node++) {
                assertTrue(cluster.captureSnapshot(node).snapshot().lastIncludedIndex() > 0);
            }
            assertEquals(7L, cluster.query());
            assertEquals(12L, cluster.write(5));
            assertEquals(12L, cluster.query());
        }
    }
}
