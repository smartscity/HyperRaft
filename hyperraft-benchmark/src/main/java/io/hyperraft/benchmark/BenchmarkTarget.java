package io.hyperraft.benchmark;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.LongAdder;

/**
 * Benchmark-only port for native cluster lifecycle and correctness observations.
 *
 * <p>The iteration thread owns startup, verification and shutdown. Each adapter
 * retains its native transport and storage; this is not a consensus API.
 */
public interface BenchmarkTarget extends AutoCloseable {
    /**
     * Lists the immutable Group identities driven by this iteration.
     */
    List<GroupId> groups();
    /**
     * Lists replica identities used in leadership distribution reports.
     */
    List<NodeId> nodes();
    /**
     * Waits within the supplied deadline for one ready leader per Group.
     */
    void awaitLeaders(Duration timeout);
    /**
     * Returns leader identity and term per Group; unavailable leadership fails.
     */
    Map<GroupId, String> leadership();
    /**
     * Opens an iteration-owned native client with bounded request admission.
     */
    BenchmarkWriteClient writeClient(int maxInflight);
    /**
     * Samples read-only native observations, retaining unknown values.
     */
    BenchmarkObservation observe();
    /**
     * Requires every healthy replica to reach the expected Counter within timeout.
     */
    void verify(Map<GroupId, Long> expected, Duration timeout);
    /**
     * Requires agreement inside confirmed-to-possibly-applied bounds after ambiguity.
     */
    void verifyAmbiguous(Map<GroupId, Long> expected,
                         Map<GroupId, LongAdder> ambiguous, Duration timeout);
    /**
     * Captures optional engine diagnostics outside the timed load generation.
     */
    default void captureDiagnostics(String boundary) {}

    /**
     * Returns raw node-scoped diagnostics; absent capability stays empty.
     */
    default Map<String, String> diagnostics() { return Map.of(); }

    /**
     * Stops and joins owned native resources before deleting isolated data.
     */
    @Override
    void close();
}
