package io.hyperraft.storage.election;

import io.hyperraft.core.identity.NodeId;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import java.util.zip.CRC32;

/** Version-one election metadata bytes and checksum; performs no I/O. */
final class ElectionMetadataCodec {
    private static final int MAGIC = 0x4852454d;
    private static final int VERSION = 1;
    private static final int MAX_VOTE_BYTES = 1024;

    ElectionMetadata decode(byte[] contents) {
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
        ByteBuffer bytes = ByteBuffer.allocate(24 + vote.length).order(ByteOrder.BIG_ENDIAN);
        bytes.putInt(MAGIC).putInt(VERSION).putLong(metadata.currentTerm());
        bytes.putInt(vote.length).put(vote);
        CRC32 checksum = new CRC32();
        checksum.update(bytes.array(), 0, bytes.position());
        bytes.putInt((int) checksum.getValue());
        return bytes.array();
    }
}
