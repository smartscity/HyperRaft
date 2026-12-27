package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.hyperraft.benchmark.account.AccountModel;
import io.hyperraft.benchmark.account.AccountStateMachine;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ProcessPhaseTest {
    @Test
    void threeDistinctPortsAndOneLocalOwner() {
        var ports = new ArrayList<>(List.of(20101, 20102, 20103));
        var topology = new ProcessTopology(1, ports);
        ports.set(0, 20102);
        assertEquals(20101, topology.ports().getFirst());
        assertThrows(IllegalArgumentException.class, () -> new ProcessTopology(0, ports));
        assertThrows(IllegalArgumentException.class, () -> new ProcessTopology(3, topology.ports()));
        assertThrows(IllegalArgumentException.class, () -> new ProcessTopology(0, List.of(1, 3000, 70000)));
    }

    @Test
    void missingSiblingAndDuplicateMarkersCannotPass(@TempDir Path root) {
        var phase = new ProcessPhase(root, 1, System.nanoTime());
        assertThrows(IllegalStateException.class, () -> phase.join("started"));
        assertThrows(FileAlreadyExistsException.class, () -> phase.join("started"));
        assertThrows(IllegalStateException.class, () -> phase.publishIndex("end", false, 0));
    }

    @Test
    void interruptionCannotBeConsumedByWait() {
        Thread.currentThread().interrupt();
        try {
            assertThrows(IllegalStateException.class, () -> ProcessPhase.await(() -> false, Long.MAX_VALUE));
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void onlyPublishedBoundaryIsObserved(@TempDir Path root) throws Exception {
        var phase = new ProcessPhase(root, 0, System.nanoTime() + 1_000_000_000L);
        assertEquals(513, phase.publishIndex("base", true, 513));
        assertEquals(513, phase.publishIndex("base", false, 512));
    }

    @Test
    void replicaVerificationRequiresExactReceiptAndHistory() {
        var machine = new AccountStateMachine(MatrixAccountFleet.BALANCE);
        machine.apply(new AccountModel.Request(1, 1, 0, 1));
        MatrixAccountFleet.verifyReplica(ProcessVoter.GROUP, 0, machine, 1);
        assertThrows(IllegalStateException.class,
                () -> MatrixAccountFleet.verifyReplica(ProcessVoter.GROUP, 1, machine, 2));
        var divergent = new AccountStateMachine(MatrixAccountFleet.BALANCE);
        divergent.apply(new AccountModel.Request(1, 0, 1, 1));
        assertThrows(IllegalStateException.class,
                () -> MatrixAccountFleet.verifyReplica(ProcessVoter.GROUP, 2, divergent, 1));
    }
}
