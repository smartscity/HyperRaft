package io.hyperraft.benchmark.account;

import static io.hyperraft.benchmark.account.AccountModel.*;
import static org.junit.jupiter.api.Assertions.*;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.HashMap;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * Proves COW ordering, result identity, fact retention and atomic snapshot replay.
 */
class AccountComputationTest {
    @ParameterizedTest
    @EnumSource(AccountHistoryPolicy.class)
    void missingAccountsAreStableRejectionsAcrossApplyReplayAndSnapshot(AccountHistoryPolicy policy)
            throws Exception {
        var machine = new AccountStateMachine(100, "", policy);
        var missingSource = new Request(1, 2, -1, 10);
        var missingDestination = new Request(2, 0, 2, 20);
        var valid = new Request(3, 0, -1, 10);
        Result rejected = machine.apply(missingSource);
        assertEquals(new Result(1, Status.CONFLICT, -1, -1, -1), rejected);
        assertEquals(rejected, machine.apply(missingSource));
        Batch batch = AccountComputation.prepare(machine.snapshot(),
                List.of(missingDestination, valid, missingDestination));
        var codec = new AccountCodec();
        assertEquals(List.of(Status.CONFLICT, Status.SUCCESS, Status.CONFLICT),
                machine.apply((Batch) codec.decode(codec.encode(batch))).stream().map(Result::status).toList());
        assertEquals(Status.CONFLICT, machine.apply(new Request(3, 2, -1, 1)).status());
        assertEquals(90, machine.snapshot().accounts().get(0).balance());
        assertEquals(1, machine.snapshot().outbox().size());
        assertEquals(3, machine.snapshot().receipts().size());
        var replayed = new AccountStateMachine(100, "", policy);
        replayed.apply((Request) codec.decode(codec.encode(missingSource)));
        replayed.apply(batch);
        assertEquals(machine.snapshot(), replayed.snapshot());
        var bytes = new ByteArrayOutputStream();
        machine.capture().writeTo(bytes);
        var restored = new AccountStateMachine(0, "", policy);
        restored.restore(restored.readSnapshot(new ByteArrayInputStream(bytes.toByteArray())));
        assertEquals(rejected, restored.apply(missingSource));
        assertEquals(machine.snapshot(), restored.snapshot());
    }

    @Test
    void staleCapacityRejectionCannotBorrowAnotherIntentsReceipt() throws Exception {
        var receipts = new HashMap<Long, Fact>();
        for (long id = 1; id < MAX_RECEIPTS; id++) {
            var denied = new Request(id, 0, -1, 101);
            receipts.put(id, new Fact(denied, new Result(id, Status.INSUFFICIENT_FUNDS, 100, -1, 0)));
        }
        var initial = new State(receipts.size(), State.initial(100).accounts(), receipts, List.of());
        var bytes = new ByteArrayOutputStream();
        AccountCodec.writeState(bytes, initial);
        var machine = new AccountStateMachine(0);
        machine.restore(machine.readSnapshot(new ByteArrayInputStream(bytes.toByteArray())));
        var reserved = new Request(MAX_RECEIPTS, 0, -1, 1);
        var declined = new Request(MAX_RECEIPTS + 1L, 0, -1, 60);
        var prepared = AccountComputation.prepare(machine.snapshot(), List.of(reserved, declined));
        assertEquals(Status.CAPACITY, prepared.results().getLast().status());
        assertEquals(1, prepared.facts().size());
        var other = new Request(declined.id(), 0, -1, 2);
        var known = machine.apply(other);
        var committed = machine.snapshot();
        var codec = new AccountCodec();
        var result = machine.apply((Batch) codec.decode(codec.encode(prepared)));
        assertEquals(Status.CONFLICT, result.getLast().status());
        assertSame(committed, machine.snapshot());
        assertEquals(Status.CONFLICT, machine.apply(declined).status());
        assertEquals(known, machine.apply(other));
        assertEquals(98, machine.snapshot().accounts().get(0).balance());
    }

    @Test
    void exactRetryPreparedFromAnEarlierReceiptSurvivesAnInterveningWrite() {
        var machine = new AccountStateMachine(100);
        var debit = new Request(1, 0, -1, 10);
        var result = machine.apply(debit);
        Batch retry = AccountComputation.prepare(machine.snapshot(), List.of(debit));
        assertTrue(retry.facts().isEmpty());
        machine.apply(new Request(2, 0, -1, 20));
        var committed = machine.snapshot();
        assertEquals(List.of(result), machine.apply(retry));
        assertSame(committed, machine.snapshot());
    }

    @Test
    void orderedDebitsSeeOverlayAndKeepEveryResultAndFact() throws Exception {
        var machine = new AccountStateMachine(100);
        State before = machine.snapshot();
        var first = new Request(1, 0, -1, 70);
        var second = new Request(2, 0, -1, 50);
        Batch batch = AccountComputation.prepare(before, List.of(first, second, first));
        assertSame(before, machine.snapshot(), "preparation cannot publish state");
        assertEquals(100, before.accounts().get(0).balance());
        assertEquals(List.of(Status.SUCCESS, Status.INSUFFICIENT_FUNDS, Status.SUCCESS),
                batch.results().stream().map(Result::status).toList());
        assertEquals(30, batch.results().get(1).sourceBalance());
        assertEquals(batch.results().getFirst(), batch.results().getLast());
        assertEquals(1, batch.changes().size());
        assertEquals(2, batch.facts().size());
        assertEquals(1, batch.events().size());
        AccountCodec codec = new AccountCodec();
        assertEquals(batch, codec.decode(codec.encode(batch)));
        assertEquals(batch.results(), machine.apply(batch));
        assertEquals(0, machine.commandCalculations());
        assertEquals(30, machine.snapshot().accounts().get(0).balance());
        assertEquals(batch.results(), codec.decodeResult(batch, codec.encodeResult(batch, batch.results())));
        var image = machine.capture();
        var bytes = new ByteArrayOutputStream();
        image.writeTo(bytes);
        var recovered = new AccountStateMachine(0);
        recovered.restore(recovered.readSnapshot(new ByteArrayInputStream(bytes.toByteArray())));
        assertEquals(machine.snapshot(), recovered.snapshot());
        assertEquals(batch.results().getFirst(), recovered.apply(first));
        assertEquals(30, recovered.snapshot().accounts().get(0).balance());
        assertEquals(1, recovered.snapshot().outbox().size());
    }

    @Test
    void crossAccountOrderAndConflictAreDeterministic() {
        var machine = new AccountStateMachine(100);
        State initial = machine.snapshot();
        Batch batch = AccountComputation.prepare(initial, List.of(
                new Request(1, 0, 1, 70), new Request(2, 1, 0, 150)));
        assertEquals(180, batch.results().getLast().destinationBalance());
        machine.apply(batch);
        assertEquals(180, machine.snapshot().accounts().get(0).balance());
        assertEquals(20, machine.snapshot().accounts().get(1).balance());
        assertEquals(2, machine.snapshot().accounts().get(0).version());
        State committed = machine.snapshot();
        Batch stale = AccountComputation.prepare(initial, List.of(new Request(3, 0, -1, 1)));
        assertEquals(Status.CONFLICT, machine.apply(stale).getFirst().status());
        assertSame(committed, machine.snapshot());
        var collision = new Request(1, 0, -1, 1);
        assertEquals(Status.CONFLICT, machine.apply(collision).status());
        assertEquals(committed, machine.snapshot());
    }
}
