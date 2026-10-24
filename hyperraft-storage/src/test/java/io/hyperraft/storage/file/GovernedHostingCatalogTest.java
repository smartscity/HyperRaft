package io.hyperraft.storage.file;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.governance.AdminStepInput;
import io.hyperraft.core.governance.AdminStepIntent;
import io.hyperraft.core.governance.AdminStepTicket;
import io.hyperraft.core.governance.AdminStepVersions;
import io.hyperraft.core.governance.HostingMutation;
import io.hyperraft.core.governance.HostingState;
import io.hyperraft.core.governance.HostingVersion;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.leadership.LeadershipConfirmation;
import io.hyperraft.core.leadership.ReplicaIncarnation;
import io.hyperraft.core.membership.model.CommittedRemoval;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.MembershipDigest;
import io.hyperraft.core.membership.model.StableMembership;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class GovernedHostingCatalogTest {
    private static final ClusterId CLUSTER = new ClusterId("cluster");
    private static final NodeId LOCAL = new NodeId("local");
    private static final NodeId LEADER = new NodeId("leader");
    private static final GroupId GROUP = new GroupId("group");
    private static final GroupMembershipConfig SEED = new GroupMembershipConfig(Set.of(LEADER), Set.of(LOCAL));
    private final UUID authority = UUID.randomUUID();
    private final UUID incarnation = UUID.randomUUID();
    @TempDir Path root;

    @Test
    void versionAndAttributionPublishTogetherAndAnotherGroupInvalidatesPreparedVersion() throws Exception {
        HostingVersion initial;
        AdminStepTicket ticket;
        try (var catalog = open(true)) {
            catalog.initialize(Map.of());
            initial = catalog.observe(GROUP).version();
            var intent = ensure(catalog, GROUP);
            ticket = AdminStepTicket.issued(intent, 1);
            catalog.validatePreparation(intent, true);
            assertEquals(HostingState.ABSENT, catalog.observe(GROUP).state(), "preparation has no effect");
            assertThrows(IllegalStateException.class, () -> catalog.ensure(GROUP, SEED));
            catalog.ensureGoverned(intent, ticket, true);
            var hosted = catalog.observe(GROUP);
            assertEquals(initial.next(), hosted.version());
            assertTrue(hosted.lastMutation().matches(ticket));
            assertTrue(catalog.typed(GROUP));
            assertThrows(IllegalStateException.class, () -> catalog.ensureGoverned(intent, ticket, true));
            var stale = ensure(catalog, new GroupId("next"));
            var unrelated = ensure(catalog, new GroupId("other"));
            catalog.ensureGoverned(unrelated, AdminStepTicket.issued(unrelated, 2), false);
            assertThrows(IllegalStateException.class,
                    () -> catalog.ensureGoverned(stale, AdminStepTicket.issued(stale, 3), false));
        }
        try (var reopened = open(false)) {
            reopened.initialize(Map.of());
            assertEquals(initial.catalogEpoch(), reopened.observe(GROUP).version().catalogEpoch());
            assertEquals(3, reopened.observe(GROUP).version().catalogRevision());
            assertTrue(reopened.observe(GROUP).lastMutation().matches(ticket));
            assertEquals(SEED, reopened.hosted().get(GROUP).membership());
            assertEquals(SEED, reopened.genesis(GROUP));
            assertEquals(42, reopened.hosted().get(GROUP).admissionAfterConfigurationIndex());
        }
    }

    @Test
    void newLifetimePersistsGenesisWithoutInventingLocalMembership() {
        var genesis = GroupMembershipConfig.voters(Set.of(LEADER));
        try (var catalog = open(true)) {
            catalog.initialize(Map.of());
            var actual = catalog.observe(GROUP);
            var input = new AdminStepInput.Ensure(genesis, 97);
            var intent = new AdminStepIntent(authority, UUID.randomUUID(), UUID.randomUUID(), CLUSTER,
                    GROUP, LOCAL, incarnation, new AdminStepVersions.Hosting(actual.version(), actual.state()), input);
            catalog.ensureGoverned(intent, AdminStepTicket.issued(intent, 1), false);
        }
        try (var recovered = open(false)) {
            var hosted = recovered.initialize(Map.of()).get(GROUP);
            assertEquals(genesis, hosted.membership());
            assertEquals(97, hosted.admissionAfterConfigurationIndex());
            assertFalse(hosted.bootstrap().contains(LOCAL));
            assertEquals(genesis, recovered.genesis(GROUP));
        }
    }

    @Test
    void restartFinishesTombstoneWithOriginalProvenanceBeforeRehosting() throws Exception {
        AdminStepTicket destroy;
        HostingVersion tombstone;
        Path oldData = NodeStorageDirectory.at(root, LOCAL).replica(GROUP).path().resolve("old.log");
        try (var catalog = open(true)) {
            catalog.initialize(Map.of());
            var create = ensure(catalog, GROUP);
            catalog.ensureGoverned(create, AdminStepTicket.issued(create, 1), false);
            Files.createDirectories(oldData.getParent());
            Files.writeString(oldData, "old replica bytes");
            var removal = destroy(catalog);
            destroy = AdminStepTicket.issued(removal, 2);
            catalog.validatePreparation(removal, false);
            catalog.tombstoneGoverned(removal, destroy);
            tombstone = catalog.observe(GROUP).version();
            assertEquals(HostingState.TOMBSTONED, catalog.observe(GROUP).state());
            assertTrue(catalog.observe(GROUP).cleanupPending());
            assertTrue(Files.exists(oldData), "tombstone publication precedes physical purge");
        }
        try (var recovered = open(false)) {
            assertEquals(HostingState.TOMBSTONED, recovered.observe(GROUP).state());
            assertTrue(recovered.initialize(Map.of()).isEmpty());
            var cleaned = recovered.observe(GROUP);
            assertEquals(tombstone.next(), cleaned.version());
            assertEquals(HostingState.CLEANED, cleaned.state());
            assertEquals(HostingMutation.Effect.CLEANED, cleaned.lastMutation().effect());
            assertTrue(cleaned.lastMutation().matches(destroy));
            assertFalse(Files.exists(oldData));
            recovered.purgeRemoved(GROUP);
            assertEquals(cleaned.version(), recovered.observe(GROUP).version(), "duplicate cleanup does not mutate");
            var rehost = ensure(recovered, GROUP);
            recovered.ensureGoverned(rehost, AdminStepTicket.issued(rehost, 3), false);
            assertEquals(HostingState.HOSTED, recovered.observe(GROUP).state());
            assertEquals(cleaned.version().next(), recovered.observe(GROUP).version());
            assertThrows(IllegalStateException.class, () -> recovered.tombstoneGoverned(
                    removalFrom(destroy), destroy));
        }
    }

    @Test
    void migrationIsExplicitExclusiveAndMissingUsedCatalogCannotBeInitializedAgain() throws Exception {
        try (var old = new FileReplicaHostingCatalog(root, LOCAL)) {
            old.initialize(Map.of());
            old.ensure(GROUP, SEED, true);
        }
        assertThrows(IllegalStateException.class, () -> open(false));
        HostingVersion migrated;
        try (var catalog = open(true)) {
            catalog.initialize(Map.of());
            migrated = catalog.observe(GROUP).version();
            assertEquals(1, migrated.catalogRevision());
            assertNull(catalog.observe(GROUP).lastMutation());
            assertNull(catalog.genesis(GROUP), "v1 dynamic seed must not become attested genesis");
            assertEquals(-1, catalog.hosted().get(GROUP).admissionAfterConfigurationIndex());
            assertTrue(catalog.typed(GROUP));
            assertThrows(IllegalStateException.class, () -> open(false), "second owner must not acquire storage");
        }
        assertThrows(IllegalStateException.class, () -> new FileReplicaHostingCatalog(root, LOCAL));
        assertThrows(IllegalStateException.class, () -> new FileReplicaHostingCatalog(
                root, CLUSTER, LOCAL, UUID.randomUUID(), false));
        try (var correct = open(false)) {
            assertEquals(migrated, correct.observe(GROUP).version(), "failed open releases its lease");
        }
        Files.delete(nodePath("replica-hosting.data"));
        assertThrows(IllegalStateException.class, () -> open(true), "used marker forbids silent reimport");
    }

    @Test
    void ambiguousPublicationPoisonsAdmissionAndUnownedDataIsNotAdopted() throws Exception {
        try (var catalog = open(true)) {
            catalog.initialize(Map.of());
            Path unowned = NodeStorageDirectory.at(root, LOCAL).replica(GROUP).path();
            Files.createDirectories(unowned);
            var orphan = ensure(catalog, GROUP);
            assertThrows(IllegalStateException.class, () -> catalog.validatePreparation(orphan, false));
            Files.delete(unowned);
            var create = ensure(catalog, GROUP);
            byte[] before = Files.readAllBytes(nodePath("replica-hosting.data"));
            Files.createDirectory(nodePath("replica-hosting.data.tmp"));
            assertThrows(StorageIoFailure.class,
                    () -> catalog.ensureGoverned(create, AdminStepTicket.issued(create, 1), false));
            assertArrayEquals(before, Files.readAllBytes(nodePath("replica-hosting.data")));
            assertThrows(IllegalStateException.class, () -> catalog.validatePreparation(create, false));
        }
        Files.delete(nodePath("replica-hosting.data.tmp"));
        try (var recovered = open(false)) {
            assertEquals(HostingState.ABSENT, recovered.observe(GROUP).state());
        }
    }

    @Test
    void codecsRejectCorruptionUnknownVersionAndAttributionContradictions() {
        var initial = new HostingCatalogImage(2, CLUSTER, LOCAL, new HostingVersion(UUID.randomUUID(), 1),
                Map.of(GROUP, new HostingCatalogRecord(true, true, SEED, 0, null)));
        byte[] bytes = HostingCatalogCodec.encode(initial);
        assertEquals(initial, HostingCatalogCodec.decode(bytes, LOCAL));
        assertThrows(IllegalStateException.class, () -> HostingCatalogCodec.decode(bytes, LEADER));
        byte[] unknownVersion = bytes.clone();
        java.nio.ByteBuffer.wrap(unknownVersion).putInt(4, 3);
        var crc = new java.util.zip.CRC32C();
        crc.update(unknownVersion, 0, unknownVersion.length - 4);
        java.nio.ByteBuffer.wrap(unknownVersion).putInt(unknownVersion.length - 4, (int) crc.getValue());
        assertThrows(IllegalStateException.class, () -> HostingCatalogCodec.decode(unknownVersion, LOCAL));
        bytes[bytes.length - 1] ^= 1;
        assertThrows(IllegalStateException.class, () -> HostingCatalogCodec.decode(bytes, LOCAL));
        assertThrows(IllegalArgumentException.class,
                () -> new HostingCatalogImage(2, CLUSTER, LOCAL, new HostingVersion(UUID.randomUUID(), 0), Map.of()));
        var attribution = new HostingMutation(authority, UUID.randomUUID(), UUID.randomUUID(), incarnation, 1,
                "0".repeat(64), HostingMutation.Action.ENSURE, HostingMutation.Effect.HOSTED, 2);
        assertThrows(IllegalArgumentException.class,
                () -> new HostingCatalogRecord(false, false, SEED, 0, attribution));
        assertThrows(IllegalArgumentException.class, () -> new HostingCatalogImage(2, CLUSTER, LOCAL,
                initial.version(), Map.of(GROUP, new HostingCatalogRecord(true, false, SEED, 0, attribution))));
    }

    private FileReplicaHostingCatalog open(boolean initialize) {
        return new FileReplicaHostingCatalog(root, CLUSTER, LOCAL, authority, initialize);
    }

    private AdminStepIntent ensure(FileReplicaHostingCatalog catalog, GroupId group) {
        var actual = catalog.observe(group);
        return new AdminStepIntent(authority, UUID.randomUUID(), UUID.randomUUID(), CLUSTER, group, LOCAL,
                incarnation, new AdminStepVersions.Hosting(actual.version(), actual.state()),
                new AdminStepInput.Ensure(SEED, 42));
    }

    private AdminStepIntent destroy(FileReplicaHostingCatalog catalog) {
        var actual = catalog.observe(GROUP);
        return new AdminStepIntent(authority, UUID.randomUUID(), UUID.randomUUID(), CLUSTER, GROUP, LOCAL,
                incarnation, new AdminStepVersions.Hosting(actual.version(), actual.state()), removal());
    }

    private AdminStepIntent removalFrom(AdminStepTicket ticket) {
        return new AdminStepIntent(ticket.authorityId(), ticket.operationId(), ticket.stepId(), ticket.clusterId(),
                ticket.groupId(), ticket.issuerNodeId(), ticket.issuerIncarnation(), ticket.expectedVersions(), removal());
    }

    private AdminStepInput.Destroy removal() {
        var members = new GroupMembership(new StableMembership(GroupMembershipConfig.voters(Set.of(LEADER))), 42);
        var evidence = new LeadershipConfirmation(CLUSTER, GROUP, LEADER,
                new ReplicaIncarnation(incarnation), 4, 42, MembershipDigest.of(members), 43, incarnation);
        return new AdminStepInput.Destroy(new CommittedRemoval(GROUP, LOCAL, members, 43, LEADER, 4), evidence);
    }

    private Path nodePath(String name) {
        return NodeStorageDirectory.at(root, LOCAL).path().resolve(name);
    }
}
