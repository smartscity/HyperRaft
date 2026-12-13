package io.hyperraft.storage.log;

import java.nio.ByteBuffer;
import java.util.zip.CRC32C;

/**
 * Identifies the immutable segment checkpoint and the generation of all
 * publication frames in a v2 file. Each descriptor has its own page.
 */
record JournalHeader(long generation, DurableLogMetadata base) {
    static final int MAGIC = 0x4852504a;
    static final int VERSION = 2;
    static final int PAGE_BYTES = 4096;
    static final int BYTES = 3 * PAGE_BYTES;

    JournalHeader {
        if (generation <= 0) {
            throw LogRecordCodec.corrupt("invalid journal generation");
        }
    }

    /**
     * Builds the complete empty generation for atomic checkpoint replacement.
     */
    byte[] encode() {
        ByteBuffer bytes = ByteBuffer.allocate(BYTES);
        bytes.putInt(MAGIC).putInt(VERSION).putLong(generation)
                .putLong(base.boundaryIndex()).putLong(base.boundaryTerm())
                .putLong(base.lastIndex()).putLong(base.commitIndex());
        bytes.putInt(PAGE_BYTES - Integer.BYTES, checksum(bytes, PAGE_BYTES - Integer.BYTES));
        JournalWatermark initial = JournalWatermark.initial(this);
        bytes.position(PAGE_BYTES);
        bytes.put(initial.encode(this, 0)).put(initial.encode(this, 1));
        return bytes.array();
    }

    /**
     * Validates the checkpoint before accepting any descriptor or frame length.
     */
    static JournalHeader decode(ByteBuffer bytes) {
        if (bytes.remaining() < BYTES) {
            throw LogRecordCodec.corrupt("short journal header");
        }
        ByteBuffer page = checkedPage(bytes, 0, MAGIC);
        long generation = page.getLong();
        return new JournalHeader(generation, bounds(page.getLong(), page.getLong(),
                page.getLong(), page.getLong()));
    }

    /**
     * Decodes indexes supplied by storage with the typed corruption contract.
     */
    static DurableLogMetadata bounds(long boundary, long term, long last, long commit) {
        try {
            return new DurableLogMetadata(boundary, term, last, commit);
        } catch (IllegalStateException invalid) {
            throw LogRecordCodec.corrupt("invalid journal bounds");
        }
    }

    /**
     * Returns a verified page positioned at the generation field.
     */
    static ByteBuffer checkedPage(ByteBuffer bytes, int offset, int magic) {
        ByteBuffer page = bytes.slice(offset, PAGE_BYTES);
        int trailer = PAGE_BYTES - Integer.BYTES;
        if (page.getInt() != magic || page.getInt() != VERSION
                || page.getInt(trailer) != checksum(page, trailer)) {
            throw LogRecordCodec.corrupt("invalid journal page");
        }
        return page;
    }

    /**
     * Computes a CRC over the encoded prefix without changing the decode cursor.
     */
    static int checksum(ByteBuffer bytes, int length) {
        CRC32C crc = new CRC32C();
        crc.update(bytes.array(), bytes.arrayOffset(), length);
        return (int) crc.getValue();
    }
}
