package io.hyperraft.storage.log;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.UUID;
import java.util.zip.CRC32C;

/**
 * Owns the versioned guard, checkpoint and fixed-size metadata journal records.
 *
 * <p>Every structure is complete, big endian and independently checksummed. The
 * v2 guard deliberately cannot be read as the older 44-byte metadata format.
 */
final class LogMetadataJournalCodec {
    static final int GUARD_BYTES = 60;
    static final int HEADER_BYTES = 68;
    static final int RECORD_BYTES = 52;
    private static final int GUARD_MAGIC = 0x48524d44;
    private static final int HEADER_MAGIC = 0x48524d4a;
    private static final int RECORD_MAGIC = 0x48524d55;

    record Guard(UUID identity, DurableLogMetadata baseline) {}

    record Checkpoint(UUID identity, long sequence, DurableLogMetadata metadata) {}

    record Update(long sequence, DurableLogMetadata metadata) {}

    boolean isJournalGuard(byte[] raw) {
        if (raw.length < 8) {
            throw LogRecordCodec.corrupt("truncated metadata guard");
        }
        ByteBuffer bytes = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN);
        int magic = bytes.getInt();
        int version = bytes.getInt();
        if (magic != GUARD_MAGIC || (version != 1 && version != 2)) {
            throw LogRecordCodec.corrupt("unsupported metadata format");
        }
        return version == 2;
    }

    byte[] encodeGuard(UUID identity, DurableLogMetadata baseline) {
        ByteBuffer bytes = allocate(GUARD_BYTES, GUARD_MAGIC, 2);
        identity(bytes, identity);
        metadata(bytes, baseline);
        return checked(bytes);
    }

    Guard decodeGuard(byte[] raw) {
        ByteBuffer bytes = validate(raw, GUARD_BYTES, GUARD_MAGIC, 2);
        return new Guard(identity(bytes), metadata(bytes));
    }

    byte[] encodeCheckpoint(UUID identity, long sequence, DurableLogMetadata metadata) {
        ByteBuffer bytes = allocate(HEADER_BYTES, HEADER_MAGIC, 1);
        identity(bytes, identity);
        bytes.putLong(sequence);
        metadata(bytes, metadata);
        return checked(bytes);
    }

    Checkpoint decodeCheckpoint(byte[] raw) {
        ByteBuffer bytes = validate(raw, HEADER_BYTES, HEADER_MAGIC, 1);
        UUID identity = identity(bytes);
        long sequence = sequence(bytes);
        return new Checkpoint(identity, sequence, metadata(bytes));
    }

    byte[] encodeUpdate(long sequence, DurableLogMetadata metadata) {
        ByteBuffer bytes = ByteBuffer.allocate(RECORD_BYTES);
        encodeUpdateInto(sequence, metadata, bytes);
        return bytes.array();
    }

    /**
     * Encodes the unchanged update into journal-owned scratch at its current offset.
     */
    void encodeUpdateInto(long sequence, DurableLogMetadata metadata, ByteBuffer destination) {
        if (destination.isReadOnly() || destination.remaining() < RECORD_BYTES) {
            throw new IllegalArgumentException("metadata update destination is read-only or too small");
        }
        int start = destination.position();
        ByteOrder order = destination.order();
        try {
            destination.order(ByteOrder.BIG_ENDIAN);
            destination.putInt(RECORD_MAGIC).putInt(1).putLong(sequence);
            metadata(destination, metadata);
            CRC32C checksum = new CRC32C();
            if (destination.hasArray()) {
                checksum.update(destination.array(), destination.arrayOffset() + start,
                        RECORD_BYTES - Integer.BYTES);
            } else {
                checksum.update(destination.slice(start, RECORD_BYTES - Integer.BYTES));
            }
            destination.putInt((int) checksum.getValue());
        } finally {
            destination.order(order);
        }
    }

    Update decodeUpdate(byte[] raw) {
        ByteBuffer bytes = validate(raw, RECORD_BYTES, RECORD_MAGIC, 1);
        return new Update(sequence(bytes), metadata(bytes));
    }

    private static long sequence(ByteBuffer bytes) {
        long sequence = bytes.getLong();
        if (sequence < 0) {
            throw LogRecordCodec.corrupt("negative metadata sequence");
        }
        return sequence;
    }

    private static ByteBuffer allocate(int length, int magic, int version) {
        return ByteBuffer.allocate(length).order(ByteOrder.BIG_ENDIAN)
                .putInt(magic).putInt(version);
    }

    private static void identity(ByteBuffer bytes, UUID identity) {
        bytes.putLong(identity.getMostSignificantBits()).putLong(identity.getLeastSignificantBits());
    }

    private static UUID identity(ByteBuffer bytes) {
        return new UUID(bytes.getLong(), bytes.getLong());
    }

    private static void metadata(ByteBuffer bytes, DurableLogMetadata metadata) {
        bytes.putLong(metadata.boundaryIndex()).putLong(metadata.boundaryTerm())
                .putLong(metadata.lastIndex()).putLong(metadata.commitIndex());
    }

    private static DurableLogMetadata metadata(ByteBuffer bytes) {
        return new DurableLogMetadata(bytes.getLong(), bytes.getLong(), bytes.getLong(), bytes.getLong());
    }

    private static byte[] checked(ByteBuffer bytes) {
        CRC32C checksum = new CRC32C();
        checksum.update(bytes.array(), 0, bytes.capacity() - Integer.BYTES);
        bytes.putInt((int) checksum.getValue());
        return bytes.array();
    }

    private static ByteBuffer validate(byte[] raw, int length, int magic, int version) {
        if (raw.length != length) {
            throw LogRecordCodec.corrupt("invalid metadata journal structure length");
        }
        CRC32C checksum = new CRC32C();
        checksum.update(raw, 0, length - Integer.BYTES);
        ByteBuffer bytes = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN);
        if (bytes.getInt(length - Integer.BYTES) != (int) checksum.getValue()
                || bytes.getInt() != magic || bytes.getInt() != version) {
            throw LogRecordCodec.corrupt("metadata journal checksum or format mismatch");
        }
        return bytes;
    }
}
