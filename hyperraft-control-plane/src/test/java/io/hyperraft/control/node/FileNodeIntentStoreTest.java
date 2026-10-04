package io.hyperraft.control.node;

import io.hyperraft.control.placement.NodePlacementState;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.NodeId;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class FileNodeIntentStoreTest {
    private static final ClusterId CLUSTER = new ClusterId("cluster");
    private static final NodeId A = new NodeId("a");
    private static final NodeId B = new NodeId("b");

    @TempDir
    Path directory;

    @Test
    void durableIntentSurvivesRestartAndIgnoresUnpublishedTemp() throws Exception {
        try (FileNodeIntentStore intents = open(CLUSTER)) {
            assertEquals(NodePlacementState.ACTIVE, intents.state(A));
            intents.markDraining(A);
            intents.markDraining(A);
            assertEquals(Set.of(A), intents.drainingNodes());
            intents.clearDraining(A);
            assertEquals(NodePlacementState.ACTIVE, intents.state(A));
            intents.markDraining(A);
        }
        Files.write(directory.resolve("node-intents.bin.tmp"), new byte[] { 1, 2, 3 });
        try (FileNodeIntentStore reopened = open(CLUSTER)) {
            assertEquals(NodePlacementState.DRAINING, reopened.state(A));
            assertEquals(NodePlacementState.ACTIVE, reopened.state(B));
        }
    }

    @Test
    void corruptOrCrossClusterIntentFailsClosed() throws Exception {
        try (FileNodeIntentStore intents = open(CLUSTER)) {
            intents.markDraining(B);
        }
        assertThrows(ControlMetadataFailure.class,
                () -> open(new ClusterId("different")));
        Path file = directory.resolve("node-intents.bin");
        byte[] corrupted = Files.readAllBytes(file);
        corrupted[corrupted.length - 1] ^= 1;
        Files.write(file, corrupted);
        assertThrows(ControlMetadataFailure.class, () -> open(CLUSTER));
    }

    @Test
    void oneDirectoryCannotHaveTwoActiveWriters() {
        try (FileNodeIntentStore ignored = open(CLUSTER)) {
            assertThrows(ControlMetadataFailure.class, () -> open(CLUSTER));
        }
    }

    private FileNodeIntentStore open(ClusterId cluster) {
        return new FileNodeIntentStore(directory, cluster, Set.of(A, B));
    }
}
