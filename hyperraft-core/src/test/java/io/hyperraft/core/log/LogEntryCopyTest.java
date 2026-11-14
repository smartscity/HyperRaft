package io.hyperraft.core.log;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.jupiter.api.Test;

class LogEntryCopyTest {
    @Test
    void writesOwnedPayloadAtHeapAndDirectOffsetsWithoutExposingIt() {
        byte[] caller = {1, 2, 3};
        var entry = new LogEntry(1, 1, caller);
        caller[0] = 99;
        entry.payload()[1] = 99;
        for (ByteBuffer target : new ByteBuffer[] {ByteBuffer.allocate(10), ByteBuffer.allocateDirect(10)}) {
            target.order(ByteOrder.LITTLE_ENDIAN).position(2).limit(5);
            entry.copyPayloadTo(target);
            assertEquals(5, target.position());
            assertEquals(ByteOrder.LITTLE_ENDIAN, target.order());
            byte[] actual = new byte[3];
            target.position(2).get(actual);
            assertArrayEquals(new byte[] {1, 2, 3}, actual);
        }
    }

    @Test
    void rejectsShortTargetBeforeMutationAndHandlesEmptyPayload() {
        var target = ByteBuffer.wrap(new byte[] {9, 8, 7});
        target.position(1);
        assertThrows(IllegalArgumentException.class,
                () -> new LogEntry(1, 1, new byte[3]).copyPayloadTo(target));
        assertEquals(1, target.position());
        assertArrayEquals(new byte[] {9, 8, 7}, target.array());
        new LogEntry(1, 1, LogEntryKind.NO_OP, new byte[0]).copyPayloadTo(target);
        assertEquals(1, target.position());
    }
}
