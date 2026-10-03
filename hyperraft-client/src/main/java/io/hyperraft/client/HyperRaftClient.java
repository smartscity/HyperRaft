package io.hyperraft.client;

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
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletionStage;

/** Application facade over independently bounded write and read exchanges. */
public final class HyperRaftClient implements AutoCloseable {
    private final ClientWrites writes;
    private final ClientQueries queries;
    private final ClientRouter router;
    private final ClientSession session;
    private final Duration defaultTimeout;

    HyperRaftClient(ClientWrites writes, ClientQueries queries, ClientRouter router,
                    ClientSession session, Duration defaultTimeout) {
        this.writes = writes;
        this.queries = queries;
        this.router = router;
        this.session = session;
        this.defaultTimeout = defaultTimeout;
    }

    public static Builder builder() {
        return new Builder();
    }

    public CompletionStage<WriteResult> execute(GroupId groupId, Command command) {
        return execute(groupId, command, defaultTimeout);
    }

    public CompletionStage<WriteResult> execute(GroupId groupId, Command command, Duration timeout) {
        return writes.execute(groupId, command, timeout);
    }

    public <R> CompletionStage<R> query(GroupId groupId, Query<R> query) {
        return query(groupId, query, ReadConsistency.LINEARIZABLE, defaultTimeout);
    }

    public <R> CompletionStage<R> query(GroupId groupId, Query<R> query, ReadConsistency consistency) {
        return query(groupId, query, consistency, defaultTimeout);
    }

    public <R> CompletionStage<R> query(GroupId groupId, Query<R> query,
                                      ReadConsistency consistency, Duration timeout) {
        return queries.query(groupId, query, consistency, timeout);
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

    /** Fault injection for the lost-response integration scenario. */
    public void dropNextResponseForTesting() {
        writes.dropNextResponse();
    }

    /** Fault injection for a lost Query response. */
    public void dropNextQueryResponseForTesting() {
        queries.dropNextResponse();
    }

    @Override
    public void close() {
        session.close();
    }

    public static final class Builder {
        private ClusterId clusterId;
        private HyperRaftDiscovery discovery;
        private AeronTransportConfig transport;
        private CommandCodec codec = new DefaultCommandCodec();
        private QueryCodec queryCodec = new DefaultQueryCodec();
        private Duration timeout = Duration.ofSeconds(5);
        private int maxInflightRequests = 256;
        private int maxPendingReadsPerClient = 256;
        private List<NodeId> bootstrapNodes;
        private Endpoint replyEndpoint;

        private Builder() {
        }

        public Builder clusterId(ClusterId value) {
            clusterId = value;
            return this;
        }

        public Builder discovery(HyperRaftDiscovery value) {
            discovery = value;
            return this;
        }

        public Builder transport(AeronTransportConfig value) {
            transport = value;
            return this;
        }

        public Builder commandCodec(CommandCodec value) {
            codec = value;
            return this;
        }

        public Builder queryCodec(QueryCodec value) {
            queryCodec = value;
            return this;
        }

        public Builder defaultTimeout(Duration value) {
            timeout = value;
            return this;
        }

        public Builder maxInflightRequests(int value) {
            maxInflightRequests = value;
            return this;
        }

        public Builder maxPendingReadsPerClient(int value) {
            maxPendingReadsPerClient = value;
            return this;
        }

        public Builder bootstrapNodes(List<NodeId> value) {
            bootstrapNodes = value == null ? null : new ArrayList<>(value);
            return this;
        }

        public Builder replyEndpoint(Endpoint value) {
            replyEndpoint = value;
            return this;
        }

        public HyperRaftClient build() {
            return ClientAssembler.assemble(new ClientConfiguration(clusterId, discovery,
                    transport, codec, queryCodec, timeout, maxInflightRequests,
                    maxPendingReadsPerClient, bootstrapNodes, replyEndpoint));
        }
    }
}
