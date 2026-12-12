package io.hyperraft.client.request;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.client.channel.ClientChannel;
import io.hyperraft.client.routing.ClientRouter;
import io.hyperraft.core.cluster.Node;
import io.hyperraft.core.command.Command;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.query.Query;
import io.hyperraft.core.query.ReadConsistency;
import io.hyperraft.discovery.Registry;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import io.hyperraft.transport.codec.DefaultQueryCodec;
import io.hyperraft.transport.rpc.QueryRequest;
import io.hyperraft.transport.rpc.QueryResponse;
import io.hyperraft.transport.rpc.QueryStatus;
import io.hyperraft.transport.rpc.WriteRequest;
import io.hyperraft.transport.rpc.WriteResponse;
import io.hyperraft.transport.rpc.WriteStatus;

import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;

final class ClientRequestIdsTest {
    private static final ClusterId CLUSTER = new ClusterId("cluster");
    private static final NodeId NODE = new NodeId("server");
    private static final Duration WAIT = Duration.ofSeconds(10);
    private final DefaultCommandCodec commands = new DefaultCommandCodec();
    private final DefaultQueryCodec queries = new DefaultQueryCodec();
    private final Channel channel = new Channel();

    @Test
    void sequenceStaysPositiveAtSignedBoundary() {
        var ids = new ClientRequestIds(Long.MAX_VALUE);
        assertEquals(Long.MAX_VALUE, ids.getAsLong());
        assertEquals(1, ids.getAsLong());
        assertEquals(2, ids.getAsLong());
    }

    @Test
    void lateResponsesCannotResolveAnotherSessionsWritesOrQueriesAcrossGroups() {
        var original = operations();
        var previous = new GroupId("previous");
        original.execute(previous, new Put(), WAIT);
        original.query(previous, new Get(), ReadConsistency.LINEARIZABLE, WAIT);
        long oldWrite = channel.writeId;
        long oldRead = channel.readId;
        original.quiesce();
        original.failAll();

        var current = operations();
        var group = new GroupId("current");
        var write = current.execute(group, new Put(), WAIT).toCompletableFuture();
        var read = current.query(group, new Get(), ReadConsistency.LOCAL, WAIT).toCompletableFuture();
        assertNotEquals(oldWrite, channel.writeId);
        assertNotEquals(oldRead, channel.readId);
        current.response(WriteResponse.failure(oldWrite, WriteStatus.APPLY_FAILED, null));
        current.response(QueryResponse.failure(oldRead, QueryStatus.TIMEOUT, null));
        current.response(successfulWrite(oldWrite, 17));
        current.response(successfulQuery(oldRead, 19));
        assertFalse(write.isDone());
        assertFalse(read.isDone());
        assertEquals(2, current.inflight());
        current.response(successfulQuery(channel.readId, 93));
        current.response(successfulWrite(channel.writeId, 91));
        assertEquals(91, write.join());
        assertEquals(93, read.join());
        assertEquals(0, current.inflight());
        var cancelled = current.query(group, new Get(), ReadConsistency.LOCAL, WAIT);
        assertTrue(cancelled.toCompletableFuture().cancel(false));
        assertEquals(0, current.inflight());
    }

    private ClientOperations operations() {
        var nodes = Map.of(NODE, new Node(NODE, new Endpoint("127.0.0.1", 21001)));
        var registry = new Registry(Map.of(CLUSTER, nodes.keySet()), nodes, Map.of(NODE, "aeron"));
        var router = new ClientRouter(registry, List.of(NODE), nodes.keySet(), 16);
        return ClientOperations.create(CLUSTER, commands, queries, router, channel, 1, 1);
    }

    private WriteResponse successfulWrite(long id, int value) {
        return new WriteResponse(id, WriteStatus.SUCCESS, NODE, 1, 1,
                commands.encodeResult(new Put(), value));
    }

    private QueryResponse successfulQuery(long id, int value) {
        return new QueryResponse(id, QueryStatus.SUCCESS, NODE, queries.encodeResult(new Get(), value));
    }

    public record Put() implements Command<Integer> {
    }

    public record Get() implements Query<Integer> {
    }

    private static final class Channel implements ClientChannel {
        private long writeId;
        private long readId;

        @Override
        public Endpoint replyEndpoint() {
            return new Endpoint("127.0.0.1", 21002);
        }

        @Override
        public CompletionStage<Void> send(Endpoint endpoint, WriteRequest request, long deadline) {
            writeId = request.requestId();
            return CompletableFuture.completedFuture(null);
        }

        @Override
        public CompletionStage<Void> send(Endpoint endpoint, QueryRequest request, long deadline) {
            readId = request.requestId();
            return CompletableFuture.completedFuture(null);
        }
    }
}
