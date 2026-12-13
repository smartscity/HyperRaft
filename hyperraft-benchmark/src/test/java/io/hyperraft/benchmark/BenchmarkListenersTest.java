package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.NodeId;
import java.net.BindException;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.util.LinkedHashMap;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Verifies that each local server keeps its port through construction and failed startup.
 */
class BenchmarkListenersTest {
    @ParameterizedTest
    @ValueSource(ints = {3, 5})
    void handsOffOneListenerAndReleasesTheRestOnFailure(int count) throws SocketException {
        var endpoints = new LinkedHashMap<NodeId, Endpoint>();
        var first = new NodeId("node-1");
        var failure = assertThrows(IllegalArgumentException.class, () -> {
            try (var listeners = new BenchmarkListeners()) {
                for (int i = 1; i <= count; i++) {
                    var id = new NodeId("node-" + i);
                    endpoints.put(id, listeners.reserve(id));
                }
                assertEquals(count, endpoints.values().stream().distinct().count());
                assertThrows(IllegalStateException.class, () -> listeners.reserve(first));
                assertThrows(BindException.class, () -> bindAndClose(endpoints.get(first)));
                listeners.release(first);
                bindAndClose(endpoints.get(first));
                assertThrows(IllegalStateException.class, () -> listeners.release(first));
                assertThrows(BindException.class, () -> bindAndClose(endpoints.get(new NodeId("node-2"))));
                throw new IllegalArgumentException("startup failed");
            }
        });
        assertEquals("startup failed", failure.getMessage());
        for (Endpoint endpoint : endpoints.values()) {
            bindAndClose(endpoint);
        }
    }

    private static void bindAndClose(Endpoint endpoint) throws SocketException {
        try (var socket = new DatagramSocket(new InetSocketAddress(endpoint.host(), endpoint.port()))) {
            assertTrue(socket.isBound());
        }
    }
}
