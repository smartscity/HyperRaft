package io.hyperraft.transport.aeron.rpc;

import static org.junit.jupiter.api.Assertions.*;

import io.aeron.Publication;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.observability.metric.NodeQueueObservation;
import io.hyperraft.observability.metric.PrometheusObservationRegistry;

import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletionException;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

class RpcOutboundTest {
    private final Endpoint target = new Endpoint("127.0.0.1", 20001);

    @Test
    void responseAndCloseWakeTheDisconnectedPollerWithoutCompletingAnOffer() throws Exception {
        try (var queue = new RpcOutbound(1); var worker = Executors.newSingleThreadExecutor()) {
            assertFalse(queue.armIfIdle());
            queue.start();
            for (boolean closing : new boolean[] {false, true}) {
                var armed = new CountDownLatch(1);
                var wake = worker.submit(() -> {
                    assertTrue(queue.armIfIdle());
                    armed.countDown();
                    LockSupport.park(queue);
                    return !Thread.currentThread().isInterrupted();
                });
                try {
                    assertTrue(armed.await(3, TimeUnit.SECONDS));
                    if (closing) {
                        queue.close();
                        assertFalse(queue.armIfIdle());
                    } else {
                        var response = queue.submit(target, new byte[] {1}, Long.MAX_VALUE).toCompletableFuture();
                        assertFalse(queue.armIfIdle());
                        assertFalse(response.isDone());
                        assertEquals(1, queue.drain(item -> 1));
                        response.join();
                    }
                    assertTrue(wake.get(3, TimeUnit.SECONDS));
                } finally {
                    wake.cancel(true);
                }
            }
        }
    }

    @Test
    void backpressuredPassDoesNotReportProgressAndYieldsAfterBoundedOffers() {
        try (RpcOutbound queue = new RpcOutbound(256)) {
            queue.start();
            java.util.List<Integer> attempted = new java.util.ArrayList<>();
            for (int i = 0; i < 129; i++) {
                queue.submit(target, new byte[] {(byte) i}, Long.MAX_VALUE);
            }
            assertEquals(0, queue.drain(item -> {
                attempted.add(Byte.toUnsignedInt(item.bytes().getByte(0)));
                return Publication.BACK_PRESSURED;
            }));
            assertEquals(64, attempted.size());
            assertEquals(129, queue.size());
            assertEquals(64, queue.drain(item -> {
                attempted.add(Byte.toUnsignedInt(item.bytes().getByte(0)));
                return 100;
            }));
            assertEquals(java.util.stream.IntStream.range(0, 128).boxed().toList(), attempted);
            assertEquals(65, queue.size());
        }
    }

    @Test
    void failedOfferRetainsCapacityAndShutdownCompletesAllAcceptedSends() {
        RpcOutbound queue = new RpcOutbound(1);
        queue.start();
        var accepted = queue.submit(target, new byte[] {1}, Long.MAX_VALUE).toCompletableFuture();
        assertThrows(
                CompletionException.class,
                () ->
                        queue.submit(target, new byte[0], Long.MAX_VALUE)
                                .toCompletableFuture()
                                .join());
        queue.drain(item -> Publication.BACK_PRESSURED);
        assertFalse(accepted.isDone());
        assertEquals(1, queue.size());
        queue.close();
        assertThrows(CompletionException.class, accepted::join);
        assertThrows(
                CompletionException.class,
                () ->
                        queue.submit(target, new byte[0], Long.MAX_VALUE)
                                .toCompletableFuture()
                                .join());
        assertEquals(0, queue.size());
    }

    @Test
    void concurrentCloseCannotReportFailureAfterAnOfferSucceeded() throws Exception {
        RpcOutbound queue = new RpcOutbound(1);
        queue.start();
        var accepted = queue.submit(target, new byte[] {1}, Long.MAX_VALUE).toCompletableFuture();
        CountDownLatch offering = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var sender =
                    workers.submit(
                            () ->
                                    queue.drain(
                                            item -> {
                                                offering.countDown();
                                                try {
                                                    assertTrue(release.await(2, TimeUnit.SECONDS));
                                                } catch (InterruptedException failure) {
                                                    throw new AssertionError(failure);
                                                }
                                                return 100;
                                            }));
            assertTrue(offering.await(2, TimeUnit.SECONDS));
            var close = workers.submit(queue::close);
            release.countDown();
            sender.get(2, TimeUnit.SECONDS);
            close.get(2, TimeUnit.SECONDS);
            accepted.get(2, TimeUnit.SECONDS);
        } finally {
            release.countDown();
            queue.close();
        }
    }

    @Test
    void expiryNeverInvokesThePublication() {
        RpcOutbound queue = new RpcOutbound(1);
        queue.start();
        var expired =
                queue.submit(target, new byte[0], System.nanoTime() - 1).toCompletableFuture();
        queue.drain(
                item -> {
                    throw new AssertionError("expired offer was attempted");
                });
        assertThrows(CompletionException.class, expired::join);
        assertEquals(0, queue.size());
        queue.close();
    }

    @Test
    void queueMetricsPreserveBackpressureAndShutdownTruth() {
        try (PrometheusObservationRegistry registry =
                     new PrometheusObservationRegistry("c", "n", false)) {
            RpcOutbound queue = new RpcOutbound(1,
                    NodeQueueObservation.bind(registry).rpcOutbound(1));
            queue.start();
            var accepted = queue.submit(target, new byte[] {1}, Long.MAX_VALUE);
            queue.submit(target, new byte[] {2}, Long.MAX_VALUE);
            queue.drain(item -> Publication.BACK_PRESSURED);
            assertFalse(accepted.toCompletableFuture().isDone());
            String active = registry.scrape();
            assertTrue(active.contains("hyperraft_runtime_queue_depth{cluster_id=\"c\",node_id=\"n\",queue=\"rpc_outbound\"} 1.0"));
            assertTrue(active.contains("hyperraft_runtime_queue_rejections_total{cluster_id=\"c\",node_id=\"n\",queue=\"rpc_outbound\"} 1.0"));
            queue.close();
            assertTrue(registry.scrape().contains("hyperraft_runtime_queue_capacity{cluster_id=\"c\",node_id=\"n\",queue=\"rpc_outbound\"} 0.0"));
        }
    }
}
