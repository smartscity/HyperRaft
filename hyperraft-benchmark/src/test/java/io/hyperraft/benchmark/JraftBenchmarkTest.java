package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Native three-replica RPC acceptance and shutdown, without performance thresholds.
 */
@Timeout(120)
final class JraftBenchmarkTest {
    @Test
    void nativeRpcAppliesBeforeReplyAndAllReplicasAgree(@TempDir Path temporary) throws Exception {
        Path data = temporary.resolve("cluster");
        try (var cluster = new JraftBenchmarkCluster(data, scenario())) {
            cluster.awaitLeaders(Duration.ofSeconds(30));
            try (var client = cluster.writeClient(8)) {
                var command = new CounterCodec().command(32);
                assertEquals(1L, client.execute(JraftBenchmarkCluster.GROUP, command)
                        .toCompletableFuture().get(30, TimeUnit.SECONDS));
                cluster.verify(Map.of(JraftBenchmarkCluster.GROUP, 1L), Duration.ofSeconds(10));
                assertEquals(0, client.inflightCount());
            }
        }
        assertFalse(Files.exists(data), "native storage is removed only after joined shutdown");
    }

    @Test
    void sharedRunnerProducesValidSampleAndPreservesUnknownMetrics(@TempDir Path temporary) {
        try (var cluster = new JraftBenchmarkCluster(temporary.resolve("cluster"), scenario())) {
            var result = new BenchmarkRunner(Duration.ofSeconds(10)).run(cluster, scenario(), 1);
            assertTrue(result.valid(), result.invalidReason());
            assertTrue(result.succeeded() > 0);
            assertEquals(result.submitted(), result.succeeded());
            assertEquals(0, result.failed());
            assertEquals(0, result.backpressured());
            assertEquals(-1, result.elections());
            assertEquals(-1, result.maxPendingWrites());
            assertEquals(-1, result.maxApplyQueueDepth());
        }
    }

    @Test
    void shutdownCompletesAcceptedWritesAndRejectsNewAdmission(@TempDir Path temporary) {
        try (var cluster = new JraftBenchmarkCluster(temporary.resolve("cluster"), scenario())) {
            cluster.awaitLeaders(Duration.ofSeconds(30));
            var client = cluster.writeClient(8);
            var accepted = new ArrayList<CompletableFuture<Long>>();
            var command = new CounterCodec().command(32);
            for (int i = 0; i < 8; i++) {
                accepted.add(client.execute(JraftBenchmarkCluster.GROUP, command).toCompletableFuture());
            }
            client.close();
            assertTrue(accepted.stream().allMatch(CompletableFuture::isDone));
            assertEquals(0, client.inflightCount());
            assertTrue(client.execute(JraftBenchmarkCluster.GROUP, command)
                    .toCompletableFuture().isCompletedExceptionally());
            client.close();
        }
    }

    @Test
    void nativeCompletionCannotInventSuccessfulApply() {
        var completion = new JraftCounterStateMachine.Completion();
        completion.run(com.alipay.sofa.jraft.Status.OK());
        assertTrue(completion.result().isCompletedExceptionally());
    }

    @Test
    void nativeTransportFailureRemainsUnknownAndReleasesAdmission() throws Exception {
        int port;
        try (var socket = new java.net.ServerSocket(0)) {
            port = socket.getLocalPort();
        }
        try (var client = new JraftBenchmarkClient(
                new com.alipay.sofa.jraft.util.Endpoint("127.0.0.1", port), 1)) {
            var result = client.execute(JraftBenchmarkCluster.GROUP,
                    new CounterCodec().command(32)).toCompletableFuture();
            var failure = assertThrows(java.util.concurrent.ExecutionException.class,
                    () -> result.get(40, TimeUnit.SECONDS));
            assertInstanceOf(io.hyperraft.client.WriteFailure.class, failure.getCause());
            assertEquals(io.hyperraft.transport.rpc.WriteStatus.UNKNOWN_OUTCOME,
                    ((io.hyperraft.client.WriteFailure) failure.getCause()).status());
            assertEquals(0, client.inflightCount());
        }
    }

    private static BenchmarkScenario scenario() {
        return new BenchmarkScenario("quick", 3, 1, 32, 4, 8,
                BenchmarkScenario.Mode.CLOSED, 0, 0, 2,
                Duration.ZERO, Duration.ofSeconds(1), 1);
    }
}
