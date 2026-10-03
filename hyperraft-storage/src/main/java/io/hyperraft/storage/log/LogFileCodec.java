package io.hyperraft.storage.log;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;

/**
 * Owns persisted v1/v2/v3/v4 compatibility and integrity; independent of file
 * replacement.
 */
final class LogFileCodec {
    private static final int MAGIC = 0x48524c47;
    private static final int VERSION = 4;
    static final int MAX_FILE_BYTES = 64 * 1024 * 1024;
    static final int MAX_ENTRY_BYTES = 32 * 1024;

    LogState decode(byte[] raw) {
        if (raw.length < 24 || raw.length > MAX_FILE_BYTES) {
            throw new IllegalStateException("invalid log file size");
        }
        CRC32 checksum = new CRC32();
        checksum.update(raw, 0, raw.length - 4);
        ByteBuffer bytes = ByteBuffer.wrap(raw).order(ByteOrder.BIG_ENDIAN);
        if (bytes.getInt() != MAGIC) {
            throw new IllegalStateException("invalid log file header");
        }
        int version = bytes.getInt();
        if (version < 1 || version > VERSION) {
            throw new IllegalStateException("invalid log file version");
        }
        long committed = bytes.getLong();
        long boundaryIndex = version >= 3 ? bytes.getLong() : 0;
        long boundaryTerm = version >= 3 ? bytes.getLong() : 0;
        int count = bytes.getInt();
        int headerBytes = version >= 3 ? 40 : 24;
        if (raw.length < headerBytes || count < 0
                || count > (raw.length - headerBytes) / (version == 1 ? 20 : 21)) {
            throw new IllegalStateException("invalid log entry count");
        }
        ArrayList<LogEntry> entries = new ArrayList<>(count);
        for (long index = boundaryIndex + 1; index <= boundaryIndex + count; index++) {
            if (bytes.remaining() < (version == 1 ? 24 : 25)) {
                throw new IllegalStateException("truncated log entry");
            }
            long storedIndex = bytes.getLong();
            long term = bytes.getLong();
            LogEntryKind kind = version == 1 ? LogEntryKind.DATA : kind(bytes.get(), version);
            int length = bytes.getInt();
            if (storedIndex != index
                    || length < 0
                    || length > MAX_ENTRY_BYTES
                    || length > bytes.remaining() - 4) {
                throw new IllegalStateException("invalid log entry");
            }
            byte[] payload = new byte[length];
            bytes.get(payload);
            entries.add(new LogEntry(storedIndex, term, kind, payload));
        }
        if (bytes.remaining() != 4
                || Integer.toUnsignedLong(bytes.getInt()) != checksum.getValue()
                || committed < boundaryIndex
                || committed > boundaryIndex + entries.size()) {
            throw new IllegalStateException("log checksum or commit index invalid");
        }
        return new LogState(boundaryIndex, boundaryTerm, List.copyOf(entries), committed);
    }

    byte[] encode(LogState after) {
        int size = 40;
        for (LogEntry entry : after.entries()) {
            size = Math.addExact(size, 21 + entry.payload().length);
        }
        if (size > MAX_FILE_BYTES) {
            throw new IllegalStateException("log file size limit exceeded");
        }
        ByteBuffer bytes = ByteBuffer.allocate(size).order(ByteOrder.BIG_ENDIAN);
        bytes.putInt(MAGIC).putInt(VERSION).putLong(after.commitIndex())
                .putLong(after.boundaryIndex()).putLong(after.boundaryTerm());
        bytes.putInt(after.entries().size());
        for (LogEntry entry : after.entries()) {
            byte[] payload = entry.payload();
            bytes.putLong(entry.index())
                    .putLong(entry.term())
                    .put((byte) switch (entry.kind()) {
                        case DATA -> 1;
                        case NO_OP -> 2;
                        case CONFIGURATION -> 3;
                    });
            bytes.putInt(payload.length).put(payload);
        }
        CRC32 checksum = new CRC32();
        checksum.update(bytes.array(), 0, bytes.position());
        bytes.putInt((int) checksum.getValue());
        return bytes.array();
    }

    private static LogEntryKind kind(byte code, int version) {
        return switch (code) {
            case 1 -> LogEntryKind.DATA;
            case 2 -> LogEntryKind.NO_OP;
            case 3 -> {
                if (version < 4) {
                    throw new IllegalStateException("configuration entry in old log version");
                }
                yield LogEntryKind.CONFIGURATION;
            }
            default -> throw new IllegalStateException("invalid log entry kind");
        };
    }
}
