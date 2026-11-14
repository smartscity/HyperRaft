package io.hyperraft.storage.log;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.CRC32C;
import org.junit.jupiter.api.Test;

class TargetLogEncodingTest {
    @Test
    void logRecordBytesAndCrcAreIdenticalAtHeapSliceAndDirectOffsets() {
        var entry = new LogEntry(2, 3, new byte[] {1, 2, 3});
        byte[] prefix = HexFormat.of().parseHex("4852524300000001000000000000000200000000000000030100000003010203");
        byte[] golden = withChecksum(prefix);
        var codec = new LogRecordCodec();
        assertArrayEquals(golden, codec.encode(entry).array());
        for (ByteBuffer buffer : buffers()) {
            buffer.order(ByteOrder.LITTLE_ENDIAN).position(5);
            codec.encodeInto(entry, buffer);
            assertEquals(5 + golden.length, buffer.position());
            assertEquals(ByteOrder.LITTLE_ENDIAN, buffer.order());
            byte[] actual = new byte[golden.length];
            buffer.position(5).get(actual);
            assertArrayEquals(golden, actual);
            ByteBuffer record = ByteBuffer.wrap(actual);
            var header = codec.parseHeader(record.slice(0, LogRecordCodec.RECORD_HEADER_BYTES));
            assertEquals(entry, codec.decode(record, header));
            assertEquals(0, buffer.get(4));
            assertEquals(0, buffer.get(5 + golden.length));
        }
        for (LogEntry other : List.of(new LogEntry(1, 1, LogEntryKind.NO_OP, new byte[0]),
                new LogEntry(2, 1, LogEntryKind.CONFIGURATION, new byte[] {1}),
                new LogEntry(3, 1, new byte[32768]))) {
            ByteBuffer target = ByteBuffer.allocate(codec.encodedLength(other));
            codec.encodeInto(other, target);
            assertArrayEquals(codec.encode(other).array(), target.array());
        }
    }

    @Test
    void journalUpdateUsesUnchangedBytesAtNonzeroOffsets() {
        var metadata = new DurableLogMetadata(0, 0, 2, 1);
        byte[] prefix = HexFormat.of().parseHex("48524d55000000010000000000000009"
                + "0000000000000000000000000000000000000000000000020000000000000001");
        byte[] golden = withChecksum(prefix);
        var codec = new LogMetadataJournalCodec();
        assertArrayEquals(golden, codec.encodeUpdate(9, metadata));
        for (ByteBuffer target : buffers()) {
            target.order(ByteOrder.LITTLE_ENDIAN).position(7);
            codec.encodeUpdateInto(9, metadata, target);
            assertEquals(7 + 52, target.position());
            assertEquals(ByteOrder.LITTLE_ENDIAN, target.order());
            byte[] actual = new byte[52];
            target.position(7).get(actual);
            assertArrayEquals(golden, actual);
            assertEquals(metadata, codec.decodeUpdate(actual).metadata());
        }
    }

    @Test
    void shortReadOnlyAndOversizedRecordsFailBeforeMutation() {
        var codec = new LogRecordCodec();
        var entry = new LogEntry(1, 1, new byte[] {1});
        var target = ByteBuffer.allocate(33);
        assertThrows(IllegalArgumentException.class, () -> codec.encodeInto(entry, target));
        assertEquals(0, target.position());
        assertArrayEquals(new byte[33], target.array());
        assertThrows(IllegalArgumentException.class,
                () -> codec.encodeInto(entry, ByteBuffer.allocate(34).asReadOnlyBuffer()));
        assertThrows(IllegalArgumentException.class,
                () -> codec.encodeInto(new LogEntry(1, 1, new byte[32769]), ByteBuffer.allocate(65536)));
        var journal = new LogMetadataJournalCodec();
        assertThrows(IllegalArgumentException.class,
                () -> journal.encodeUpdateInto(1, DurableLogMetadata.empty(), ByteBuffer.allocate(51)));
    }

    private static List<ByteBuffer> buffers() {
        ByteBuffer outer = ByteBuffer.allocate(200);
        return List.of(ByteBuffer.allocate(100), outer.slice(13, 100), ByteBuffer.allocateDirect(100));
    }

    private static byte[] withChecksum(byte[] prefix) {
        CRC32C checksum = new CRC32C();
        checksum.update(prefix);
        return ByteBuffer.allocate(prefix.length + 4).put(prefix).putInt((int) checksum.getValue()).array();
    }
}
