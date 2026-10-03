package io.hyperraft.client;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.discovery.Registry;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.aeron.rpc.AeronWriteClient;
import io.hyperraft.transport.rpc.QueryStatus;
import io.hyperraft.transport.rpc.WriteStatus;
import java.net.DatagramSocket;
import java.net.SocketException;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

/** Builds the MVP Client object graph; does not own live routing or request state. */
final class ClientAssembler {
    private ClientAssembler() {
    }

    static HyperRaftClient assemble(ClientConfiguration settings) {
        var clusterId = Objects.requireNonNull(settings.clusterId(), "clusterId");
        var codec = Objects.requireNonNull(settings.codec(), "commandCodec");
        var queryCodec = Objects.requireNonNull(settings.queryCodec(), "queryCodec");
        var defaultTimeout = Objects.requireNonNull(settings.timeout(), "timeout");
        if (defaultTimeout.isZero() || defaultTimeout.isNegative()
                || settings.maxWrites() < 1 || settings.maxReads() < 1) {
            throw new IllegalArgumentException("invalid Client limits");
        }
        AeronTransportConfig config = Objects.requireNonNull(settings.transport(), "transport");
        Registry registry = Objects.requireNonNull(settings.discovery(), "discovery").registry();
        Set<NodeId> members = registry.clusterNodes().get(clusterId);
        if (members == null || members.isEmpty()) {
            throw new IllegalArgumentException("Cluster has no bootstrap Nodes");
        }
        List<NodeId> bootstrap = settings.bootstrapNodes() == null
                ? members.stream().sorted((a, b) -> a.value().compareTo(b.value())).toList()
                : List.copyOf(settings.bootstrapNodes());
        if (bootstrap.isEmpty() || !members.containsAll(bootstrap)) {
            throw new IllegalArgumentException("bootstrap Nodes must belong to Cluster");
        }
        for (NodeId nodeId : bootstrap) {
            if (!config.provider().equals(registry.transportProviders().get(nodeId))) {
                throw new IllegalArgumentException("bootstrap transport provider mismatch");
            }
        }
        var router = new ClientRouter(registry, bootstrap, members,
                Math.max(16, settings.maxWrites()));
        Endpoint reply = settings.replyEndpoint() == null
                ? new Endpoint("127.0.0.1", freeUdpPort()) : settings.replyEndpoint();
        var channel = new AeronClientChannel(new AeronWriteClient(reply, config));
        var ids = new AtomicLong();
        var pendingWrites = new ClientRequests<WriteExchange>(settings.maxWrites(), ids::incrementAndGet,
                () -> new WriteFailure(WriteStatus.SERVER_STOPPED),
                () -> new WriteFailure(WriteStatus.BACKPRESSURE));
        var pendingReads = new ClientRequests<QueryExchange<?>>(settings.maxReads(), ids::incrementAndGet,
                () -> new QueryFailure(QueryStatus.SERVER_STOPPED),
                () -> new QueryFailure(QueryStatus.BACKPRESSURE));
        var writes = new ClientWrites(clusterId, codec, router, channel, pendingWrites);
        var queries = new ClientQueries(clusterId, queryCodec, router, channel, pendingReads);
        var session = new ClientSession(channel, new ClientResources(), pendingWrites, pendingReads);
        session.start(writes, queries);
        return new HyperRaftClient(writes, queries, router, session, defaultTimeout);
    }

    private static int freeUdpPort() {
        try (DatagramSocket socket = new DatagramSocket(0)) {
            return socket.getLocalPort();
        } catch (SocketException failure) {
            throw new IllegalStateException("cannot allocate Client reply port", failure);
        }
    }
}
