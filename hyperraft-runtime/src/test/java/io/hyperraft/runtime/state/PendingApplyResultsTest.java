package io.hyperraft.runtime.state;

import io.hyperraft.core.command.Command;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PendingApplyResultsTest {
    private record Add() implements Command<Long> {
    }

    @Test
    void onlyTheFinalReleaseCanReturnToAnEmptyLedger() {
        var ledger = new PendingApplyResults();
        var entry = new LogEntry(1, 1, new byte[] {1});
        assertNull(ledger.find(entry));
        try (var active = ledger.reserve(Long.MAX_VALUE, () -> true)) {
            active.bind(entry);
            var other = ledger.reserve(Long.MAX_VALUE, () -> true);
            other.close();
            assertSame(active, ledger.find(entry));
        }
        assertNull(ledger.find(entry));
        try (var replacement = ledger.reserve(Long.MAX_VALUE, () -> true)) {
            replacement.bind(entry);
            assertSame(replacement, ledger.find(entry));
        }
    }

    @Test
    void identityIncludesTermAndPayloadAndClosingPreventsLateResult() {
        var ledger = new PendingApplyResults();
        var slot = ledger.reserve(Long.MAX_VALUE, () -> true);
        var entry = new LogEntry(1, 2, new byte[] {1});
        slot.bind(entry);
        assertSame(slot, ledger.find(new LogEntry(1, 2, new byte[] {1})));
        assertNull(ledger.find(new LogEntry(1, 3, new byte[] {1})));
        assertNull(ledger.find(new LogEntry(1, 2, new byte[] {2})));
        slot.close();
        slot.close();
        slot.applied(new Add(), 1L, new DefaultCommandCodec());
        assertEquals(WriteApplication.State.CLOSED, slot.state());
        assertNull(ledger.find(entry));
    }

    @Test
    void capacityIsReleasedExactlyOnceEvenWhenClosedBeforeBinding() {
        var ledger = new PendingApplyResults();
        List<WriteApplication> slots = new ArrayList<>();
        for (int i = 0; i < 4096; i++) {
            slots.add(ledger.reserve(Long.MAX_VALUE, () -> true));
        }
        assertThrows(RuntimeFailure.class, () -> ledger.reserve(Long.MAX_VALUE, () -> true));
        var first = slots.getFirst();
        first.close();
        first.close();
        first.bind(new LogEntry(1, 1, new byte[] {1}));
        try (var replacement = ledger.reserve(Long.MAX_VALUE, () -> true)) {
            assertThrows(RuntimeFailure.class, () -> ledger.reserve(Long.MAX_VALUE, () -> true));
        }
        slots.forEach(WriteApplication::close);
    }

    @Test
    void expiredAndIneligibleWritesDoNotInvokeResultEncoder() {
        var ledger = new PendingApplyResults();
        CommandCodec throwing = codec(-1);
        try (var expired = ledger.reserve(0, () -> true);
             var ineligible = ledger.reserve(Long.MAX_VALUE, () -> false)) {
            expired.applied(new Add(), 1L, throwing);
            ineligible.applied(new Add(), 1L, throwing);
            assertEquals(WriteApplication.State.WAITING, expired.state());
            assertEquals(WriteApplication.State.WAITING, ineligible.state());
        }
    }

    @Test
    void sizeLimitAndEncodingFailureDoNotEscapeIntoApply() {
        var ledger = new PendingApplyResults();
        for (int length : new int[] {32_768, 32_769, -1}) {
            try (var slot = ledger.reserve(Long.MAX_VALUE, () -> true)) {
                slot.applied(new Add(), 1L, codec(length));
                assertEquals(length == 32_768 ? WriteApplication.State.READY
                        : WriteApplication.State.ENCODE_FAILED, slot.state());
            }
        }
    }

    private CommandCodec codec(int length) {
        return new CommandCodec() {
            public byte[] encode(Command<?> command) {
                throw new UnsupportedOperationException();
            }

            public Command<?> decode(byte[] bytes) {
                throw new UnsupportedOperationException();
            }

            public <R> byte[] encodeResult(Command<R> command, R value) {
                if (length < 0) {
                    throw new IllegalArgumentException("injected encoder failure");
                }
                return new byte[length];
            }
        };
    }
}
