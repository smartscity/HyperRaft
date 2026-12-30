package io.hyperraft.transport.aeron.peer;

import static org.junit.jupiter.api.Assertions.*;

import io.aeron.driver.Configuration;
import io.aeron.driver.MediaDriver;
import io.aeron.driver.ThreadingMode;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerAdmission;
import io.hyperraft.transport.peer.PeerMessage;
import java.net.DatagramSocket;
import java.net.InetAddress;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.agrona.concurrent.NoOpIdleStrategy;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.api.parallel.Isolated;

/**
 * Exercises CW36 with a real embedded driver, a fragmented local message
 * and an admission retry. No native handles escape the adapter.
 */
@Isolated
@Timeout(20)
final class PeerMediaPumpTest {
    @Test
    void explicitIdleConfigurationAndOrdinaryModeRetainSharedDriver() {
        var custom = new MediaDriver.Context().threadingMode(ThreadingMode.SHARED)
                .sharedIdleStrategy(NoOpIdleStrategy.INSTANCE);
        assertFalse(new PeerMediaPump(true).select(custom));
        assertEquals(ThreadingMode.SHARED, custom.threadingMode());
        assertSame(NoOpIdleStrategy.INSTANCE, custom.sharedIdleStrategy());
        var plain = new MediaDriver.Context().threadingMode(ThreadingMode.SHARED);
        assertFalse(new PeerMediaPump(false).select(plain));
        var explicit = Configuration.SHARED_IDLE_STRATEGY_PROP_NAME;
        String saved = System.setProperty(explicit, "noop");
        try {
            assertFalse(new PeerMediaPump(true).select(plain));
            assertEquals(ThreadingMode.SHARED, plain.threadingMode());
        } finally {
            restore(explicit, saved);
        }
    }

    @Test
    void invokedDriverRegistersDeliversAfterAbortAndCloses(@TempDir Path directory) throws Exception {
        String efficient = "hyperraft.experimental.efficientDispatch";
        String coordinated = "hyperraft.experimental.coordinatedWrites";
        String priorEfficient = System.setProperty(efficient, "true");
        String priorCoordinated = System.setProperty(coordinated, "true");
        String priorIdle = System.clearProperty(Configuration.SHARED_IDLE_STRATEGY_PROP_NAME);
        try {
            var context = new MediaDriver.Context().threadingMode(ThreadingMode.SHARED);
            assertTrue(new PeerMediaPump(true).select(context));
            assertEquals(ThreadingMode.INVOKER, context.threadingMode());
            verifyLoopback(directory);
        } finally {
            restore(efficient, priorEfficient);
            restore(coordinated, priorCoordinated);
            restore(Configuration.SHARED_IDLE_STRATEGY_PROP_NAME, priorIdle);
        }
    }

    private static void verifyLoopback(Path directory) throws Exception {
        Endpoint endpoint;
        try (var socket = new DatagramSocket(0, InetAddress.getByName("127.0.0.1"))) {
            endpoint = new Endpoint("127.0.0.1", socket.getLocalPort());
        }
        var config = new AeronTransportConfig(directory.resolve("media").toString(), 2001, 2, 5000, true);
        var attempts = new AtomicInteger();
        var received = new CompletableFuture<PeerMessage>();
        byte[] payload = new byte[8192];
        Arrays.fill(payload, (byte) 7);
        var request = new PeerMessage(MessageType.REPLICATION, 73, new ClusterId("cluster"),
                new GroupId("group"), new NodeId("a"), payload);
        var peer = new AeronPeerTransport(endpoint, config);
        try (var workers = Executors.newSingleThreadExecutor(); peer) {
            peer.start(message -> {
                if (attempts.incrementAndGet() == 1) {
                    return PeerAdmission.BACKPRESSURED;
                }
                received.complete(message);
                return PeerAdmission.ACCEPTED;
            }, workers);
            peer.send(endpoint, request).toCompletableFuture().get(7, TimeUnit.SECONDS);
            var delivered = received.get(7, TimeUnit.SECONDS);
            assertEquals(73, delivered.requestId());
            assertArrayEquals(payload, delivered.payload());
        }
        assertEquals(2, attempts.get());
        assertTrue(peer.send(endpoint, request).toCompletableFuture().isCompletedExceptionally());
    }

    private static void restore(String key, String previous) {
        if (previous == null) {
            System.clearProperty(key);
        } else {
            System.setProperty(key, previous);
        }
    }
}
