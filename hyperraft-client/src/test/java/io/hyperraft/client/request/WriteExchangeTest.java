package io.hyperraft.client.request;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.client.WriteFailure;
import io.hyperraft.client.channel.ClientChannel;
import io.hyperraft.client.routing.ClientRouter;
import io.hyperraft.core.cluster.Node;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.discovery.Registry;
import io.hyperraft.transport.rpc.QueryRequest;
import io.hyperraft.transport.rpc.WriteRequest;
import io.hyperraft.transport.rpc.WriteResponse;
import io.hyperraft.transport.rpc.WriteStatus;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicInteger;

final class WriteExchangeTest {
    private static final ClusterId CLUSTER = new ClusterId("cluster");
    private static final GroupId GROUP = new GroupId("group");
    private static final NodeId FIRST = new NodeId("first");
    private static final NodeId SECOND = new NodeId("second");

    @Test
    void shutdownBeforeOfferCompletionCannotClaimTheWriteWasUnsent() {
        CompletableFuture<Void> offered = new CompletableFuture<>();
        FakeChannel channel = new FakeChannel(false, offered);
        AtomicInteger releases = new AtomicInteger();
        var exchange = exchange(channel, releases);
        exchange.start();
        // An offer may have succeeded while its completion is still outside the outbound lock.
        exchange.transportFailed();
        offered.complete(null);
        assertEquals(WriteStatus.UNKNOWN_OUTCOME, assertInstanceOf(WriteFailure.class,
                assertThrows(CompletionException.class, () -> exchange.result().join())
                        .getCause()).status());
        assertEquals(1, channel.sends);
        assertEquals(1, releases.get());
    }

    @Test
    void timeoutBeforeOfferCompletionRemainsUnknownAndDoesNotRetry() {
        CompletableFuture<Void> offered = new CompletableFuture<>();
        FakeChannel channel = new FakeChannel(false, offered);
        AtomicInteger releases = new AtomicInteger();
        var exchange = exchange(channel, releases);
        exchange.start();
        exchange.timedOut();
        offered.completeExceptionally(new IllegalStateException("late no-offer proof"));
        assertEquals(WriteStatus.UNKNOWN_OUTCOME, assertInstanceOf(WriteFailure.class,
                assertThrows(CompletionException.class, () -> exchange.result().join())
                        .getCause()).status());
        assertEquals(1, channel.sends);
        assertEquals(1, releases.get());
    }

    @Test
    void successfulOfferWithLostResponseNeverResendsTheCommand() {
        FakeChannel channel = new FakeChannel(false);
        AtomicInteger releases = new AtomicInteger();
        WriteExchange<Long> exchange = exchange(channel, releases);
        exchange.start();
        exchange.timedOut();
        exchange.transportFailed();
        exchange.response(new WriteResponse(1, WriteStatus.SUCCESS, FIRST, 1, 1, resultBytes(1)));

        assertEquals(1, channel.sends);
        WriteFailure failure =
                assertInstanceOf(
                        WriteFailure.class,
                        assertThrows(CompletionException.class, () -> exchange.result().join())
                                .getCause());
        assertEquals(WriteStatus.UNKNOWN_OUTCOME, failure.status());
        assertEquals(1, releases.get());
    }

    @Test
    void explicitNotLeaderAllowsFiniteProbeAndDuplicateCompletionReleasesOnce() {
        FakeChannel channel = new FakeChannel(false);
        AtomicInteger releases = new AtomicInteger();
        WriteExchange<Long> exchange = exchange(channel, releases);
        exchange.start();
        exchange.response(WriteResponse.failure(1, WriteStatus.NOT_LEADER, SECOND));
        assertEquals(2, channel.sends);
        exchange.response(new WriteResponse(1, WriteStatus.SUCCESS, SECOND, 9, 3, resultBytes(9)));
        exchange.response(new WriteResponse(1, WriteStatus.SUCCESS, SECOND, 9, 3, resultBytes(9)));
        exchange.timedOut();
        assertEquals(9, exchange.result().join());
        assertEquals(1, releases.get());
        assertEquals(2, channel.sends);
    }

    @Test
    void failedOfferCanProbeAnotherNodeBeforeAnySuccessfulOffer() {
        FakeChannel channel = new FakeChannel(true);
        AtomicInteger releases = new AtomicInteger();
        WriteExchange<Long> exchange = exchange(channel, releases);
        exchange.start();
        assertEquals(2, channel.sends);
        exchange.response(new WriteResponse(1, WriteStatus.SUCCESS, SECOND, 2, 1, resultBytes(2)));
        assertEquals(2, exchange.result().join());
        assertEquals(1, releases.get());
    }

    @Test
    void noRetryPolicyStopsAfterFailedOfferAndExplicitRedirect() {
        for (boolean failedOffer : List.of(false, true)) {
            FakeChannel channel = new FakeChannel(failedOffer);
            AtomicInteger releases = new AtomicInteger();
            var exchange = exchange(channel, releases, io.hyperraft.client.WriteRetryPolicy.NONE);
            exchange.start();
            if (!failedOffer) {
                exchange.response(WriteResponse.failure(1, WriteStatus.NOT_LEADER, SECOND));
            }
            assertEquals(1, channel.sends);
            assertEquals(1, releases.get());
            assertTrue(exchange.result().isCompletedExceptionally());
        }
    }

    @Test
    void malformedResultIsTypedFailureAndDoesNotResend() {
        FakeChannel channel = new FakeChannel(false);
        AtomicInteger releases = new AtomicInteger();
        var exchange = exchange(channel, releases);
        exchange.start();
        exchange.response(new WriteResponse(1, WriteStatus.SUCCESS, FIRST, 1, 1, new byte[] {99}));
        WriteFailure failure = assertInstanceOf(WriteFailure.class,
                assertThrows(CompletionException.class, () -> exchange.result().join()).getCause());
        assertEquals(WriteStatus.RESULT_DECODE_FAILED, failure.status());
        assertEquals(1, channel.sends);
        assertEquals(1, releases.get());
    }

    private WriteExchange<Long> exchange(FakeChannel channel, AtomicInteger releases) {
        return exchange(channel, releases, io.hyperraft.client.WriteRetryPolicy.BOOTSTRAP);
    }

    private WriteExchange<Long> exchange(FakeChannel channel, AtomicInteger releases,
            io.hyperraft.client.WriteRetryPolicy policy) {
        Map<NodeId, Node> nodes =
                Map.of(
                        FIRST, new Node(FIRST, new Endpoint("127.0.0.1", 21001)),
                        SECOND, new Node(SECOND, new Endpoint("127.0.0.1", 21002)));
        Registry registry =
                new Registry(
                        Map.of(CLUSTER, nodes.keySet()),
                        nodes,
                        Map.of(FIRST, "aeron", SECOND, "aeron"));
        ClientRouter router =
                new ClientRouter(registry, List.of(FIRST, SECOND), nodes.keySet(), 16);
        WriteRequest request =
                new WriteRequest(1, CLUSTER, GROUP, channel.replyEndpoint(), new byte[0]);
        return new WriteExchange<>(
                request, new TestCommand(), new io.hyperraft.transport.codec.DefaultCommandCodec(),
                policy, Long.MAX_VALUE, router, channel, releases::incrementAndGet);
    }

    private record TestCommand() implements io.hyperraft.core.command.Command<Long> {
    }

    private static byte[] resultBytes(long value) {
        return new io.hyperraft.transport.codec.DefaultCommandCodec().encodeResult(new TestCommand(), value);
    }

    private static final class FakeChannel implements ClientChannel {
        private final boolean failFirst;
        private final CompletionStage<Void> completion;
        private int sends;

        private FakeChannel(boolean failFirst) {
            this(failFirst, CompletableFuture.completedFuture(null));
        }

        private FakeChannel(boolean failFirst, CompletionStage<Void> completion) {
            this.failFirst = failFirst;
            this.completion = completion;
        }

        @Override
        public Endpoint replyEndpoint() {
            return new Endpoint("127.0.0.1", 21003);
        }

        @Override
        public CompletionStage<Void> send(Endpoint endpoint, WriteRequest request, long deadline) {
            sends++;
            return failFirst && sends == 1
                    ? CompletableFuture.failedFuture(new IllegalStateException("no offer"))
                    : completion;
        }

        @Override
        public CompletionStage<Void> send(Endpoint endpoint, QueryRequest request, long deadline) {
            throw new AssertionError("unexpected Query");
        }
    }
}
