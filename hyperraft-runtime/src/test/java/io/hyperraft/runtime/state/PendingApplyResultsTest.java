package io.hyperraft.runtime.state;

import io.hyperraft.core.command.Command;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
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
    void sameIndexCandidatesStillRequireTheCompleteEntryIdentity() {
        var ledger = new PendingApplyResults();
        var original = new LogEntry(1, 2, new byte[] {1});
        var nextTerm = new LogEntry(1, 3, new byte[] {1});
        var otherPayload = new LogEntry(1, 2, new byte[] {2});
        var otherKind = new LogEntry(1, 2, LogEntryKind.CONFIGURATION, new byte[] {1});
        try (var first = ledger.reserve(Long.MAX_VALUE, () -> true);
             var replacement = ledger.reserve(Long.MAX_VALUE, () -> true);
             var payloadCandidate = ledger.reserve(Long.MAX_VALUE, () -> true);
             var kindCandidate = ledger.reserve(Long.MAX_VALUE, () -> true)) {
            first.bind(original);
            assertNull(ledger.find(nextTerm));
            assertNull(ledger.find(otherPayload));
            assertNull(ledger.find(otherKind));

            replacement.bind(nextTerm);
            payloadCandidate.bind(otherPayload);
            kindCandidate.bind(otherKind);
            assertSame(first, ledger.find(new LogEntry(1, 2, new byte[] {1})));
            assertSame(replacement, ledger.find(new LogEntry(1, 3, new byte[] {1})));
            assertSame(payloadCandidate, ledger.find(new LogEntry(1, 2, new byte[] {2})));
            assertSame(kindCandidate, ledger.find(otherKind));

            first.close();
            assertNull(ledger.find(original));
            assertSame(replacement, ledger.find(nextTerm));
            assertSame(payloadCandidate, ledger.find(otherPayload));
            assertSame(kindCandidate, ledger.find(otherKind));
        }
        assertNull(ledger.find(nextTerm));
        assertNull(ledger.find(otherPayload));
        assertNull(ledger.find(otherKind));
    }

    @Test
    void duplicateExactBindingCannotReplaceOrReleaseTheOriginalWaiter() {
        var ledger = new PendingApplyResults();
        var original = new LogEntry(7, 2, new byte[] {1, 2, 3});
        try (var first = ledger.reserve(Long.MAX_VALUE, () -> true)) {
            first.bind(original);
            var duplicate = ledger.reserve(Long.MAX_VALUE, () -> true);
            assertThrows(IllegalStateException.class,
                    () -> duplicate.bind(new LogEntry(7, 2, new byte[] {1, 2, 3})));
            duplicate.close();
            assertSame(first, ledger.find(original));
        }
        assertNull(ledger.find(original));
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

    @Test
    void lateSubscriptionRemembersProgressAndLaterPublicationSignalsAgain() {
        var ledger = new PendingApplyResults();
        try (var slot = ledger.reserve(Long.MAX_VALUE, () -> true)) {
            var calls = new java.util.concurrent.atomic.AtomicInteger();
            slot.published();
            slot.published();
            assertEquals(0, calls.get());
            slot.onCompletion(calls::incrementAndGet);
            assertEquals(1, calls.get());
            assertTrue(slot.completionPublished());
            assertThrows(IllegalStateException.class, () -> slot.onCompletion(() -> {}));
            slot.published();
            assertEquals(2, calls.get(), "consuming an earlier hint cannot suppress later progress");
            slot.close();
            slot.published();
            assertEquals(2, calls.get(), "closed waiting state cannot be signalled again");
        }
    }

    @Test
    void encodingAloneDoesNotPublishAndClosureDetachesNotification() {
        var ledger = new PendingApplyResults();
        var slot = ledger.reserve(Long.MAX_VALUE, () -> true);
        var calls = new java.util.concurrent.atomic.AtomicInteger();
        slot.onCompletion(calls::incrementAndGet);
        slot.applied(new Add(), 1L, codec(1));
        assertEquals(WriteApplication.State.READY, slot.state());
        assertFalse(slot.completionPublished());
        assertEquals(0, calls.get());
        slot.close();
        slot.published();
        assertEquals(0, calls.get());
    }

    @Test
    void invalidationIncludesUnboundReservations() {
        var ledger = new PendingApplyResults();
        try (var slot = ledger.reserve(Long.MAX_VALUE, () -> true)) {
            var calls = new java.util.concurrent.atomic.AtomicInteger();
            slot.onCompletion(calls::incrementAndGet);
            ledger.invalidate();
            assertEquals(1, calls.get());
            assertEquals(WriteApplication.State.WAITING, slot.state());
            ledger.invalidate();
            assertEquals(2, calls.get(), "an unresolved reservation must observe another invalidation");
            assertEquals(WriteApplication.State.WAITING, slot.state());
            slot.close();
            ledger.invalidate();
            assertEquals(2, calls.get());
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
