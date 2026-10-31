package io.hyperraft.benchmark;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Checks reservation isolation and scope cleanup using actual TCP binds.
 */
class BenchmarkTcpPortsTest {
    @Test
    void endpointsStayReservedUntilIndividualHandoffOrScopeClose() throws IOException {
        List<Integer> endpoints;
        try (var reservations = new BenchmarkTcpPorts(3)) {
            endpoints = reservations.ports();
            assertEquals(3, endpoints.stream().distinct().count());
            for (int port : endpoints) {
                assertUnavailable(port);
            }
            reservations.release(0);
            try (var listener = new ServerSocket(endpoints.getFirst())) {
                assertEquals(endpoints.getFirst(), listener.getLocalPort());
                assertUnavailable(endpoints.get(1));
                assertUnavailable(endpoints.get(2));
            }
            assertThrows(IllegalStateException.class, () -> reservations.release(0));
        }
        for (int port : endpoints) {
            try (var listener = new ServerSocket(port)) {
                assertEquals(port, listener.getLocalPort());
            }
        }
    }

    private static void assertUnavailable(int port) throws IOException {
        try (var socket = new ServerSocket()) {
            assertThrows(IOException.class, () -> socket.bind(new InetSocketAddress(port)));
        }
    }
}
