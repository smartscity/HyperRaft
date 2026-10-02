package io.hyperraft.storage.election;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.Base64;
import java.util.Objects;
import java.util.zip.CRC32;

public final class FileElectionMetadataStorage implements ElectionMetadataStorage {
    private static final int MAGIC = 0x4852454d;
    private static final int VERSION = 1;
    private static final int MAX_VOTE_BYTES = 1024;
    private final Path directory;
    private final Path file;

    public FileElectionMetadataStorage(Path root, NodeId nodeId, GroupId groupId) {
        Objects.requireNonNull(root, "root");
        Objects.requireNonNull(nodeId, "nodeId");
        Objects.requireNonNull(groupId, "groupId");
        directory = root.toAbsolutePath().normalize()
                .resolve(encode(nodeId.value())).resolve(encode(groupId.value()));
        file = directory.resolve("election.metadata");
    }

    @Override
    public ElectionMetadata load() {
        if (!Files.exists(file)) {
            return new ElectionMetadata(0, null);
        }
        try {
            byte[] contents = Files.readAllBytes(file);
            if (contents.length < 24 || contents.length > 24 + MAX_VOTE_BYTES) {
                throw new IllegalStateException("invalid election metadata size");
            }
            ByteBuffer bytes = ByteBuffer.wrap(contents).order(ByteOrder.BIG_ENDIAN);
            if (bytes.getInt() != MAGIC || bytes.getInt() != VERSION) {
                throw new IllegalStateException("invalid election metadata header");
            }
            long term = bytes.getLong();
            int length = bytes.getInt();
            if (length < 0 || length > MAX_VOTE_BYTES || bytes.remaining() != length + 4) {
                throw new IllegalStateException("invalid election metadata vote length");
            }
            byte[] vote = new byte[length];
            bytes.get(vote);
            long expected = Integer.toUnsignedLong(bytes.getInt());
            CRC32 checksum = new CRC32();
            checksum.update(contents, 0, contents.length - 4);
            if (checksum.getValue() != expected) {
                throw new IllegalStateException("election metadata checksum mismatch");
            }
            return new ElectionMetadata(term,
                    length == 0 ? null : new NodeId(new String(vote, StandardCharsets.UTF_8)));
        } catch (IOException exception) {
            throw new IllegalStateException("unable to load election metadata", exception);
        }
    }

    @Override
    public void save(ElectionMetadata metadata) {
        Objects.requireNonNull(metadata, "metadata");
        byte[] vote = metadata.votedFor() == null ? new byte[0]
                : metadata.votedFor().value().getBytes(StandardCharsets.UTF_8);
        if (vote.length > MAX_VOTE_BYTES) {
            throw new IllegalArgumentException("votedFor is too long");
        }
        ByteBuffer bytes = ByteBuffer.allocate(24 + vote.length).order(ByteOrder.BIG_ENDIAN);
        bytes.putInt(MAGIC).putInt(VERSION).putLong(metadata.currentTerm());
        bytes.putInt(vote.length).put(vote);
        CRC32 checksum = new CRC32();
        checksum.update(bytes.array(), 0, bytes.position());
        bytes.putInt((int) checksum.getValue());
        bytes.flip();
        try {
            Files.createDirectories(directory);
            Path temporary = directory.resolve("election.metadata.tmp");
            try (FileChannel channel = FileChannel.open(temporary,
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING,
                    StandardOpenOption.WRITE)) {
                while (bytes.hasRemaining()) {
                    channel.write(bytes);
                }
                channel.force(true);
            }
            Files.move(temporary, file, StandardCopyOption.ATOMIC_MOVE,
                    StandardCopyOption.REPLACE_EXISTING);
            try (FileChannel directoryChannel = FileChannel.open(directory,
                    StandardOpenOption.READ)) {
                directoryChannel.force(true);
            }
        } catch (IOException exception) {
            throw new IllegalStateException("unable to persist election metadata", exception);
        }
    }

    private static String encode(String value) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
}
