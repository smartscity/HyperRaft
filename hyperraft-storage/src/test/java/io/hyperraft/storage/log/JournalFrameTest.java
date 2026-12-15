package io.hyperraft.storage.log;

import io.hyperraft.core.log.LogEntry;
import java.nio.ByteBuffer;
import java.util.List;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Separates structural and semantic rejection from ordinary checksum damage.
 */
class JournalFrameTest {
    private static final JournalHeader HEADER = new JournalHeader(21, new DurableLogMetadata(4, 2, 5, 5));
    private static final LogEntry ENTRY = new LogEntry(6, 3, new byte[] {1});
    private static final DurableLogMetadata AFTER = new DurableLogMetadata(4, 2, 6, 5);

    @Test
    void recomputedOuterChecksumCannotHideInvalidDimensionsOrRecordDamage() {
        for (int[] change : new int[][] {
                {16, 3}, {20, Integer.MAX_VALUE}, {20, 47}, {24, -1}, {24, Integer.MAX_VALUE},
                {24, 0}, {44 + 25, Integer.MAX_VALUE}, {44 + 29, 0}}) {
            var bytes = encoded();
            bytes.putInt(change[0], change[1]);
            int trailer = bytes.limit() - Integer.BYTES;
            bytes.putInt(trailer, JournalHeader.checksum(bytes, trailer));
            assertThrows(LogCorruptionFailure.class, () -> JournalFrame.decode(bytes, HEADER, 1, 1));
        }
    }

    @Test
    void frameMustBelongToThisGenerationSequenceAndRemainingBudget() {
        var other = new JournalHeader(22, HEADER.base());
        assertThrows(LogCorruptionFailure.class, () -> JournalFrame.decode(encoded(), other, 1, 1));
        assertThrows(LogCorruptionFailure.class, () -> JournalFrame.decode(encoded(), HEADER, 2, 1));
        assertThrows(LogCorruptionFailure.class, () -> JournalFrame.decode(encoded(), HEADER, 1, 0));
        var valid = JournalFrame.decode(encoded(), HEADER, 1, 1);
        assertEquals(List.of(ENTRY), valid.entries());
        assertEquals(3, valid.validate(HEADER.base(), 2));
    }

    @Test
    void commitRegressionNoProgressTermRegressionAndGapsAreRejected() {
        var before = HEADER.base();
        for (JournalFrame invalid : List.of(
                new JournalFrame(List.of(), before),
                new JournalFrame(List.of(ENTRY), new DurableLogMetadata(4, 2, 6, 4)),
                new JournalFrame(List.of(ENTRY), new DurableLogMetadata(5, 2, 6, 5)),
                new JournalFrame(List.of(ENTRY), new DurableLogMetadata(4, 2, 7, 5)),
                new JournalFrame(List.of(new LogEntry(7, 3, new byte[0])), AFTER),
                new JournalFrame(List.of(new LogEntry(6, 1, new byte[0])), AFTER))) {
            assertThrows(LogCorruptionFailure.class, () -> invalid.validate(before, 2));
        }
    }

    private static ByteBuffer encoded() {
        var frame = new JournalFrame(List.of(ENTRY), AFTER);
        return frame.encode(HEADER, 1, JournalFrame.encodedBytes(frame.entries()));
    }
}
