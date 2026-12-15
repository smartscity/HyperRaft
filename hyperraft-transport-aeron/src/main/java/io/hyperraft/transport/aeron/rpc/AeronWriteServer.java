package io.hyperraft.transport.aeron.rpc;

import io.aeron.Aeron;
import io.aeron.FragmentAssembler;
import io.aeron.Subscription;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.rpc.QueryRequest;
import io.hyperraft.transport.rpc.AdminRequest;
import io.hyperraft.transport.rpc.AdminResponse;
import io.hyperraft.transport.rpc.AdminRpcCodec;
import io.hyperraft.transport.rpc.QueryResponse;
import io.hyperraft.transport.rpc.QueryRpcCodec;
import io.hyperraft.transport.rpc.WriteRequest;
import io.hyperraft.transport.rpc.WriteResponse;
import io.hyperraft.transport.rpc.WriteRpcCodec;
import io.hyperraft.observability.metric.QueueSlot;

import java.util.Objects;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Separate Aeron RPC streams; the poller only decodes the envelope and enqueues
 * work.
 */
public final class AeronWriteServer implements AutoCloseable {
    private static final Logger LOG = Logger.getLogger(AeronWriteServer.class.getName());
    private final Endpoint localEndpoint;
    private final AeronTransportConfig config;
    private final RpcOutbound outbound;
    private final boolean efficientDispatch = Boolean.getBoolean("hyperraft.experimental.efficientDispatch");
    private RpcPublications publications;
    private final AtomicBoolean running = new AtomicBoolean();
    private Aeron aeron;
    private Subscription requests;

    public AeronWriteServer(Endpoint localEndpoint, AeronTransportConfig config) {
        this(localEndpoint, config, QueueSlot.DISABLED);
    }

    /**
     * Binds the Server's bounded response queue before the RPC poller starts.
     */
    public AeronWriteServer(Endpoint localEndpoint, AeronTransportConfig config,
                            QueueSlot queueObservation) {
        this.localEndpoint = Objects.requireNonNull(localEndpoint, "localEndpoint");
        this.config = Objects.requireNonNull(config, "config");
        outbound = new RpcOutbound(config.outboundCapacity(), queueObservation);
    }

    public synchronized void start(
            Consumer<WriteRequest> inbound, Runnable maintenance, Executor executor) {
        start(inbound, ignored -> {}, maintenance, executor);
    }

    public synchronized void start(
            Consumer<WriteRequest> inbound,
            Consumer<QueryRequest> queries,
            Runnable maintenance,
            Executor executor) {
        start(inbound, queries, ignored -> {}, maintenance, executor);
    }

    public synchronized void start(
            Consumer<WriteRequest> inbound,
            Consumer<QueryRequest> queries,
            Consumer<AdminRequest> administration,
            Runnable maintenance,
            Executor executor) {
        Objects.requireNonNull(inbound, "inbound");
        Objects.requireNonNull(queries, "queries");
        Objects.requireNonNull(administration, "administration");
        Objects.requireNonNull(maintenance, "maintenance");
        Objects.requireNonNull(executor, "executor");
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("write RPC already running");
        }
        try {
            aeron = Aeron.connect(new Aeron.Context().aeronDirectoryName(config.directory()));
            publications =
                    new RpcPublications(
                            aeron,
                            config.peerStreamId() + 2,
                            Math.min(64, config.outboundCapacity()));
            outbound.start();
            requests =
                    aeron.addSubscription(
                            RpcPublications.channel(localEndpoint), config.peerStreamId() + 1);
            executor.execute(() -> poll(inbound, queries, administration, maintenance));
        } catch (RuntimeException exception) {
            close();
            throw exception;
        }
    }

    public CompletionStage<Void> send(Endpoint target, WriteResponse response) {
        byte[] encoded;
        try (var span = io.hyperraft.observability.DiagnosticSpan.start(
                "RESPONSE_ENCODE", "", "", response.requestId(), response.logIndex())) {
            encoded = WriteRpcCodec.encodeResponse(response);
        }
        return sendBytes(target, encoded);
    }

    public CompletionStage<Void> send(Endpoint target, QueryResponse response) {
        return sendBytes(target, QueryRpcCodec.encodeResponse(response));
    }

    public CompletionStage<Void> send(Endpoint target, AdminResponse response) {
        return sendBytes(target, AdminRpcCodec.encodeResponse(response));
    }

    private CompletionStage<Void> sendBytes(Endpoint target, byte[] encoded) {
        return outbound.submit(
                target, encoded, System.nanoTime() + config.sendTimeoutMillis() * 1_000_000L);
    }

    private void poll(
            Consumer<WriteRequest> inbound, Consumer<QueryRequest> queries,
            Consumer<AdminRequest> administration, Runnable maintenance) {
        FragmentAssembler assembler =
                new FragmentAssembler(
                        (buffer, offset, length, header) -> {
                            byte[] bytes = new byte[length];
                            buffer.getBytes(offset, bytes);
                            try {
                                if (length > 0 && AdminRpcCodec.supportsVersion(bytes[0])) {
                                    administration.accept(AdminRpcCodec.decodeRequest(bytes));
                                } else if (length > 0 && bytes[0] == QueryRpcCodec.VERSION) {
                                    queries.accept(QueryRpcCodec.decodeRequest(bytes));
                                } else {
                                    inbound.accept(WriteRpcCodec.decodeRequest(bytes));
                                }
                            } catch (IllegalArgumentException exception) {
                                // Malformed frames have no trustworthy reply endpoint.
                            }
                        });
        try {
            while (running.get()) {
                int fragments = requests.poll(assembler, 100);
                maintenance.run();
                int count =
                        outbound.drain(item -> publications.get(item.target()).offer(item.bytes()));
                if (fragments == 0 && count == 0) {
                    boolean disconnected = efficientDispatch && !requests.isConnected() && outbound.armIfIdle();
                    LockSupport.parkNanos(disconnected ? 1_000_000 : 100_000);
                }
            }
        } catch (RuntimeException exception) {
            if (running.get()) {
                LOG.log(Level.SEVERE, "Aeron write RPC polling failed", exception);
                close();
            }
        }
    }

    @Override
    public synchronized void close() {
        if (!running.get()) {
            return;
        }
        long deadline = System.nanoTime() + config.sendTimeoutMillis() * 1_000_000L;
        while (outbound.size() > 0 && System.nanoTime() < deadline) {
            LockSupport.parkNanos(100_000);
        }
        if (!running.getAndSet(false)) {
            return;
        }
        outbound.close();
        if (requests != null) {
            requests.close();
        }
        if (publications != null) {
            publications.close();
        }
        if (aeron != null) {
            aeron.close();
        }
    }
}
