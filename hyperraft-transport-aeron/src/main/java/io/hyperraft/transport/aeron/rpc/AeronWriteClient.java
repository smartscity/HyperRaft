package io.hyperraft.transport.aeron.rpc;

import io.aeron.Aeron;
import io.aeron.FragmentAssembler;
import io.aeron.Subscription;
import io.aeron.driver.MediaDriver;
import io.aeron.driver.ThreadingMode;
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

import java.util.Objects;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;

/**
 * One bounded Aeron endpoint and poller per Client, shared across Groups.
 */
public final class AeronWriteClient implements AutoCloseable {
    private final Endpoint replyEndpoint;
    private final AeronTransportConfig config;
    private final RpcOutbound outbound;
    private RpcPublications publications;
    private final AtomicBoolean running = new AtomicBoolean();
    private Aeron aeron;
    private MediaDriver driver;
    private Subscription responses;

    public AeronWriteClient(Endpoint replyEndpoint, AeronTransportConfig config) {
        this.replyEndpoint = Objects.requireNonNull(replyEndpoint, "replyEndpoint");
        this.config = Objects.requireNonNull(config, "config");
        outbound = new RpcOutbound(config.outboundCapacity());
    }

    public synchronized void start(
            Consumer<WriteResponse> inbound,
            Runnable maintenance,
            Runnable onFailure,
            Executor executor) {
        start(inbound, ignored -> {}, maintenance, onFailure, executor);
    }

    public synchronized void start(
            Consumer<WriteResponse> inbound,
            Consumer<QueryResponse> queries,
            Runnable maintenance,
            Runnable onFailure,
            Executor executor) {
        start(inbound, queries, ignored -> {}, maintenance, onFailure, executor);
    }

    public synchronized void start(
            Consumer<WriteResponse> inbound,
            Consumer<QueryResponse> queries,
            Consumer<AdminResponse> administration,
            Runnable maintenance,
            Runnable onFailure,
            Executor executor) {
        Objects.requireNonNull(inbound, "inbound");
        Objects.requireNonNull(queries, "queries");
        Objects.requireNonNull(administration, "administration");
        Objects.requireNonNull(maintenance, "maintenance");
        Objects.requireNonNull(onFailure, "onFailure");
        Objects.requireNonNull(executor, "executor");
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("write client already running");
        }
        try {
            if (config.embeddedDriver()) {
                driver =
                        MediaDriver.launchEmbedded(
                                new MediaDriver.Context()
                                        .aeronDirectoryName(config.directory())
                                        .threadingMode(ThreadingMode.SHARED)
                                        .dirDeleteOnStart(false)
                                        .dirDeleteOnShutdown(true));
            }
            aeron = Aeron.connect(new Aeron.Context().aeronDirectoryName(config.directory()));
            publications =
                    new RpcPublications(
                            aeron,
                            config.peerStreamId() + 1,
                            Math.min(64, config.outboundCapacity()));
            outbound.start();
            responses =
                    aeron.addSubscription(
                            RpcPublications.channel(replyEndpoint), config.peerStreamId() + 2);
            executor.execute(() -> poll(inbound, queries, administration,
                    maintenance, onFailure));
        } catch (RuntimeException exception) {
            close();
            throw exception;
        }
    }

    /**
     * Normal completion proves local offer only. Failure proves no offer
     * succeeded.
     */
    public CompletionStage<Void> send(Endpoint target, WriteRequest request, long deadlineNanos) {
        io.hyperraft.observability.ClientAttemptTrace.bind(request.requestId());
        byte[] encoded;
        try (var span = io.hyperraft.observability.DiagnosticSpan.start(
                "REQUEST_ENCODE", "client", request.groupId().value(), request.requestId(), 0)) {
            encoded = WriteRpcCodec.encodeRequest(request);
        }
        var offered = sendBytes(target, encoded, deadlineNanos);
        if (io.hyperraft.observability.DiagnosticSpan.enabled()) {
            offered.whenComplete((value, failure) -> {
                if (failure == null) {
                    try (var span = io.hyperraft.observability.DiagnosticSpan.start(
                            "REQUEST_OFFERED", "client", request.groupId().value(), request.requestId(), 0)) {
                        // Local publication acceptance, not remote receipt.
                    }
                }
            });
        }
        return offered;
    }

    public CompletionStage<Void> send(Endpoint target, QueryRequest request, long deadlineNanos) {
        return sendBytes(target, QueryRpcCodec.encodeRequest(request), deadlineNanos);
    }

    public CompletionStage<Void> send(Endpoint target, AdminRequest request, long deadlineNanos) {
        return sendBytes(target, AdminRpcCodec.encodeRequest(request), deadlineNanos);
    }

    private CompletionStage<Void> sendBytes(Endpoint target, byte[] encoded, long deadlineNanos) {
        return outbound.submit(
                target,
                encoded,
                Math.min(
                        deadlineNanos,
                        System.nanoTime() + config.sendTimeoutMillis() * 1_000_000L));
    }

    public Endpoint replyEndpoint() {
        return replyEndpoint;
    }

    private void poll(
            Consumer<WriteResponse> inbound,
            Consumer<QueryResponse> queries,
            Consumer<AdminResponse> administration,
            Runnable maintenance,
            Runnable onFailure) {
        FragmentAssembler assembler =
                new FragmentAssembler(
                        (buffer, offset, length, header) -> {
                            byte[] bytes = new byte[length];
                            buffer.getBytes(offset, bytes);
                            try {
                                if (length > 0 && AdminRpcCodec.supportsVersion(bytes[0])) {
                                    administration.accept(AdminRpcCodec.decodeResponse(bytes));
                                } else if (length > 0 && bytes[0] == QueryRpcCodec.VERSION) {
                                    queries.accept(QueryRpcCodec.decodeResponse(bytes));
                                } else {
                                    var response = WriteRpcCodec.decodeResponse(bytes);
                                    try (var span = io.hyperraft.observability.DiagnosticSpan.start(
                                            "CLIENT_RESPONSE", "client", "", response.requestId(), response.logIndex())) {
                                        // The point precedes result decoding and public future completion.
                                    }
                                    inbound.accept(response);
                                }
                            } catch (IllegalArgumentException exception) {
                                // Ignore malformed responses with no trustworthy request ID.
                            }
                        });
        try {
            while (running.get()) {
                int fragments = responses.poll(assembler, 100);
                maintenance.run();
                int count =
                        outbound.drain(item -> publications.get(item.target()).offer(item.bytes()));
                if (fragments == 0 && count == 0) {
                    LockSupport.parkNanos(100_000);
                }
            }
        } catch (RuntimeException exception) {
            if (running.get()) {
                close();
                onFailure.run();
            }
        }
    }

    @Override
    public synchronized void close() {
        if (!running.getAndSet(false)) {
            return;
        }
        outbound.close();
        if (responses != null) {
            responses.close();
        }
        if (publications != null) {
            publications.close();
        }
        if (aeron != null) {
            aeron.close();
        }
        if (driver != null) {
            driver.close();
        }
    }
}
