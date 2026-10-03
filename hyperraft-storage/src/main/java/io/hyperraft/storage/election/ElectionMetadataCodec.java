package io.hyperraft.storage.election;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.tools.binary.BinaryReader;
import io.hyperraft.tools.binary.BinaryWriter;

import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.zip.CRC32;

/**
 * Encodes and validates the version-one election metadata file.
 *
 * <p>The format contains a header, term, optional vote, and CRC32 trailer.
 * Format bounds and corruption checks belong here; durable replacement belongs
 * to {@link FileElectionMetadataStorage}.
 */
final class ElectionMetadataCodec {
    private static final int MAGIC = 0x4852454d;
    private static final int VERSION = 1;
    private static final int MAX_VOTE_BYTES = 1024;
    private static final int FIXED_BYTES = Integer.BYTES * 4 + Long.BYTES;
    static final int MAX_FILE_BYTES = FIXED_BYTES + MAX_VOTE_BYTES;

    ElectionMetadata decode(byte[] contents) {
        if (contents.length < FIXED_BYTES || contents.length > MAX_FILE_BYTES) {
            throw new IllegalStateException("invalid election metadata size");
        }
        ByteBuffer bytes = BinaryReader.wrap(contents, MAX_FILE_BYTES);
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
        if (checksum(contents, contents.length - Integer.BYTES) != expected) {
            throw new IllegalStateException("election metadata checksum mismatch");
        }
        return new ElectionMetadata(
                term, length == 0 ? null : new NodeId(new String(vote, StandardCharsets.UTF_8)));
    }

    byte[] encode(ElectionMetadata metadata) {
        Objects.requireNonNull(metadata, "metadata");
        byte[] vote =
                metadata.votedFor() == null
                        ? new byte[0]
                        : metadata.votedFor().value().getBytes(StandardCharsets.UTF_8);
        if (vote.length > MAX_VOTE_BYTES) {
            throw new IllegalArgumentException("votedFor is too long");
        }
        ByteBuffer bytes = BinaryWriter.allocate(FIXED_BYTES + vote.length);
        bytes.putInt(MAGIC).putInt(VERSION).putLong(metadata.currentTerm());
        BinaryWriter.putBytes(bytes, vote);
        bytes.putInt((int) checksum(bytes.array(), bytes.position()));
        return bytes.array();
    }

    private static long checksum(byte[] contents, int length) {
        CRC32 checksum = new CRC32();
        checksum.update(contents, 0, length);
        return checksum.getValue();
    }
}
