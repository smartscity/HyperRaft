package io.hyperraft.client;

import io.hyperraft.client.channel.AeronClientChannel;
import io.hyperraft.client.request.ClientOperations;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.transport.aeron.rpc.AeronWriteClient;

import java.net.DatagramSocket;
import java.net.SocketException;

/**
 * Builds the MVP Client object graph; does not own live routing or request
 * state.
 */
final class ClientAssembler {
    private ClientAssembler() {}

    static HyperRaftClient assemble(ClientConfiguration settings) {
        var router = BootstrapTopology.from(settings).router(Math.max(16, settings.maxWrites()));
        Endpoint reply =
                settings.replyEndpoint() == null
                        ? new Endpoint("127.0.0.1", freeUdpPort())
                        : settings.replyEndpoint();
        var channel = new AeronClientChannel(new AeronWriteClient(reply, settings.transport()));
        var operations =
                ClientOperations.create(
                        settings.clusterId(),
                        settings.codec(),
                        settings.queryCodec(),
                        router,
                        channel,
                        settings.maxWrites(),
                        settings.maxReads(), settings.writeRetryPolicy());
        var resources = new ClientResources(settings.maxWrites(), settings.maxReads());
        var session = new ClientSession(channel, resources, operations);
        session.start();
        return new HyperRaftClient(operations, router, session, settings.timeout());
    }

    private static int freeUdpPort() {
        try (DatagramSocket socket = new DatagramSocket(0)) {
            return socket.getLocalPort();
        } catch (SocketException failure) {
            throw new IllegalStateException("cannot allocate Client reply port", failure);
        }
    }
}
