package io.hyperraft.integration;

import io.hyperraft.client.channel.AeronClientChannel;
import io.hyperraft.client.request.ClientOperations;
import io.hyperraft.client.routing.ClientRouter;
import io.hyperraft.core.command.Command;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.query.Query;
import io.hyperraft.core.query.ReadConsistency;
import io.hyperraft.discovery.Registry;
import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import io.hyperraft.tools.concurrent.ShutdownPolicy;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.aeron.rpc.AeronWriteClient;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import io.hyperraft.transport.codec.DefaultQueryCodec;

import java.net.DatagramSocket;
import java.net.SocketException;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Exercises the real bounded Client request lanes while losing one inbound RPC
 * response at a test-owned transport callback.
 *
 * <p>This fixture owns its Aeron endpoint and poller. Only the selected response
 * is discarded; request admission, retry, timeout, and completion remain in the
 * production {@link ClientOperations} implementation.
 */
final class LostResponseClient implements AutoCloseable {
    private final AtomicBoolean dropWrite = new AtomicBoolean();
    private final AtomicBoolean dropQuery = new AtomicBoolean();
    private final AtomicBoolean closed = new AtomicBoolean();
    private final AeronClientChannel channel;
    private final ClientOperations operations;
    private final ManagedExecutor poller;

    /**
     * Starts one test Client against the Cluster's real Aeron transport.
     */
    LostResponseClient(ClusterHarness cluster, List<NodeId> bootstrap) {
        Registry registry = cluster.discovery().registry();
        ClientRouter router = new ClientRouter(registry, bootstrap,
                registry.clusterNodes().get(ClusterHarness.CLUSTER), 256);
        Endpoint reply = new Endpoint("127.0.0.1", freeUdpPort());
        channel = new AeronClientChannel(new AeronWriteClient(reply,
                new AeronTransportConfig(cluster.aeronDirectory(), 2001, 2048, 2000, false)));
        operations = ClientOperations.create(ClusterHarness.CLUSTER,
                new DefaultCommandCodec(), new DefaultQueryCodec(), router, channel, 256, 256);
        poller = BoundedExecutorFactory.INSTANCE.create(new ExecutorSpec(
                "hyperraft-lost-response-test", 1, 1,
                ShutdownPolicy.INTERRUPT_AFTER_TIMEOUT));
        try {
            channel.start(response -> {
                if (!dropWrite.compareAndSet(true, false)) {
                    operations.response(response);
                }
            }, response -> {
                if (!dropQuery.compareAndSet(true, false)) {
                    operations.response(response);
                }
            }, () -> operations.expire(System.nanoTime()), operations::failAll,
                    poller.executor());
        } catch (RuntimeException failure) {
            close();
            throw failure;
        }
    }

    /**
     * Discards the next decoded write response in this test Client's callback.
     */
    void dropNextWriteResponse() {
        dropWrite.set(true);
    }

    /**
     * Discards the next decoded query response in this test Client's callback.
     */
    void dropNextQueryResponse() {
        dropQuery.set(true);
    }

    /**
     * Submits a write through the production exchange and deadline owners.
     */
    <R> CompletionStage<R> execute(GroupId group, Command<R> command, Duration timeout) {
        return operations.execute(group, command, timeout);
    }

    /**
     * Submits a query through the production exchange and deadline owners.
     */
    <R> CompletionStage<R> query(GroupId group, Query<R> query,
                                 ReadConsistency consistency, Duration timeout) {
        return operations.query(group, query, consistency, timeout);
    }

    /**
     * Stops admission, closes transport, fails remaining exchanges, and joins
     * the test-owned poller.
     */
    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        operations.quiesce();
        try {
            channel.close();
        } finally {
            operations.failAll();
            poller.close();
        }
    }

    private static int freeUdpPort() {
        try (DatagramSocket socket = new DatagramSocket(0)) {
            return socket.getLocalPort();
        } catch (SocketException failure) {
            throw new IllegalStateException("cannot allocate test Client reply port", failure);
        }
    }
}
