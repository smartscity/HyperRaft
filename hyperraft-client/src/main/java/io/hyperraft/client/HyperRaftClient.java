package io.hyperraft.client;

import io.hyperraft.client.request.ClientOperations;
import io.hyperraft.client.routing.ClientRouter;
import io.hyperraft.core.command.Command;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.query.Query;
import io.hyperraft.core.query.ReadConsistency;
import io.hyperraft.discovery.HyperRaftDiscovery;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.codec.ApplicationCodecs;
import io.hyperraft.transport.codec.CodecFormat;
import io.hyperraft.transport.codec.QueryCodec;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionStage;

/**
 * Application facade over independently bounded write and read exchanges.
 *
 * <p>Asynchronous results use bounded delivery workers shared by all Groups.
 * Use an application executor for blocking continuations. Exhausting delivery
 * capacity rejects new operations with BACKPRESSURE before submission.
 * A call from a result worker while both workers are in callbacks also
 * receives BACKPRESSURE. Never synchronously wait for other client results
 * on these workers.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
public final class HyperRaftClient implements AutoCloseable {
    private final ClientOperations operations;
    private final ClientRouter router;
    private final ClientSession session;
    private final Duration defaultTimeout;

    public static Builder builder() {
        return new Builder()
                .codec(CodecFormat.RECORD)
                .defaultTimeout(Duration.ofSeconds(5))
                .writeRetryPolicy(WriteRetryPolicy.BOOTSTRAP)
                .maxInflightRequests(256)
                .maxPendingReadsPerClient(256);
    }

    @lombok.Builder(builderClassName = "Builder", builderMethodName = "")
    private static HyperRaftClient assemble(
            ClusterId clusterId,
            HyperRaftDiscovery discovery,
            AeronTransportConfig transport,
            CodecFormat codec,
            CommandCodec commandCodec,
            QueryCodec queryCodec,
            Duration defaultTimeout,
            int maxInflightRequests,
            int maxPendingReadsPerClient,
            List<NodeId> bootstrapNodes,
            Endpoint replyEndpoint,
            WriteRetryPolicy writeRetryPolicy) {
        var codecs = ApplicationCodecs.resolve(codec, commandCodec, queryCodec);
        return ClientAssembler.assemble(
                new ClientConfiguration(
                        clusterId,
                        discovery,
                        transport,
                        codecs.commands(),
                        codecs.queries(),
                        defaultTimeout,
                        maxInflightRequests,
                        maxPendingReadsPerClient,
                        bootstrapNodes,
                        replyEndpoint, writeRetryPolicy));
    }

    public <R> CompletionStage<R> execute(GroupId groupId, Command<R> command) {
        return execute(groupId, command, defaultTimeout);
    }

    public <R> CompletionStage<R> execute(
            GroupId groupId, Command<R> command, Duration timeout) {
        return session.results().write(() -> operations.execute(groupId, command, timeout));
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
        return session.results().query(() -> operations.query(groupId, query, consistency, timeout));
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
