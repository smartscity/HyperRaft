package io.hyperraft.server.rpc;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.observability.metric.ClientObservation;
import io.hyperraft.observability.metric.StateQueryObservation;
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
import io.hyperraft.transport.peer.TransportConfig;
import io.hyperraft.transport.peer.TransportConfigDecorator;

import java.util.Map;
import java.util.Set;

/**
 * Assembles the optional client RPC subsystem without exposing routing and
 * response internals.
 */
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
            ReadSettings reads,
            boolean dynamicTyped) {
        return create(config, typed, replicas, machines, apply, writes, codec,
                reads, dynamicTyped, ClientObservation.disabled(),
                StateQueryObservation.disabled());
    }

    public static ClientService create(
            ServerConfig config,
            Set<GroupId> typed,
            Map<GroupId, ReplicaRuntime> replicas,
            Map<GroupId, StateMachine> machines,
            ApplyCoordinator apply,
            TypedWriteSettings writes,
            QueryCodec codec,
            ReadSettings reads,
            boolean dynamicTyped,
            ClientObservation observation,
            StateQueryObservation stateQueries) {
        TransportConfig clientTransport = config.transport();
        while (clientTransport instanceof TransportConfigDecorator decorated) {
            clientTransport = decorated.delegate();
        }
        if (!(clientTransport instanceof AeronTransportConfig aeron)) {
            if (typed.isEmpty() && !dynamicTyped) {
                return ClientService.NONE;
            }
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
                        responses::write,
                        observation);
        var queryTracker =
                new QueryCompletionTracker(
                        replicas, machines, apply, codec, reads, responses::query,
                        observation, stateQueries);
        var router =
                new ClientRequestRouter(
                        new ClientRequestPolicy(config.clusterId(), replicas.keySet(), typed),
                        writeTracker,
                        queryTracker,
                        responses,
                        observation);
        return new TypedClientService(transport, router, writeTracker, queryTracker,
                new AdminRequestExecution(transport));
    }
}
