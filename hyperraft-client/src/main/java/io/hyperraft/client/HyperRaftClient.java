package io.hyperraft.client;

import io.hyperraft.client.request.ClientOperations;
import io.hyperraft.client.routing.ClientRouter;
import io.hyperraft.core.command.Command;
import io.hyperraft.core.command.WriteResult;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.query.Query;
import io.hyperraft.core.query.ReadConsistency;
import io.hyperraft.discovery.HyperRaftDiscovery;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import io.hyperraft.transport.codec.DefaultQueryCodec;
import io.hyperraft.transport.codec.QueryCodec;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionStage;

/**
 * Application facade over independently bounded write and read exchanges.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class HyperRaftClient implements AutoCloseable {
    private final ClientOperations operations;
    private final ClientRouter router;
    private final ClientSession session;
    private final Duration defaultTimeout;

    public static Builder builder() {
        return new Builder()
                .commandCodec(new DefaultCommandCodec())
                .queryCodec(new DefaultQueryCodec())
                .defaultTimeout(Duration.ofSeconds(5))
                .maxInflightRequests(256)
                .maxPendingReadsPerClient(256);
    }

    @lombok.Builder(builderClassName = "Builder", builderMethodName = "")
    private static HyperRaftClient assemble(
            ClusterId clusterId,
            HyperRaftDiscovery discovery,
            AeronTransportConfig transport,
            CommandCodec commandCodec,
            QueryCodec queryCodec,
            Duration defaultTimeout,
            int maxInflightRequests,
            int maxPendingReadsPerClient,
            List<NodeId> bootstrapNodes,
            Endpoint replyEndpoint) {
        return ClientAssembler.assemble(
                new ClientConfiguration(
                        clusterId,
                        discovery,
                        transport,
                        commandCodec,
                        queryCodec,
                        defaultTimeout,
                        maxInflightRequests,
                        maxPendingReadsPerClient,
                        bootstrapNodes,
                        replyEndpoint));
    }

    public CompletionStage<WriteResult> execute(GroupId groupId, Command command) {
        return execute(groupId, command, defaultTimeout);
    }

    public CompletionStage<WriteResult> execute(
            GroupId groupId, Command command, Duration timeout) {
        return operations.execute(groupId, command, timeout);
    }

    public <R> CompletionStage<R> query(GroupId groupId, Query<R> query) {
        return query(groupId, query, ReadConsistency.LINEARIZABLE, defaultTimeout);
    }

    public <R> CompletionStage<R> query(
            GroupId groupId, Query<R> query, ReadConsistency consistency) {
        return query(groupId, query, consistency, defaultTimeout);
    }

    public <R> CompletionStage<R> query(
            GroupId groupId, Query<R> query, ReadConsistency consistency, Duration timeout) {
        return operations.query(groupId, query, consistency, timeout);
    }

    public NodeId cachedLeader(GroupId groupId) {
        return router.leader(groupId);
    }

    public int inflightCount() {
        return session.inflight();
    }

    public Endpoint replyEndpoint() {
        return session.replyEndpoint();
    }

    /**
     * Fault injection for the lost-response integration scenario.
     */
    public void dropNextResponseForTesting() {
        operations.dropNextWriteResponse();
    }

    /**
     * Fault injection for a lost Query response.
     */
    public void dropNextQueryResponseForTesting() {
        operations.dropNextQueryResponse();
    }

    @Override
    public void close() {
        session.close();
    }

    /**
     * Lombok generates the builder; this hook preserves copy-on-assignment
     * semantics.
     */
    public static final class Builder {
        public Builder bootstrapNodes(List<NodeId> value) {
            bootstrapNodes = value == null ? null : new ArrayList<>(value);
            return this;
        }
    }
}
