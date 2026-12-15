package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.hyperraft.benchmark.MatrixThreadCpu.Worker;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * Checks grouped deltas without depending on platform CPU clock availability.
 */
final class MatrixThreadCpuTest {
    @Test
    void groupsByWorkerSuffixAcrossReplicasAndKeepsMissingGroupsUnknown() {
        var a = new Worker(1, "hyperraft-node-1-2");
        var b = new Worker(2, "hyperraft-node-3-2");
        var state = new Worker(3, "hyperraft-node-2-state-1");
        var main = new Worker(4, "main");
        var transport = new Worker(5, "aeron-client");
        var start = new MatrixThreadCpu(Map.of(a, 12L, b, 35L, main, 7L, state, 1L, transport, 3L));
        var end = new MatrixThreadCpu(Map.of(a, 15L, b, 44L, main, 7L, state, 4L, transport, 4L));
        assertEquals(Map.of("driver", 0L, "node1", "UNKNOWN", "node2", 12L, "node3", "UNKNOWN",
                "node4", "UNKNOWN", "state", 3L, "aeron", 1L), start.delta(end));
    }

    @Test
    void rejectsChurnRenamesMissingAndRegressingCounters() {
        var worker = new Worker(1, "hyperraft-node-1-2");
        var other = new Worker(2, worker.name());
        var renamed = new Worker(1, "hyperraft-node-2-2");
        var start = new MatrixThreadCpu(Map.of(worker, 5L));
        for (var end : java.util.List.of(Map.of(other, 20L), Map.of(renamed, 20L),
                Map.of(worker, 4L), Map.of(worker, -1L), Map.of(worker, 6L, other, 1L))) {
            assertEquals("UNKNOWN", start.delta(new MatrixThreadCpu(end)).get("node2"));
        }
        assertEquals("UNKNOWN", new MatrixThreadCpu(Map.of(worker, -1L)).delta(start).get("node2"));
        assertEquals("UNKNOWN", start.delta(new MatrixThreadCpu(Map.of())).get("node2"));
    }
}
