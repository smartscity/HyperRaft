package io.hyperraft.benchmark;

import java.io.IOException;
import java.net.ServerSocket;
import java.util.ArrayList;
import java.util.List;

/**
 * Holds bounded TCP endpoint reservations until each native listener starts.
 *
 * <p>The fleet lifecycle thread owns all sockets. Keeping later endpoints bound
 * prevents earlier nodes' outbound connections from claiming those unstarted
 * listener ports. Release immediately before native bind; an external process
 * can still race that final handoff, which must fail the run rather than retry.
 * Closing attempts every remaining reservation, including after partial startup.
 */
final class BenchmarkTcpPorts implements AutoCloseable {
    private final List<ServerSocket> reservations = new ArrayList<>();
    private final List<Integer> ports;

    BenchmarkTcpPorts(int count) throws IOException {
        if (count < 1 || count > 5) {
            throw new IllegalArgumentException("benchmark TCP reservation count");
        }
        try {
            for (int index = 0; index < count; index++) {
                reservations.add(new ServerSocket(0));
            }
            ports = reservations.stream().map(ServerSocket::getLocalPort).toList();
        } catch (IOException | RuntimeException failure) {
            try {
                close();
            } catch (IOException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    /**
     * Returns stable endpoint numbers while reservations remain independently owned.
     */
    List<Integer> ports() {
        return ports;
    }

    /**
     * Releases exactly one endpoint immediately before native listener construction.
     */
    void release(int index) throws IOException {
        ServerSocket socket = reservations.get(index);
        if (socket == null) {
            throw new IllegalStateException("TCP reservation already released");
        }
        socket.close();
        reservations.set(index, null);
    }

    @Override
    public void close() throws IOException {
        IOException failure = null;
        for (int index = 0; index < reservations.size(); index++) {
            if (reservations.get(index) == null) {
                continue;
            }
            try {
                release(index);
            } catch (IOException cleanup) {
                if (failure == null) {
                    failure = cleanup;
                } else {
                    failure.addSuppressed(cleanup);
                }
            }
        }
        if (failure != null) {
            throw failure;
        }
    }
}
