package io.hyperraft.storage.log;

import io.hyperraft.core.log.LogEntry;
import java.util.List;

/**
 * A complete prepared journal suffix and the publication crossing its limit.
 *
 * <p>Borrowed only during the storage owner's synchronous segment write.
 * The image owns the prefix bytes. The attached commands are encoded in
 * ordinary bounded chunks. No second image, payload copy or file is retained.
 */
record RolloverBatch(CheckpointImage image, List<LogEntry> prefix, List<LogEntry> incoming,
                     int imageBytes, int bytes) {
    /**
     * Fall back to normal packing if either input is unsuitable for a single
     * segment. The attachment starts at the next index even when the prior
     * tail is not yet committed.
     */
    static RolloverBatch plan(CheckpointImage image, List<LogEntry> prefix,
                              List<LogEntry> incoming, int space, LogRecordCodec codec) {
        if (image == null || prefix.isEmpty() || incoming.size() > JournalWatermark.MAX_ENTRIES) {
            return null;
        }
        int prepared = image.bytesFor(prefix);
        if (prepared > space) {
            return null;
        }
        int total = prepared;
        long previous = prefix.getLast().index();
        for (LogEntry entry : incoming) {
            if (entry.index() != ++previous) {
                throw LogRecordCodec.corrupt("rollover suffix discontinuity");
            }
            int length = codec.encodedLength(entry);
            if (length > space - total) {
                return null;
            }
            total += length;
        }
        return new RolloverBatch(image, prefix, incoming, prepared, total);
    }
}
