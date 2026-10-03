package io.hyperraft.server.rpc;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.server.config.TypedWriteSettings;
import io.hyperraft.server.query.QueryCompletionTracker;
import io.hyperraft.server.write.WriteCompletionTracker;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.aeron.rpc.AeronWriteServer;
import io.hyperraft.transport.codec.QueryCodec;

import java.util.Map;
import java.util.Set;

/** Assembles the optional client RPC subsystem without exposing routing and response internals. */
public final class ClientServiceFactory {
    private ClientServiceFactory() {}

    public static ClientService create(
            ServerConfig config,
            Set<GroupId> typed,
            Map<GroupId, ReplicaRuntime> replicas,
            Map<GroupId, StateMachine> machines,
            ApplyCoordinator apply,
            TypedWriteSettings writes,
            QueryCodec codec,
            ReadSettings reads) {
        if (typed.isEmpty()) {
            return ClientService.NONE;
        }
        if (!(config.transport() instanceof AeronTransportConfig aeron)) {
            throw new IllegalArgumentException("Typed Write MVP requires Aeron transport");
        }
        var transport = new AeronWriteServer(config.node().endpoint(), aeron);
        var responses = new ClientResponses(transport);
        var writeTracker =
                new WriteCompletionTracker(
                        replicas,
                        apply,
                        writes.maxPendingWrites(),
                        writes.pendingTimeout(),
                        responses::write);
        var queryTracker =
                new QueryCompletionTracker(
                        replicas, machines, apply, codec, reads, responses::query);
        var router =
                new ClientRequestRouter(
                        config.clusterId(),
                        replicas.keySet(),
                        typed,
                        writeTracker,
                        queryTracker,
                        responses);
        return new TypedClientService(transport, router, writeTracker, queryTracker);
    }
}
