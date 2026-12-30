package io.hyperraft.storage.log;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.file.DurableFileIo;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.WritableByteChannel;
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
    private static final int PAYLOAD = JournalWatermark.MAX_BYTES - JournalHeader.BYTES;
    private static final int INDEXED_BYTES = (PAYLOAD - CheckpointIndex.MAX_BYTES) / PAGE * PAGE;
    private final long base;
    private final byte[][] pages = new byte[(PAYLOAD + PAGE - 1) / PAGE][];
    private CheckpointIndex index = new CheckpointIndex();
    private int length;
    private int count;

    /**
     * Copies one validated, contiguous journal batch before the I/O adapter
     * consumes the frame. A record can cross a page but never a segment.
     */
    void stage(List<LogEntry> entries, ByteBuffer records) {
        if (entries.isEmpty() || entries.getFirst().index() != base + count + 1
                || entries.size() > JournalWatermark.MAX_ENTRIES - count
                || !records.hasRemaining() || records.remaining() > PAYLOAD - length) {
            throw new IllegalArgumentException("invalid checkpoint batch");
        }
        int end = length + records.remaining();
        if (end > INDEXED_BYTES) {
            // Leave all pages available to large records without retaining
            // both a full byte image and a second set of primitive arrays.
            index = null;
        } else {
            index.stage(entries, count, length, end);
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
     * A byte-heavy generation still has all of its pages. The segment
     * owner rebuilds offsets from its records when this returns null.
     */
    CheckpointIndex index() {
        return index;
    }

    /**
     * Reserve a file only for a nontrivial generation whose whole prefix
     * is guaranteed to fit the first segment even if every page fills.
     */
    boolean canReserve(int available) {
        return length >= PAGE && available >= PAYLOAD;
    }

    /**
     * Transfer each page synchronously. The system channel needs only one
     * temporary buffer at a time. Injected adapters must finish each page.
     */
    void writeTo(FileChannel channel, DurableFileIo io) throws IOException {
        long start = channel.position();
        for (int offset = 0; offset < length; offset += PAGE) {
            int expected = Math.min(PAGE, length - offset);
            ByteBuffer chunk = ByteBuffer.wrap(pages[offset / PAGE], 0, expected);
            if (io == DurableFileIo.SYSTEM) {
                writePage(channel, chunk);
            } else {
                io.write(channel, chunk);
                if (channel.position() != start + offset + expected) {
                    throw new IOException("incomplete checkpoint image write");
                }
            }
            if (chunk.position() != expected) {
                throw new IOException("incomplete checkpoint page");
            }
        }
        if (channel.position() != start + length) {
            throw new IOException("checkpoint image length mismatch");
        }
    }

    /**
     * A short write resumes from the consumed position. No progress on
     * this blocking file fails the generation before the segment force.
     */
    static void writePage(WritableByteChannel channel, ByteBuffer page) throws IOException {
        while (page.hasRemaining()) {
            if (channel.write(page) <= 0) {
                throw new IOException("stalled checkpoint image write");
            }
        }
    }
}
