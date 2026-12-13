package io.hyperraft.storage.log;

import java.nio.ByteBuffer;

/**
 * Binds one publication to its exact journal end and Raft bounds. A valid
 * pair always identifies the newest frame and its immediate predecessor.
 */
record JournalWatermark(int sequence, int end, DurableLogMetadata latest) {
    static final int MAX_FRAMES = 8192;
    static final int MAX_ENTRIES = 8192;
    static final int MAX_BYTES = JournalHeader.BYTES + 1024 * 1024;
    private static final int MAGIC = 0x48525053;

    /**
     * Both initial slots point to the same forced checkpoint.
     */
    static JournalWatermark initial(JournalHeader header) {
        return new JournalWatermark(0, JournalHeader.BYTES, header.base());
    }

    /**
     * Checks all three independent bounds, including the cost of an empty frame.
     */
    boolean fits(JournalHeader header, int count, int bytes) {
        return sequence < MAX_FRAMES && bytes <= MAX_BYTES - end
                && count <= MAX_ENTRIES - (latest.lastIndex() - header.base().lastIndex());
    }

    /**
     * Encodes one checksummed slot. The physical slot number is also protected.
     */
    ByteBuffer encode(JournalHeader header, int slot) {
        ByteBuffer page = ByteBuffer.allocate(JournalHeader.PAGE_BYTES);
        page.putInt(MAGIC).putInt(JournalHeader.VERSION).putLong(header.generation())
                .putInt(slot).putInt(sequence).putInt(end)
                .putLong(latest.lastIndex()).putLong(latest.commitIndex());
        int trailer = JournalHeader.PAGE_BYTES - Integer.BYTES;
        page.putInt(trailer, JournalHeader.checksum(page, trailer));
        return page.rewind();
    }

    /**
     * Locates a descriptor independently of the file's variable length.
     */
    static int offset(int slot) {
        return (slot + 1) * JournalHeader.PAGE_BYTES;
    }

    /**
     * Refuses stale generations, impossible offsets and misplaced descriptors.
     */
    static JournalWatermark decode(ByteBuffer bytes, JournalHeader header, int slot) {
        ByteBuffer page = JournalHeader.checkedPage(bytes, offset(slot), MAGIC);
        if (page.getLong() != header.generation() || page.getInt() != slot) {
            throw LogRecordCodec.corrupt("journal descriptor identity");
        }
        int sequence = page.getInt();
        int end = page.getInt();
        DurableLogMetadata base = header.base();
        DurableLogMetadata latest = JournalHeader.bounds(base.boundaryIndex(), base.boundaryTerm(),
                page.getLong(), page.getLong());
        if (sequence < 0 || sequence > MAX_FRAMES || (sequence > 0 && sequence % 2 != slot)
                || end < JournalHeader.BYTES || end > bytes.limit() || end > MAX_BYTES
                || latest.lastIndex() < base.lastIndex() || latest.commitIndex() < base.commitIndex()
                || latest.lastIndex() - base.lastIndex() > MAX_ENTRIES) {
            throw LogRecordCodec.corrupt("invalid journal descriptor bounds");
        }
        JournalWatermark decoded = new JournalWatermark(sequence, end, latest);
        if (sequence == 0 && !decoded.equals(initial(header))) {
            throw LogRecordCodec.corrupt("invalid initial journal descriptor");
        }
        return decoded;
    }

    /**
     * Keeps both independently validated slots available for replay checks.
     */
    record Pair(JournalWatermark previous, JournalWatermark current) {
        Pair {
            if (current.sequence() != 0 && (previous.sequence() + 1 != current.sequence()
                    || previous.end() >= current.end())) {
                throw LogRecordCodec.corrupt("nonadjacent journal descriptors");
            }
        }

        /**
         * Requires both checksums even when one slot would suffice to locate the tail.
         */
        static Pair decode(ByteBuffer bytes, JournalHeader header) {
            JournalWatermark first = JournalWatermark.decode(bytes, header, 0);
            JournalWatermark second = JournalWatermark.decode(bytes, header, 1);
            return first.sequence() > second.sequence() ? new Pair(second, first) : new Pair(first, second);
        }

        /**
         * Verifies the replayed position against each retained witness.
         */
        void verify(JournalWatermark position) {
            if ((position.sequence() == previous.sequence() && !position.equals(previous))
                    || (position.sequence() == current.sequence() && !position.equals(current))) {
                throw LogRecordCodec.corrupt("journal descriptor disagrees with frame");
            }
        }
    }
}
