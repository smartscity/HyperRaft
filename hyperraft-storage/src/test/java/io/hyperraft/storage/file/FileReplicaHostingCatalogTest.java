package io.hyperraft.storage.file;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.GroupMembership;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Verifies crash-recoverable hosting intent and removal tombstones.
 */
final class FileReplicaHostingCatalogTest {
    private static final NodeId LOCAL = new NodeId("node-a");
    private static final NodeId PEER = new NodeId("node-b");
    private static final GroupId GROUP = new GroupId("group-a");

    @Test
    void canonicalSeedPreservesLearnerIdentityAndIndexAcrossRestart(@TempDir Path root) {
        var members = new GroupMembershipConfig(Set.of(PEER), Set.of(LOCAL));
        var configured = new GroupMembership(
                new io.hyperraft.core.membership.model.StableMembership(members), 7);
        var catalog = new FileReplicaHostingCatalog(root, LOCAL);
        assertEquals(configured, catalog.initialize(Map.of(GROUP, configured)).get(GROUP).bootstrap());
        var restarted = new FileReplicaHostingCatalog(root, LOCAL);
        assertEquals(configured, restarted.initialize(Map.of()).get(GROUP).bootstrap());
    }

    @Test
    void jointInputCannotBeFlattenedIntoAStableHostingSeed(@TempDir Path root) {
        var joint = new GroupMembership(new io.hyperraft.core.membership.model.JointMembership(
                GroupMembershipConfig.voters(Set.of(LOCAL, PEER)),
                new GroupMembershipConfig(Set.of(PEER), Set.of(LOCAL))), 7);
        var catalog = new FileReplicaHostingCatalog(root, LOCAL);
        assertThrows(IllegalArgumentException.class,
                () -> catalog.initialize(Map.of(GROUP, joint)));
        assertTrue(catalog.initialize(Map.of()).isEmpty());
    }

    @Test
    void tombstoneOverridesStaleConfigAndRehostPurgesOldReplicaData(@TempDir Path root)
            throws Exception {
        GroupMembership configured = GroupMembership.bootstrap(GroupMembershipConfig.voters(Set.of(LOCAL,
                        PEER)));
        FileReplicaHostingCatalog catalog = new FileReplicaHostingCatalog(root, LOCAL);
        assertEquals(Set.of(GROUP), catalog.initialize(Map.of(GROUP, configured)).keySet());
        assertTrue(catalog.tombstone(GROUP));
        Path oldData = ReplicaStorageDirectory.at(root, LOCAL, GROUP).path().resolve("log.data");
        Files.createDirectories(oldData.getParent());
        Files.write(oldData, new byte[] {1, 2, 3});

        FileReplicaHostingCatalog restarted = new FileReplicaHostingCatalog(root, LOCAL);
        assertTrue(restarted.initialize(Map.of(GROUP, configured)).isEmpty());
        GroupMembershipConfig newSeed =
                new GroupMembershipConfig(Set.of(PEER), Set.of(LOCAL));
        assertTrue(restarted.ensure(GROUP, newSeed));
        assertFalse(Files.exists(oldData));
        assertFalse(restarted.ensure(GROUP, newSeed));
        assertEquals(newSeed, new FileReplicaHostingCatalog(root, LOCAL)
                .initialize(Map.of(GROUP, configured)).get(GROUP).membership());
    }

    @Test
    void corruptionFailsClosedAndNewHostMustBeLearner(@TempDir Path root) throws Exception {
        FileReplicaHostingCatalog catalog = new FileReplicaHostingCatalog(root, LOCAL);
        catalog.initialize(Map.of());
        assertThrows(IllegalArgumentException.class,
                () -> catalog.ensure(GROUP,
                        new GroupMembershipConfig(Set.of(LOCAL), Set.of(PEER))));
        assertTrue(catalog.ensure(GROUP,
                new GroupMembershipConfig(Set.of(PEER), Set.of(LOCAL))));
        Path file = NodeStorageDirectory.at(root, LOCAL).path().resolve("replica-hosting.data");
        byte[] bytes = Files.readAllBytes(file);
        bytes[bytes.length - 1] ^= 1;
        Files.write(file, bytes);
        assertThrows(IllegalStateException.class,
                () -> new FileReplicaHostingCatalog(root, LOCAL));
    }
}
