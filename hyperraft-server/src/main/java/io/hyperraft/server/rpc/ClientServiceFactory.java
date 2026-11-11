package io.hyperraft.server.rpc;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.observability.metric.ClientObservation;
import io.hyperraft.observability.ServerObservability;
import io.hyperraft.observability.ClientRpcObservation;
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
        return create(config, typed, replicas, machines, apply, writes, codec,
                reads, dynamicTyped,
                ClientRpcObservation.disabled(observation, stateQueries));
    }

    /**
     * Assembles the Server RPC service from its observation composition root.
     */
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
            ServerObservability observability) {
        return create(config, typed, replicas, machines, apply, writes, codec,
                reads, dynamicTyped, observability, Math.max(1024, replicas.size()));
    }

    /**
     * Shares the composition root's hosted-Group bound with result scheduling.
     */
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
            ServerObservability observability,
            int maxHostedGroups) {
        return create(config, typed, replicas, machines, apply, writes, codec,
                reads, dynamicTyped, observability.clientRpc(), maxHostedGroups);
    }

    private static ClientService create(
            ServerConfig config,
            Set<GroupId> typed,
            Map<GroupId, ReplicaRuntime> replicas,
            Map<GroupId, StateMachine> machines,
            ApplyCoordinator apply,
            TypedWriteSettings writes,
            QueryCodec codec,
            ReadSettings reads,
            boolean dynamicTyped,
            ClientRpcObservation observation) {
        return create(config, typed, replicas, machines, apply, writes, codec,
                reads, dynamicTyped, observation, Math.max(1024, replicas.size()));
    }

    private static ClientService create(
            ServerConfig config,
            Set<GroupId> typed,
            Map<GroupId, ReplicaRuntime> replicas,
            Map<GroupId, StateMachine> machines,
            ApplyCoordinator apply,
            TypedWriteSettings writes,
            QueryCodec codec,
            ReadSettings reads,
            boolean dynamicTyped,
            ClientRpcObservation observation,
            int maxHostedGroups) {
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
        var transport = new AeronWriteServer(config.node().endpoint(), aeron,
                observation.rpcOutbound(aeron.outboundCapacity()));
        var responses = new ClientResponses(transport);
        var writeTracker =
                new WriteCompletionTracker(
                        replicas,
                        apply,
                        writes.maxPendingWrites(),
                        writes.pendingTimeout(),
                        responses::write,
                        observation.clients(),
                        observation::pendingWrites,
                        writes.stateStripes(), maxHostedGroups);
        var queryTracker =
                new QueryCompletionTracker(
                        replicas, machines, apply, codec, reads, responses::query,
                        observation.clients(), observation.stateQueries(),
                        observation.reads(), observation::pendingQueries);
        var router =
                new ClientRequestRouter(
                        new ClientRequestPolicy(config.clusterId(), replicas.keySet(), typed),
                        writeTracker,
                        queryTracker,
                        responses,
                        observation.clients());
        return new TypedClientService(transport, router, writeTracker, queryTracker,
                new AdminRequestExecution(transport, observation.pendingAdmin(256),
                        observation.transport()));
    }
}
