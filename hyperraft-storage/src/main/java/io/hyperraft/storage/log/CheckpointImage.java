package io.hyperraft.storage.log;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.file.DurableFileIo;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.List;
import lombok.RequiredArgsConstructor;

/**
 * Builds a single generation's segment payload on the serialized storage
 * owner. Only the encoded record range is copied. No journal buffer, file
 * handle or caller-owned reference survives preparation.
 *
 * <p>The image is never a read view or durability boundary. A failed journal
 * mutation requires the owner to reopen, discarding the whole image.
 */
@RequiredArgsConstructor
final class CheckpointImage {
    private static final int PAGE = 64 * 1024;
    private final long base;
    private final byte[][] pages = new byte[(JournalWatermark.MAX_BYTES + PAGE - 1) / PAGE][];
    private int length;
    private int count;

    /**
     * Copies one validated, contiguous journal batch before the I/O adapter
     * consumes the frame. A record can cross a page but never a segment.
     */
    void stage(List<LogEntry> entries, ByteBuffer records) {
        if (entries.isEmpty() || entries.getFirst().index() != base + count + 1
                || entries.size() > JournalWatermark.MAX_ENTRIES - count
                || !records.hasRemaining() || records.remaining() > JournalWatermark.MAX_BYTES - length) {
            throw new IllegalArgumentException("invalid checkpoint batch");
        }
        while (records.hasRemaining()) {
            int page = length / PAGE;
            int offset = length % PAGE;
            if (pages[page] == null) {
                pages[page] = new byte[PAGE];
            }
            int take = Math.min(PAGE - offset, records.remaining());
            records.get(pages[page], offset, take);
            length += take;
        }
        count += entries.size();
    }

    /**
     * Checks the forced tail against this generation before segment selection.
     * A partially populated image must never replace the journal.
     */
    int bytesFor(List<LogEntry> entries) {
        if (entries.size() != count || count == 0 || entries.getFirst().index() != base + 1
                || entries.getLast().index() != base + count) {
            throw new IllegalStateException("checkpoint image does not cover journal");
        }
        return length;
    }

    /**
     * Writes a complete image through the normal storage adapter. The segment
     * still owns the force and index publication after all pages succeed.
     */
    void writeTo(FileChannel channel, DurableFileIo io) throws IOException {
        long start = channel.position();
        for (int offset = 0; offset < length; offset += PAGE) {
            int expected = Math.min(PAGE, length - offset);
            var chunk = ByteBuffer.wrap(pages[offset / PAGE], 0, expected);
            io.write(channel, chunk);
            if (chunk.position() != expected || channel.position() != start + offset + expected) {
                throw new IOException("incomplete checkpoint image write");
            }
        }
    }
}
