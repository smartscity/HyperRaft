package io.hyperraft.storage.log;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.zip.CRC32C;

/**
 * Owns the versioned checksummed segment header and record wire format.
 */
final class LogRecordCodec {
    static final int HEADER_BYTES = 20;
    static final int RECORD_HEADER_BYTES = 29;
    static final int RECORD_OVERHEAD = RECORD_HEADER_BYTES + Integer.BYTES;
    static final int MAX_ENTRY_BYTES = LogFileCodec.MAX_ENTRY_BYTES;
    private static final int SEGMENT_MAGIC = 0x48525347;
    private static final int RECORD_MAGIC = 0x48525243;
    private static final int VERSION = 1;

    ByteBuffer header(long base) {
        ByteBuffer bytes = ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.BIG_ENDIAN);
        bytes.putInt(SEGMENT_MAGIC).putInt(VERSION).putLong(base);
        bytes.putInt(checksum(bytes.array(), 0, HEADER_BYTES - Integer.BYTES));
        bytes.flip();
        return bytes;
    }

    void validateHeader(ByteBuffer bytes, long base) {
        bytes.order(ByteOrder.BIG_ENDIAN);
        if (bytes.remaining() != HEADER_BYTES
                || bytes.getInt() != SEGMENT_MAGIC
                || bytes.getInt() != VERSION
                || bytes.getLong() != base
                || bytes.getInt() != checksum(bytes.array(), 0, HEADER_BYTES - Integer.BYTES)) {
            throw corrupt("segment header");
        }
    }

    ByteBuffer encode(LogEntry entry) {
        ByteBuffer bytes = ByteBuffer.allocate(encodedLength(entry)).order(ByteOrder.BIG_ENDIAN);
        encodeInto(entry, bytes);
        bytes.flip();
        return bytes;
    }

    /**
     * Validates one record's complete byte budget without allocating its representation.
     */
    int encodedLength(LogEntry entry) {
        int payloadLength = entry.payloadLength();
        if (payloadLength > MAX_ENTRY_BYTES) {
            throw new IllegalArgumentException("oversized LogEntry");
        }
        return RECORD_OVERHEAD + payloadLength;
    }

    /**
     * Writes the unchanged checksummed record into a bounded caller-owned region.
     *
     * <p>Capacity and writability are checked before mutation. The checksum covers
     * only this record at its current offset; caller order and surrounding bytes
     * remain unchanged. The codec retains neither the target nor a mutable cursor.
     */
    void encodeInto(LogEntry entry, ByteBuffer destination) {
        int length = encodedLength(entry);
        if (destination.isReadOnly() || destination.remaining() < length) {
            throw new IllegalArgumentException("log record destination is read-only or too small");
        }
        int start = destination.position();
        ByteOrder order = destination.order();
        try {
            destination.order(ByteOrder.BIG_ENDIAN);
            destination.putInt(RECORD_MAGIC).putInt(VERSION).putLong(entry.index())
                    .putLong(entry.term()).put(kindCode(entry.kind())).putInt(entry.payloadLength());
            entry.copyPayloadTo(destination);
            CRC32C checksum = new CRC32C();
            if (destination.hasArray()) {
                checksum.update(destination.array(), destination.arrayOffset() + start, length - Integer.BYTES);
            } else {
                checksum.update(destination.slice(start, length - Integer.BYTES));
            }
            destination.putInt((int) checksum.getValue());
        } finally {
            destination.order(order);
        }
    }

    RecordHeader parseHeader(ByteBuffer bytes) {
        bytes.order(ByteOrder.BIG_ENDIAN);
        if (bytes.remaining() != RECORD_HEADER_BYTES
                || bytes.getInt() != RECORD_MAGIC || bytes.getInt() != VERSION) {
            throw corrupt("record header");
        }
        long index = bytes.getLong();
        long term = bytes.getLong();
        byte kind = bytes.get();
        int length = bytes.getInt();
        if (index < 1 || term < 1 || length < 0 || length > MAX_ENTRY_BYTES) {
            throw corrupt("record bounds");
        }
        return new RecordHeader(index, term, kind, length);
    }

    LogEntry decode(ByteBuffer record, RecordHeader header) {
        int start = record.position();
        validate(record, header);
        byte[] payload = new byte[header.payloadLength()];
        record.position(start + RECORD_HEADER_BYTES);
        record.get(payload);
        return new LogEntry(header.index(), header.term(), kind(header.kind()), payload);
    }

    /**
     * Validates one record during recovery without materializing its payload.
     */
    void validate(ByteBuffer record, RecordHeader header) {
        record.order(ByteOrder.BIG_ENDIAN);
        int start = record.position();
        int length = RECORD_OVERHEAD + header.payloadLength();
        if (record.remaining() != length
                || record.getInt(start) != RECORD_MAGIC
                || record.getInt(start + 4) != VERSION
                || record.getInt(start + length - Integer.BYTES)
                        != checksum(record.array(), record.arrayOffset() + start,
                                length - Integer.BYTES)) {
            throw corrupt("record checksum or length");
        }
        kind(header.kind());
        if ((header.kind() == 2 && header.payloadLength() != 0)
                || (header.kind() == 3 && header.payloadLength() == 0)) {
            throw corrupt("record value");
        }
    }

    private byte kindCode(LogEntryKind kind) {
        return switch (kind) {
            case DATA -> 1;
            case NO_OP -> 2;
            case CONFIGURATION -> 3;
        };
    }

    private LogEntryKind kind(byte code) {
        return switch (code) {
            case 1 -> LogEntryKind.DATA;
            case 2 -> LogEntryKind.NO_OP;
            case 3 -> LogEntryKind.CONFIGURATION;
            default -> throw corrupt("record kind");
        };
    }

    private int checksum(byte[] bytes, int offset, int length) {
        CRC32C checksum = new CRC32C();
        checksum.update(bytes, offset, length);
        return (int) checksum.getValue();
    }

    static LogCorruptionFailure corrupt(String detail) {
        return new LogCorruptionFailure(detail);
    }

    record RecordHeader(long index, long term, byte kind, int payloadLength) {
        int totalBytes() {
            return RECORD_OVERHEAD + payloadLength;
        }
    }
}
