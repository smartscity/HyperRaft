package io.hyperraft.storage.log;

import io.hyperraft.storage.file.AtomicStorageFile;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.zip.CRC32C;

/**
 * Represents durable logical log bounds independently of segment bytes.
 *
 * <p>The v1 codec remains for migration. LogMetadataJournal owns current durable
 * publication. A record beyond {@code lastIndex} is never recovered as accepted.
 */
record DurableLogMetadata(long boundaryIndex, long boundaryTerm, long lastIndex,
                          long commitIndex) {
    private static final int MAGIC = 0x48524d44;
    private static final int VERSION = 1;
    private static final int BYTES = 44;

    DurableLogMetadata {
        if (boundaryIndex < 0 || boundaryTerm < 0
                || (boundaryIndex == 0 && boundaryTerm != 0)
                || lastIndex < boundaryIndex || commitIndex < boundaryIndex
                || commitIndex > lastIndex) {
            throw new IllegalStateException("CORRUPT_LOG: invalid durable log bounds");
        }
    }

    static DurableLogMetadata empty() {
        return new DurableLogMetadata(0, 0, 0, 0);
    }

    static DurableLogMetadata load(AtomicStorageFile file) {
        byte[] raw = file.read(BYTES);
        if (raw.length != BYTES) {
            throw new IllegalStateException("CORRUPT_LOG: invalid metadata length");
        }
        ByteBuffer bytes = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN);
        if (bytes.getInt() != MAGIC || bytes.getInt() != VERSION) {
            throw new IllegalStateException("CORRUPT_LOG: unsupported metadata format");
        }
        DurableLogMetadata result = new DurableLogMetadata(bytes.getLong(), bytes.getLong(),
                bytes.getLong(), bytes.getLong());
        CRC32C checksum = new CRC32C();
        checksum.update(raw, 0, BYTES - Integer.BYTES);
        if ((int) checksum.getValue() != bytes.getInt()) {
            throw new IllegalStateException("CORRUPT_LOG: metadata checksum mismatch");
        }
        return result;
    }

    void save(AtomicStorageFile file) {
        ByteBuffer bytes = ByteBuffer.allocate(BYTES).order(ByteOrder.BIG_ENDIAN);
        bytes.putInt(MAGIC).putInt(VERSION).putLong(boundaryIndex).putLong(boundaryTerm)
                .putLong(lastIndex).putLong(commitIndex);
        CRC32C checksum = new CRC32C();
        checksum.update(bytes.array(), 0, BYTES - Integer.BYTES);
        bytes.putInt((int) checksum.getValue());
        file.replace(bytes.array());
    }
}
