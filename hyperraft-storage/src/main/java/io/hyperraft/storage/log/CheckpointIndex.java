package io.hyperraft.storage.log;

import io.hyperraft.core.log.LogEntry;
import java.util.Arrays;
import java.util.List;

/**
 * Stores positions relative to the first byte of one prepared generation.
 *
 * <p>Only the image owner writes this scratch index. It never exposes an
 * offset to readers or holds a reference to a segment, entry or buffer.
 */
final class CheckpointIndex {
    static final int MAX_BYTES = JournalWatermark.MAX_ENTRIES * (Integer.BYTES + Long.BYTES);
    private int[] offsets = new int[64];
    private long[] terms = new long[64];

    /**
     * Record the already validated frame in the same order as its bytes.
     * A rejected frame leaves any earlier prefix intact.
     */
    void stage(List<LogEntry> entries, int start, int offset, int end) {
        int required = start + entries.size();
        if (required > offsets.length) {
            int capacity = Math.min(JournalWatermark.MAX_ENTRIES, Math.max(required, offsets.length * 2));
            offsets = Arrays.copyOf(offsets, capacity);
            terms = Arrays.copyOf(terms, capacity);
        }
        for (LogEntry entry : entries) {
            offsets[start] = offset;
            terms[start++] = entry.term();
            offset = Math.addExact(offset, LogRecordCodec.RECORD_OVERHEAD + entry.payloadLength());
        }
        if (offset != end) {
            throw LogRecordCodec.corrupt("checkpoint record length mismatch");
        }
    }

    /**
     * Fill only the unpublished suffix. The segment owner has checked that
     * the entire image fits at its current end, including after truncation.
     */
    void copyTo(int[] positions, long[] targetTerms, int start, int base, int count) {
        for (int i = 0; i < count; i++) {
            positions[start + i] = base + offsets[i];
        }
        System.arraycopy(terms, 0, targetTerms, start, count);
    }
}
