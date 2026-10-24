package io.hyperraft.storage.snapshot;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.identity.SnapshotId;
import io.hyperraft.core.snapshot.Snapshot;
import io.hyperraft.core.snapshot.SnapshotImage;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.storage.file.AtomicStorageFile;
import io.hyperraft.storage.file.ReplicaStorageDirectory;
import io.hyperraft.storage.snapshot.SnapshotFailure.Reason;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Optional;

/**
 * Replica-local streaming Snapshot adapter with checksum-checked atomic publication.
 *
 * <p>A checksummed pointer selects exactly one fully forced generation. Staging
 * directories have no authority after a crash. Call file methods on a shared
 * storage worker, not on the Replica dispatcher or Aeron poll thread.
 */
public final class FileSnapshotStorage implements SnapshotStorage {
    static final int MAX_CHUNK_BYTES = 32 * 1024;
    private static final String PAYLOAD = "payload.bin";
    private static final String MANIFEST = "manifest.bin";

    private final GroupId groupId;
    private final Path directory;
    private final AtomicStorageFile pointer;
    private final SnapshotManifestCodec codec = new SnapshotManifestCodec();

    public FileSnapshotStorage(Path root, NodeId nodeId, GroupId groupId) {
        this.groupId = groupId;
        directory = ReplicaStorageDirectory.at(root, nodeId, groupId).path().resolve("snapshots");
        pointer = new AtomicStorageFile(directory.resolve("current"));
    }

    @Override
    public synchronized Optional<SnapshotDescriptor> latest() {
        if (!pointer.exists()) {
            return Optional.empty();
        }
        try {
            String generation = codec.readPointer(pointer.read(SnapshotManifestCodec.MAX_POINTER_BYTES));
            return Optional.of(validate(directory.resolve(generation)));
        } catch (SnapshotFailure failure) {
            throw failure;
        } catch (RuntimeException failure) {
            throw new SnapshotFailure(Reason.CORRUPT_SNAPSHOT, "invalid current Snapshot", failure);
        }
    }

    @Override
    public SnapshotDescriptor save(long index, long term, SnapshotImage image,
                                   GroupMembership membership) {
        if (index < 1 || term < 0 || image == null) {
            throw new IllegalArgumentException("invalid Snapshot capture");
        }
        Path staging = staging();
        try {
            MessageDigest digest = digest();
            Path payload = staging.resolve(PAYLOAD);
            try (FileChannel channel = FileChannel.open(payload,
                    StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
                OutputStream out = new DigestOutputStream(Channels.newOutputStream(channel), digest);
                image.writeTo(out);
                out.flush();
                channel.force(true);
            }
            Snapshot snapshot = new Snapshot(new SnapshotId(HexFormat.of().formatHex(digest.digest())),
                    groupId, index, term);
            SnapshotDescriptor descriptor = new SnapshotDescriptor(
                    snapshot, Files.size(payload), membership);
            finishGeneration(staging, descriptor);
            return publish(staging, descriptor);
        } catch (IOException failure) {
            throw new SnapshotFailure(Reason.IO_FAILURE, "unable to save Snapshot", failure);
        } finally {
            removeStaging(staging);
        }
    }

    @Override
    public synchronized SnapshotReader open(SnapshotDescriptor descriptor) {
        try {
            Path generation = generation(descriptor);
            SnapshotDescriptor validated = validate(generation);
            if (!validated.equals(descriptor)) {
                throw new SnapshotFailure(Reason.CORRUPT_SNAPSHOT, "Snapshot descriptor mismatch");
            }
            return new FileSnapshotReader(descriptor,
                    FileChannel.open(generation.resolve(PAYLOAD), StandardOpenOption.READ));
        } catch (IOException failure) {
            throw new SnapshotFailure(Reason.IO_FAILURE, "unable to open Snapshot", failure);
        }
    }

    @Override
    public synchronized SnapshotReader openLatest() {
        return SnapshotStorage.super.openLatest();
    }

    @Override
    public IncomingSnapshot beginInstall(SnapshotDescriptor descriptor) {
        if (!descriptor.snapshot().groupId().equals(groupId)) {
            throw new SnapshotFailure(Reason.CORRUPT_SNAPSHOT, "wrong Snapshot Group");
        }
        return new FileIncomingSnapshot(this, descriptor, staging());
    }

    synchronized SnapshotDescriptor completeInstall(Path staging, SnapshotDescriptor descriptor) {
        try {
            finishGeneration(staging, descriptor);
            return publish(staging, descriptor);
        } catch (IOException failure) {
            throw new SnapshotFailure(Reason.IO_FAILURE, "unable to publish installed Snapshot", failure);
        }
    }

    private synchronized SnapshotDescriptor publish(Path staging, SnapshotDescriptor descriptor)
            throws IOException {
        Optional<SnapshotDescriptor> previous = latest();
        if (previous.isPresent()) {
            Snapshot current = previous.get().snapshot();
            if (current.lastIncludedIndex() > descriptor.snapshot().lastIncludedIndex()
                    || (current.lastIncludedIndex() == descriptor.snapshot().lastIncludedIndex()
                            && !previous.get().equals(descriptor))) {
                throw new SnapshotFailure(Reason.STALE_SNAPSHOT, "Snapshot position not newer");
            }
            if (previous.get().equals(descriptor)) {
                return previous.get();
            }
        }
        Path destination = generation(descriptor);
        if (Files.exists(destination)) {
            if (!validate(destination).equals(descriptor)) {
                throw new SnapshotFailure(Reason.CORRUPT_SNAPSHOT, "existing Snapshot generation mismatch");
            }
        } else {
            Files.move(staging, destination, StandardCopyOption.ATOMIC_MOVE);
            forceDirectory(directory);
        }
        pointer.replace(codec.pointer(destination.getFileName().toString()));
        previous.ifPresent(old -> {
            if (!old.equals(descriptor)) {
                removeStaging(generation(old));
            }
        });
        return descriptor;
    }

    private void finishGeneration(Path staging, SnapshotDescriptor descriptor) throws IOException {
        byte[] manifest = codec.manifest(descriptor);
        try (FileChannel channel = FileChannel.open(staging.resolve(MANIFEST),
                StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            ByteBuffer bytes = ByteBuffer.wrap(manifest);
            while (bytes.hasRemaining()) {
                channel.write(bytes);
            }
            channel.force(true);
        }
        if (!validate(staging).equals(descriptor)) {
            throw new SnapshotFailure(Reason.CORRUPT_SNAPSHOT, "Snapshot manifest mismatch");
        }
    }

    private SnapshotDescriptor validate(Path generation) {
        try {
            Path manifestPath = generation.resolve(MANIFEST);
            if (Files.size(manifestPath) > SnapshotManifestCodec.MAX_MANIFEST_BYTES) {
                throw new SnapshotFailure(Reason.CORRUPT_SNAPSHOT, "Snapshot manifest too large");
            }
            byte[] manifest = Files.readAllBytes(manifestPath);
            SnapshotDescriptor descriptor = codec.readManifest(manifest);
            if (!descriptor.snapshot().groupId().equals(groupId)) {
                throw new SnapshotFailure(Reason.CORRUPT_SNAPSHOT, "Snapshot Group mismatch");
            }
            Path payload = generation.resolve(PAYLOAD);
            if (Files.size(payload) != descriptor.payloadLength()) {
                throw new SnapshotFailure(Reason.CORRUPT_SNAPSHOT, "Snapshot payload length mismatch");
            }
            MessageDigest digest = digest();
            try (InputStream in = Files.newInputStream(payload)) {
                byte[] chunk = new byte[MAX_CHUNK_BYTES];
                int count;
                while ((count = in.read(chunk)) >= 0) {
                    digest.update(chunk, 0, count);
                }
            }
            String actual = HexFormat.of().formatHex(digest.digest());
            if (!actual.equals(descriptor.snapshot().snapshotId().value())) {
                throw new SnapshotFailure(Reason.CORRUPT_SNAPSHOT, "Snapshot payload checksum mismatch");
            }
            return descriptor;
        } catch (SnapshotFailure failure) {
            throw failure;
        } catch (IOException failure) {
            throw new SnapshotFailure(Reason.CORRUPT_SNAPSHOT, "Snapshot files incomplete", failure);
        }
    }

    private Path generation(SnapshotDescriptor descriptor) {
        Snapshot snapshot = descriptor.snapshot();
        return directory.resolve("snap-" + snapshot.lastIncludedIndex() + "-" + snapshot.snapshotId().value());
    }

    private Path staging() {
        try {
            Files.createDirectories(directory);
            return Files.createTempDirectory(directory, "pending-");
        } catch (IOException failure) {
            throw new SnapshotFailure(Reason.IO_FAILURE, "unable to create Snapshot staging", failure);
        }
    }

    static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException failure) {
            throw new AssertionError("JDK SHA-256 unavailable", failure);
        }
    }

    static void removeStaging(Path staging) {
        try {
            if (Files.isDirectory(staging)) {
                try (DirectoryStream<Path> children = Files.newDirectoryStream(staging)) {
                    for (Path child : children) {
                        Files.deleteIfExists(child);
                    }
                }
                Files.deleteIfExists(staging);
            }
        } catch (IOException ignored) {
            // An unreferenced generation has no authority; later cleanup may remove it.
        }
    }

    private void forceDirectory(Path path) throws IOException {
        try (FileChannel channel = FileChannel.open(path, StandardOpenOption.READ)) {
            channel.force(true);
        }
    }
}
