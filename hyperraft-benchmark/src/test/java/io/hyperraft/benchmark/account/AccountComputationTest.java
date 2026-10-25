package io.hyperraft.benchmark.account;

import static io.hyperraft.benchmark.account.AccountModel.*;
import static org.junit.jupiter.api.Assertions.*;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Proves COW ordering, result identity, fact retention and atomic snapshot replay.
 */
class AccountComputationTest {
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
