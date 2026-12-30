package io.hyperraft.storage.log;

import io.hyperraft.core.log.LogEntry;

import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/**
 * Encodes one atomic change to a journal prefix, including an isolated commit
 * with no records. Both readers and writers enforce the same progress rules.
 */
record JournalFrame(List<LogEntry> entries, DurableLogMetadata after) {
    private static final LogRecordCodec RECORDS = new LogRecordCodec();
    private static final int MAGIC = 0x48525046;
    private static final int OVERHEAD = 48;

    /**
     * Returns an out-of-capacity sentinel before an excessive list can overflow.
     */
    static int encodedBytes(List<LogEntry> entries) {
        if (entries.size() > JournalWatermark.MAX_ENTRIES) {
            return Integer.MAX_VALUE;
        }
        int size = OVERHEAD;
        for (LogEntry entry : entries) {
            size += RECORDS.encodedLength(entry);
            if (size > JournalWatermark.MAX_BYTES) {
                return Integer.MAX_VALUE;
            }
        }
        return size;
    }

    /**
     * Checks that this publication can extend the known prefix without changing
     * the checkpoint, skipping entries, or inventing committed positions.
     */
    long validate(DurableLogMetadata before, long previousTerm) {
        if (after.boundaryIndex() != before.boundaryIndex()
                || after.boundaryTerm() != before.boundaryTerm()
                || after.commitIndex() < before.commitIndex()
                || (entries.isEmpty() && after.commitIndex() == before.commitIndex())
                || after.lastIndex() - before.lastIndex() != entries.size()) {
            throw LogRecordCodec.corrupt("invalid journal progress");
        }
        long index = before.lastIndex();
        for (LogEntry entry : entries) {
            if (entry.index() != ++index || entry.term() < previousTerm) {
                throw LogRecordCodec.corrupt("journal record discontinuity");
            }
            previousTerm = entry.term();
        }
        return previousTerm;
    }

    /**
     * Encodes bounded v1 records and protects the frame's identity and bounds.
     */
    ByteBuffer encode(JournalHeader header, int sequence, int size) {
        return seal(header, sequence, prepare(entries, size));
    }

    /**
     * Encodes immutable records without a commit decision. The storage owner
     * holds this buffer only until it seals the same batch.
     */
    static ByteBuffer prepare(List<LogEntry> entries, int size) {
        ByteBuffer bytes = ByteBuffer.allocate(size);
        bytes.position(OVERHEAD - Integer.BYTES);
        for (LogEntry entry : entries) {
            RECORDS.encodeInto(entry, bytes);
        }
        return bytes;
    }

    /**
     * Binds the qualified bounds and protects both records and header
     * with the original frame checksum before any write.
     */
    ByteBuffer seal(JournalHeader header, int sequence, ByteBuffer bytes) {
        int size = bytes.capacity();
        int trailer = size - Integer.BYTES;
        if (bytes.position() != trailer) {
            throw new IllegalStateException("incorrect journal record length");
        }
        bytes.rewind().putInt(MAGIC).putInt(JournalHeader.VERSION).putLong(header.generation())
                .putInt(sequence).putInt(size).putInt(entries.size())
                .putLong(after.lastIndex()).putLong(after.commitIndex());
        bytes.position(trailer).putInt(JournalHeader.checksum(bytes, trailer));
        return bytes.flip();
    }

    /**
     * Selects only the segment-compatible records from this encoded frame.
     * Keep the framing arithmetic with the encoder, including the trailing CRC.
     */
    void stage(ByteBuffer encoded, CheckpointImage image) {
        image.stage(entries, encoded.slice(OVERHEAD - Integer.BYTES, encoded.remaining() - OVERHEAD));
    }

    /**
     * Consumes one complete checked frame, bounded by the selected descriptor.
     */
    static JournalFrame decode(ByteBuffer input, JournalHeader header, int sequence, int remainingEntries) {
        ByteBuffer bytes = input.slice();
        if (bytes.remaining() < OVERHEAD || bytes.getInt() != MAGIC
                || bytes.getInt() != JournalHeader.VERSION || bytes.getLong() != header.generation()
                || bytes.getInt() != sequence) {
            throw LogRecordCodec.corrupt("invalid journal frame identity");
        }
        int size = bytes.getInt();
        int count = bytes.getInt();
        if (size < OVERHEAD || size > bytes.limit() || count < 0 || count > remainingEntries
                || count > (size - OVERHEAD) / LogRecordCodec.RECORD_OVERHEAD) {
            throw LogRecordCodec.corrupt("invalid journal frame size");
        }
        int trailer = size - Integer.BYTES;
        if (bytes.getInt(trailer) != JournalHeader.checksum(bytes, trailer)) {
            throw LogRecordCodec.corrupt("journal frame checksum");
        }
        bytes.limit(trailer);
        DurableLogMetadata base = header.base();
        DurableLogMetadata after = JournalHeader.bounds(base.boundaryIndex(), base.boundaryTerm(),
                bytes.getLong(), bytes.getLong());
        ArrayList<LogEntry> entries = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            entries.add(readRecord(bytes));
        }
        if (bytes.hasRemaining()) {
            throw LogRecordCodec.corrupt("journal frame trailing bytes");
        }
        input.position(input.position() + size);
        return new JournalFrame(entries, after);
    }

    /**
     * Checks the v1 record length against the frame before decoding its payload.
     */
    private static LogEntry readRecord(ByteBuffer bytes) {
        if (bytes.remaining() < LogRecordCodec.RECORD_OVERHEAD) {
            throw LogRecordCodec.corrupt("short journal record header");
        }
        var header = RECORDS.parseHeader(bytes.slice(bytes.position(), LogRecordCodec.RECORD_HEADER_BYTES));
        if (header.totalBytes() > bytes.remaining()) {
            throw LogRecordCodec.corrupt("short journal record");
        }
        LogEntry entry = RECORDS.decode(bytes.slice(bytes.position(), header.totalBytes()), header);
        bytes.position(bytes.position() + header.totalBytes());
        return entry;
    }
}
