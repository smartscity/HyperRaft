package io.hyperraft.storage.snapshot;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.identity.SnapshotId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.JointMembership;
import io.hyperraft.core.snapshot.Snapshot;
import io.hyperraft.core.snapshot.SnapshotImage;
import io.hyperraft.storage.file.ReplicaStorageDirectory;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.Set;
import java.util.zip.CRC32;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Durable publication, streaming transfer, and corruption boundaries. */
class FileSnapshotStorageTest {
    private static final GroupId GROUP = new GroupId("snapshot-group");
    private static final NodeId NODE = new NodeId("snapshot-node");

    @Test
    void savesAndReadsVerifiedChunks(@TempDir Path root) throws Exception {
        byte[] expected = new byte[70_000];
        Arrays.fill(expected, (byte) 7);
        FileSnapshotStorage store = new FileSnapshotStorage(root, NODE, GROUP);
        SnapshotDescriptor descriptor = store.save(12, 3, output -> output.write(expected));

        assertEquals(12, descriptor.snapshot().lastIncludedIndex());
        assertEquals(3, descriptor.snapshot().lastIncludedTerm());
        assertEquals(expected.length, descriptor.payloadLength());
        assertEquals(descriptor, store.latest().orElseThrow());
        try (SnapshotReader reader = store.open(descriptor)) {
            assertArrayEquals(Arrays.copyOfRange(expected, 0, 32_768),
                    reader.readChunk(0, 32_768));
            assertArrayEquals(Arrays.copyOfRange(expected, 32_768, 65_536),
                    reader.readChunk(32_768, 32_768));
            assertArrayEquals(Arrays.copyOfRange(expected, 65_536, expected.length),
                    reader.readChunk(65_536, 32_768));
        }
    }

    @Test
    void jointMembershipSurvivesSnapshotAndInstall(@TempDir Path root) {
        GroupMembership membership = new GroupMembership(new JointMembership(
                GroupMembershipConfig.voters(Set.of(new NodeId("A"), new NodeId("B"))),
                GroupMembershipConfig.voters(Set.of(new NodeId("B"), new NodeId("C")))), 9);
        FileSnapshotStorage source = new FileSnapshotStorage(root.resolve("source"), NODE, GROUP);
        SnapshotDescriptor descriptor = source.save(12, 3,
                output -> output.write(new byte[] {1, 2, 3}), membership);
        assertEquals(membership, source.latest().orElseThrow().membership());

        FileSnapshotStorage target = new FileSnapshotStorage(root.resolve("target"), NODE, GROUP);
        try (IncomingSnapshot incoming = target.beginInstall(descriptor)) {
            incoming.append(0, new byte[] {1, 2, 3});
            incoming.finish();
        }
        assertEquals(membership, target.latest().orElseThrow().membership());
    }

    @Test
    void partialInstallNeverPublishesAndDuplicateChunksAreVerified(@TempDir Path root) {
        byte[] payload = new byte[] {1, 2, 3, 4, 5, 6};
        FileSnapshotStorage source = new FileSnapshotStorage(root.resolve("source"), NODE, GROUP);
        SnapshotDescriptor descriptor = source.save(6, 2, output -> output.write(payload));
        FileSnapshotStorage target = new FileSnapshotStorage(root.resolve("target"), NODE, GROUP);

        try (IncomingSnapshot incomplete = target.beginInstall(descriptor)) {
            assertEquals(3, incomplete.append(0, new byte[] {1, 2, 3}));
            assertTrue(target.latest().isEmpty());
        }
        assertTrue(target.latest().isEmpty());

        try (IncomingSnapshot incoming = target.beginInstall(descriptor)) {
            assertEquals(3, incoming.append(0, new byte[] {1, 2, 3}));
            assertEquals(3, incoming.append(0, new byte[] {1, 2, 3}));
            assertThrows(SnapshotFailure.class,
                    () -> incoming.append(0, new byte[] {9, 2, 3}));
            assertThrows(SnapshotFailure.class,
                    () -> incoming.append(4, new byte[] {5}));
            assertEquals(6, incoming.append(3, new byte[] {4, 5, 6}));
            assertEquals(descriptor, incoming.finish());
        }
        assertEquals(descriptor, target.latest().orElseThrow());
    }

    @Test
    void corruptPayloadBlocksLoadAndFailedSaveKeepsOldSnapshot(@TempDir Path root)
            throws Exception {
        FileSnapshotStorage store = new FileSnapshotStorage(root, NODE, GROUP);
        SnapshotDescriptor previous = store.save(1, 1, output -> output.write(1));
        SnapshotImage failing = output -> {
            output.write(2);
            throw new IOException("capture failed");
        };
        assertThrows(SnapshotFailure.class, () -> store.save(2, 1, failing));
        assertEquals(previous, store.latest().orElseThrow());

        Path directory = ReplicaStorageDirectory.at(root, NODE, GROUP).path().resolve("snapshots");
        Path payload = directory.resolve("snap-1-" + previous.snapshot().snapshotId().value())
                .resolve("payload.bin");
        Files.write(payload, new byte[] {9});
        SnapshotFailure failure = assertThrows(SnapshotFailure.class, store::latest);
        assertEquals(SnapshotFailure.Reason.CORRUPT_SNAPSHOT, failure.reason());
    }

    @Test
    void unknownChecksummedManifestVersionIsRejected() {
        SnapshotManifestCodec codec = new SnapshotManifestCodec();
        SnapshotDescriptor descriptor = new SnapshotDescriptor(new Snapshot(
                new SnapshotId("a".repeat(64)), GROUP, 5, 2), 100);
        byte[] manifest = codec.manifest(descriptor);
        ByteBuffer.wrap(manifest).putInt(4, 99);
        CRC32 checksum = new CRC32();
        checksum.update(manifest, 0, manifest.length - Integer.BYTES);
        ByteBuffer.wrap(manifest).putInt(manifest.length - Integer.BYTES,
                (int) checksum.getValue());

        SnapshotFailure failure = assertThrows(SnapshotFailure.class,
                () -> codec.readManifest(manifest));
        assertEquals(SnapshotFailure.Reason.UNSUPPORTED_VERSION, failure.reason());
    }
}
