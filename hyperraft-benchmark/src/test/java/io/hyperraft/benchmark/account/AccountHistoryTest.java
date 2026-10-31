package io.hyperraft.benchmark.account;

import org.junit.jupiter.api.Test;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import static io.hyperraft.benchmark.account.AccountModel.*;
import static org.junit.jupiter.api.Assertions.*;

/**
 * Checks complete history equivalence and immutable roots across growth/restore.
 */
class AccountHistoryTest {
    @Test
    void copiedAndSharedModelsProduceIdenticalHistorySnapshotsAndRetries() throws Exception {
        var copied = new AccountStateMachine(100000, "", AccountHistoryPolicy.COPY);
        var shared = new AccountStateMachine(100000, "", AccountHistoryPolicy.SHARED);
        State old = null;
        for (int id = 1; id <= 2048; id++) {
            var request = new Request(id, id % 2, 1 - id % 2, id % 17 == 0 ? 1000000 : 1);
            assertEquals(copied.apply(request), shared.apply(request));
            if (id == 1024) {
                old = shared.snapshot();
            }
        }
        assertEquals(copied.snapshot(), shared.snapshot());
        assertEquals(1024, old.receipts().size());
        assertNull(old.receipts().get(1025L));
        assertEquals(1024 - 1024 / 17, old.outbox().size());
        var original = shared.snapshot().receipts().get(15L).request();
        assertEquals(copied.apply(original), shared.apply(original));
        assertEquals(Status.CONFLICT, shared.apply(new Request(15, 0, -1, 3)).status());
        ByteArrayOutputStream a = new ByteArrayOutputStream();
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        copied.capture().writeTo(a);
        shared.capture().writeTo(b);
        assertArrayEquals(a.toByteArray(), b.toByteArray());
        var restored = new AccountStateMachine(1, "", AccountHistoryPolicy.SHARED);
        restored.restore(restored.readSnapshot(new ByteArrayInputStream(b.toByteArray())));
        assertEquals(shared.snapshot(), restored.snapshot());
        var next = new Request(2049, 0, 1, 1);
        assertEquals(shared.apply(next), restored.apply(next));
        assertEquals(shared.snapshot(), restored.snapshot());
    }

    @Test
    void arbitraryIdsRemainIndexedAndOrderedOutboxSurvivesAllBlockBoundaries() {
        ReceiptHistory receipts = ReceiptHistory.copyOf(Map.of());
        OutboxHistory events = OutboxHistory.copyOf(List.of());
        var ids = new ArrayList<Long>();
        for (int i = 1; i <= MAX_RECEIPTS; i++) {
            ids.add((long) i * 1000003);
        }
        Collections.shuffle(ids, new Random(73));
        for (long id : ids) {
            var request = new Request(id, 0, 1, 1);
            receipts = receipts.add(new Fact(request, new Result(id, Status.SUCCESS, 1, 1, 1)));
            events = events.addEvent(new Event(id, 0, 1, 1));
        }
        assertEquals(MAX_RECEIPTS, receipts.size());
        for (int i = 0; i < ids.size(); i++) {
            assertEquals(ids.get(i).longValue(), receipts.get(ids.get(i)).request().id());
            assertEquals(ids.get(i).longValue(), events.get(i).requestId());
        }
        var sorted = receipts.keySet().stream().toList();
        assertEquals(ids.stream().sorted().toList(), sorted);
        var fullReceipts = receipts;
        var fullEvents = events;
        assertThrows(IllegalStateException.class, () -> fullReceipts.add(fullReceipts.get(ids.getFirst())));
        assertThrows(IllegalStateException.class, () -> fullEvents.addEvent(fullEvents.getFirst()));
        assertThrows(UnsupportedOperationException.class,
                () -> fullReceipts.entrySet().iterator().next().setValue(fullReceipts.get(ids.getFirst())));
        assertThrows(UnsupportedOperationException.class, () -> fullEvents.set(0, fullEvents.get(1)));
    }

    @Test
    void publicStateDefensivelyCopiesCallerOwnedCollections() {
        var accounts = new HashMap<>(State.initial(100).accounts());
        var receipts = new HashMap<Long, Fact>();
        var outbox = new ArrayList<Event>();
        State state = new State(0, accounts, receipts, outbox);
        accounts.clear();
        outbox.add(new Event(1, 0, 1, 1));
        receipts.put(1L, new Fact(new Request(1, 0, 1, 1),
                new Result(1, Status.SUCCESS, 1, 1, 1)));
        assertEquals(2, state.accounts().size());
        assertTrue(state.receipts().isEmpty());
        assertTrue(state.outbox().isEmpty());
    }
}
