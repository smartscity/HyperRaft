package io.hyperraft.integration;

import io.hyperraft.core.identity.NodeId;

import java.net.BindException;
import java.net.DatagramSocket;
import java.net.SocketException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/** Test listener leases, retained until the corresponding Server or simulated Peer binds. */
final class ReservedEndpoints implements AutoCloseable {
    private final Map<NodeId, DatagramSocket> reservations = new HashMap<>();

    int reserve(NodeId id) {
        // Listener ports stay below the ephemeral range used by Aeron publications.
        int first = ThreadLocalRandom.current().nextInt(20_000, 30_000);
        for (int attempt = 0; attempt < 10_000; attempt++) {
            int port = 20_000 + (first - 20_000 + attempt) % 10_000;
            try {
                DatagramSocket socket = new DatagramSocket(port);
                reservations.put(id, socket);
                return port;
            } catch (BindException inUse) {
                // Other test processes or applications already own this listener port.
            } catch (SocketException failure) {
                throw new IllegalStateException(failure);
            }
        }
        throw new IllegalStateException("no integration listener port available");
    }

    void release(NodeId node) {
        DatagramSocket socket = reservations.remove(node);
        if (socket != null) {
            socket.close();
        }
    }

    @Override
    public void close() {
        reservations.values().forEach(DatagramSocket::close);
        reservations.clear();
    }
}
