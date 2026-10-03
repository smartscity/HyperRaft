package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerInbound;
import io.hyperraft.transport.peer.PeerMessage;
import io.hyperraft.transport.peer.PeerTransport;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import org.junit.jupiter.api.Test;

final class FaultNetworkTest {
    private static final NodeId A = new NodeId("a");
    private static final NodeId B = new NodeId("b");
    private static final Endpoint TARGET = new Endpoint("127.0.0.1", 12345);
    private static final GroupId GROUP = new GroupId("fault-unit");

    @Test
    void partitionDropDelayReleaseDuplicateAndResetAreDeterministic() {
        FaultNetwork network = new FaultNetwork();
        CountingTransport delegate = new CountingTransport();
        PeerMessage message = message();
        network.register(B, TARGET);

        network.partition(A, B);
        network.send(delegate, TARGET, message);
        assertEquals(0, delegate.sent);
        network.heal();

        network.drop(envelope -> true);
        network.send(delegate, TARGET, message);
        assertEquals(0, delegate.sent);
        network.clearRules();

        network.delay(envelope -> true);
        network.send(delegate, TARGET, message);
        assertEquals(1, network.delayedCount());
        assertEquals(0, delegate.sent);
        network.clearRules();
        network.releaseDelayed();
        assertEquals(1, delegate.sent);
        assertEquals(0, network.delayedCount());

        network.duplicate(envelope -> true);
        network.send(delegate, TARGET, message).toCompletableFuture().join();
        assertEquals(3, delegate.sent);
        assertEquals(1, network.duplicatedCount());
        network.delay(envelope -> true);
        network.send(delegate, TARGET, message);
        network.reset();
        assertEquals(0, network.delayedCount());
        assertEquals(0, network.duplicatedCount());
        network.send(delegate, TARGET, message);
        assertEquals(4, delegate.sent);
        network.close();
        assertThrows(IllegalStateException.class,
                () -> network.send(delegate, TARGET, message));
    }

    @Test
    void delayedQueueIsBoundedAndClosedWithoutDelivery() {
        FaultNetwork network = new FaultNetwork();
        CountingTransport delegate = new CountingTransport();
        network.register(B, TARGET);
        network.delay(envelope -> true);
        for (int count = 0; count < FaultNetwork.MAX_DELAYED; count++) {
            network.send(delegate, TARGET, message());
        }
        assertEquals(FaultNetwork.MAX_DELAYED, network.delayedCount());
        assertThrows(Exception.class,
                () -> network.send(delegate, TARGET, message())
                        .toCompletableFuture().join());
        network.close();
        assertEquals(0, network.delayedCount());
        assertEquals(0, delegate.sent);
    }

    private static PeerMessage message() {
        return new PeerMessage(MessageType.REPLICATION, 1,
                new ClusterId("cluster"), GROUP, A, new byte[] {1});
    }

    private static final class CountingTransport implements PeerTransport {
        private int sent;

        @Override
        public void start(PeerInbound inbound, Executor executor) {}

        @Override
        public CompletionStage<Void> send(Endpoint target, PeerMessage message) {
            sent++;
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public void close() {}
    }
}
