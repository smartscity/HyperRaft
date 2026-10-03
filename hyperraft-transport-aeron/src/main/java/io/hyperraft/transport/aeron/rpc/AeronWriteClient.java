package io.hyperraft.transport.aeron.rpc;

import io.aeron.Aeron;
import io.aeron.FragmentAssembler;
import io.aeron.Publication;
import io.aeron.Subscription;
import io.aeron.driver.MediaDriver;
import io.aeron.driver.ThreadingMode;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.rpc.WriteRequest;
import io.hyperraft.transport.rpc.WriteResponse;
import io.hyperraft.transport.rpc.WriteRpcCodec;
import io.hyperraft.transport.rpc.QueryRequest;
import io.hyperraft.transport.rpc.QueryResponse;
import io.hyperraft.transport.rpc.QueryRpcCodec;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executor;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import org.agrona.concurrent.UnsafeBuffer;

/** One bounded Aeron endpoint and poller per Client, shared across Groups. */
public final class AeronWriteClient implements AutoCloseable {
    private final Endpoint replyEndpoint;
    private final AeronTransportConfig config;
    private final Semaphore outboundCredits;
    private final ConcurrentLinkedQueue<Outbound> outbound = new ConcurrentLinkedQueue<>();
    private final Map<Endpoint, Publication> publications = new ConcurrentHashMap<>();
    private final AtomicBoolean running = new AtomicBoolean();
    private Aeron aeron;
    private MediaDriver driver;
    private Subscription responses;

    public AeronWriteClient(Endpoint replyEndpoint, AeronTransportConfig config) {
        this.replyEndpoint = Objects.requireNonNull(replyEndpoint, "replyEndpoint");
        this.config = Objects.requireNonNull(config, "config");
        outboundCredits = new Semaphore(config.outboundCapacity());
    }

    public synchronized void start(Consumer<WriteResponse> inbound,
                                   Runnable maintenance, Runnable onFailure,
                                   Executor executor) {
        start(inbound, ignored -> { }, maintenance, onFailure, executor);
    }

    public synchronized void start(Consumer<WriteResponse> inbound,
                                   Consumer<QueryResponse> queries,
                                   Runnable maintenance, Runnable onFailure,
                                   Executor executor) {
        Objects.requireNonNull(inbound, "inbound");
        Objects.requireNonNull(queries, "queries");
        Objects.requireNonNull(maintenance, "maintenance");
        Objects.requireNonNull(onFailure, "onFailure");
        Objects.requireNonNull(executor, "executor");
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("write client already running");
        }
        try {
            if (config.embeddedDriver()) {
                driver = MediaDriver.launchEmbedded(new MediaDriver.Context()
                        .aeronDirectoryName(config.directory())
                        .threadingMode(ThreadingMode.SHARED)
                        .dirDeleteOnStart(false)
                        .dirDeleteOnShutdown(true));
            }
            aeron = Aeron.connect(new Aeron.Context().aeronDirectoryName(config.directory()));
            responses = aeron.addSubscription(channel(replyEndpoint),
                    config.peerStreamId() + 2);
            executor.execute(() -> poll(inbound, queries, maintenance, onFailure));
        } catch (RuntimeException exception) {
            close();
            throw exception;
        }
    }

    /** Normal completion proves local offer only. Failure proves no offer succeeded. */
    public CompletionStage<Void> send(Endpoint target, WriteRequest request,
                                      long deadlineNanos) {
        return sendBytes(target, WriteRpcCodec.encodeRequest(request), deadlineNanos);
    }

    public CompletionStage<Void> send(Endpoint target, QueryRequest request,
                                      long deadlineNanos) {
        return sendBytes(target, QueryRpcCodec.encodeRequest(request), deadlineNanos);
    }

    private CompletionStage<Void> sendBytes(Endpoint target, byte[] encoded,
                                             long deadlineNanos) {
        if (!running.get()) {
            return CompletableFuture.failedFuture(new IllegalStateException("client stopped"));
        }
        if (!outboundCredits.tryAcquire()) {
            return CompletableFuture.failedFuture(new RejectedExecutionException(
                    "write client outbound queue full"));
        }
        CompletableFuture<Void> result = new CompletableFuture<>();
        outbound.add(new Outbound(target, new UnsafeBuffer(encoded), result,
                Math.min(deadlineNanos,
                        System.nanoTime() + config.sendTimeoutMillis() * 1_000_000L)));
        return result;
    }

    public Endpoint replyEndpoint() {
        return replyEndpoint;
    }

    private void poll(Consumer<WriteResponse> inbound, Consumer<QueryResponse> queries,
                      Runnable maintenance, Runnable onFailure) {
        FragmentAssembler assembler = new FragmentAssembler((buffer, offset, length, header) -> {
            byte[] bytes = new byte[length];
            buffer.getBytes(offset, bytes);
            try {
                if (length > 0 && bytes[0] == QueryRpcCodec.VERSION) {
                    queries.accept(QueryRpcCodec.decodeResponse(bytes));
                } else {
                    inbound.accept(WriteRpcCodec.decodeResponse(bytes));
                }
            } catch (IllegalArgumentException exception) {
                // Ignore malformed responses with no trustworthy request ID.
            }
        });
        try {
            while (running.get()) {
                int fragments = responses.poll(assembler, 100);
                maintenance.run();
                int count = outbound.size();
                for (int index = 0; index < count; index++) {
                    Outbound item = outbound.poll();
                    if (item == null) break;
                    offer(item);
                }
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

    private void offer(Outbound item) {
        if (!running.get() || System.nanoTime() >= item.deadlineNanos()) {
            fail(item, new IllegalStateException("write request was not sent"));
            return;
        }
        try {
            Publication publication = publications.computeIfAbsent(item.target(),
                    target -> aeron.addPublication(channel(target),
                            config.peerStreamId() + 1));
            long result = publication.offer(item.bytes());
            if (result > 0) {
                outboundCredits.release();
                item.result().complete(null);
            } else if (result == Publication.CLOSED
                    || result == Publication.MAX_POSITION_EXCEEDED) {
                fail(item, new IllegalStateException("write request publication unavailable"));
            } else {
                outbound.add(item);
            }
        } catch (RuntimeException exception) {
            fail(item, exception);
        }
    }

    private void fail(Outbound item, RuntimeException cause) {
        outboundCredits.release();
        item.result().completeExceptionally(cause);
    }

    private static String channel(Endpoint endpoint) {
        return "aeron:udp?endpoint=" + endpoint.host() + ":" + endpoint.port();
    }

    @Override
    public synchronized void close() {
        if (!running.getAndSet(false)) return;
        Outbound item;
        while ((item = outbound.poll()) != null) {
            fail(item, new IllegalStateException("client stopped"));
        }
        if (responses != null) responses.close();
        publications.values().forEach(Publication::close);
        publications.clear();
        if (aeron != null) aeron.close();
        if (driver != null) driver.close();
    }

    private record Outbound(Endpoint target, UnsafeBuffer bytes,
                            CompletableFuture<Void> result, long deadlineNanos) {
    }
}
