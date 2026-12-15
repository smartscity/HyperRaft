package io.hyperraft.benchmark;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.NodeId;
import java.net.BindException;
import java.net.DatagramSocket;
import java.net.InetSocketAddress;
import java.net.SocketException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Retains the three or five loopback listeners while a local fleet starts.
 *
 * <p>The startup thread owns the sockets until handoff to Aeron or failed startup.
 * Keeping listeners below the usual ephemeral range limits contention with publications.
 */
final class BenchmarkListeners implements AutoCloseable {
    private static final String HOST = "127.0.0.1";
    private static final int FIRST = 20_000;
    private static final int RANGE = 10_000;
    private final Map<NodeId, DatagramSocket> leases = new HashMap<>();

    /**
     * Acquires a distinct listener or fails fleet setup before any workload starts.
     */
    Endpoint reserve(NodeId id) {
        if (leases.containsKey(id)) {
            throw new IllegalStateException("listener already reserved for " + id);
        }
        int offset = ThreadLocalRandom.current().nextInt(RANGE);
        for (int attempt = 0; attempt < 256; attempt++) {
            int port = FIRST + (offset + attempt) % RANGE;
            try {
                var socket = new DatagramSocket(new InetSocketAddress(HOST, port));
                leases.put(id, socket);
                return new Endpoint(HOST, port);
            } catch (BindException inUse) {
                // An existing listener owns this port.
            } catch (SocketException failure) {
                throw new IllegalStateException("cannot reserve loopback listener", failure);
            }
        }
        throw new IllegalStateException("no available benchmark listener for " + id);
    }

    /**
     * Closes exactly one lease so the server can bind its own socket.
     */
    void release(NodeId id) {
        DatagramSocket socket = leases.remove(id);
        if (socket == null) {
            throw new IllegalStateException("no listener reserved for " + id);
        }
        socket.close();
    }

    @Override
    public void close() {
        leases.values().forEach(DatagramSocket::close);
        leases.clear();
    }
}
