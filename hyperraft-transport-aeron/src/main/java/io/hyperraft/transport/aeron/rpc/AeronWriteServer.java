package io.hyperraft.transport.aeron.rpc;

import io.aeron.Aeron;
import io.aeron.FragmentAssembler;
import io.aeron.Publication;
import io.aeron.Subscription;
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
import java.util.logging.Level;
import java.util.logging.Logger;
import org.agrona.concurrent.UnsafeBuffer;

/** Separate Aeron RPC streams; the poller only decodes the envelope and enqueues work. */
public final class AeronWriteServer implements AutoCloseable {
    private static final Logger LOG = Logger.getLogger(AeronWriteServer.class.getName());
    private final Endpoint localEndpoint;
    private final AeronTransportConfig config;
    private final Semaphore outboundCredits;
    private final int maxPublications;
    private final ConcurrentLinkedQueue<Outbound> outbound = new ConcurrentLinkedQueue<>();
    private final Map<Endpoint, Publication> publications = new ConcurrentHashMap<>();
    private final AtomicBoolean running = new AtomicBoolean();
    private Aeron aeron;
    private Subscription requests;

    public AeronWriteServer(Endpoint localEndpoint, AeronTransportConfig config) {
        this.localEndpoint = Objects.requireNonNull(localEndpoint, "localEndpoint");
        this.config = Objects.requireNonNull(config, "config");
        outboundCredits = new Semaphore(config.outboundCapacity());
        maxPublications = Math.min(64, config.outboundCapacity());
    }

    public synchronized void start(Consumer<WriteRequest> inbound,
                                   Runnable maintenance, Executor executor) {
        start(inbound, ignored -> { }, maintenance, executor);
    }

    public synchronized void start(Consumer<WriteRequest> inbound,
                                   Consumer<QueryRequest> queries,
                                   Runnable maintenance, Executor executor) {
        Objects.requireNonNull(inbound, "inbound");
        Objects.requireNonNull(queries, "queries");
        Objects.requireNonNull(maintenance, "maintenance");
        Objects.requireNonNull(executor, "executor");
        if (!running.compareAndSet(false, true)) {
            throw new IllegalStateException("write RPC already running");
        }
        try {
            aeron = Aeron.connect(new Aeron.Context().aeronDirectoryName(config.directory()));
            requests = aeron.addSubscription(channel(localEndpoint),
                    config.peerStreamId() + 1);
            executor.execute(() -> poll(inbound, queries, maintenance));
        } catch (RuntimeException exception) {
            close();
            throw exception;
        }
    }

    public CompletionStage<Void> send(Endpoint target, WriteResponse response) {
        return sendBytes(target, WriteRpcCodec.encodeResponse(response));
    }

    public CompletionStage<Void> send(Endpoint target, QueryResponse response) {
        return sendBytes(target, QueryRpcCodec.encodeResponse(response));
    }

    private CompletionStage<Void> sendBytes(Endpoint target, byte[] encoded) {
        if (!running.get()) {
            return CompletableFuture.failedFuture(new IllegalStateException("write RPC stopped"));
        }
        if (!outboundCredits.tryAcquire()) {
            return CompletableFuture.failedFuture(new RejectedExecutionException(
                    "write response queue full"));
        }
        CompletableFuture<Void> result = new CompletableFuture<>();
        outbound.add(new Outbound(target, new UnsafeBuffer(encoded), result,
                System.nanoTime() + config.sendTimeoutMillis() * 1_000_000L));
        return result;
    }

    private void poll(Consumer<WriteRequest> inbound, Consumer<QueryRequest> queries,
                      Runnable maintenance) {
        FragmentAssembler assembler = new FragmentAssembler((buffer, offset, length, header) -> {
            byte[] bytes = new byte[length];
            buffer.getBytes(offset, bytes);
            try {
                if (length > 0 && bytes[0] == QueryRpcCodec.VERSION) {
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
                LOG.log(Level.SEVERE, "Aeron write RPC polling failed", exception);
                close();
            }
        }
    }

    private void offer(Outbound item) {
        if (!running.get() || System.nanoTime() >= item.deadlineNanos()) {
            fail(item, new IllegalStateException("write response not sent"));
            return;
        }
        try {
            Publication publication = publication(item.target());
            long result = publication.offer(item.bytes());
            if (result > 0) {
                outboundCredits.release();
                item.result().complete(null);
            } else if (result == Publication.CLOSED
                    || result == Publication.MAX_POSITION_EXCEEDED) {
                fail(item, new IllegalStateException("write response publication unavailable"));
            } else {
                outbound.add(item);
            }
        } catch (RuntimeException exception) {
            fail(item, exception);
        }
    }

    private Publication publication(Endpoint target) {
        Publication existing = publications.get(target);
        if (existing != null) return existing;
        if (publications.size() >= maxPublications) {
            Endpoint oldest = publications.keySet().iterator().next();
            Publication removed = publications.remove(oldest);
            if (removed != null) removed.close();
        }
        return publications.computeIfAbsent(target,
                endpoint -> aeron.addPublication(channel(endpoint),
                        config.peerStreamId() + 2));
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
        if (!running.get()) return;
        long deadline = System.nanoTime() + config.sendTimeoutMillis() * 1_000_000L;
        while (outboundCredits.availablePermits() < config.outboundCapacity()
                && System.nanoTime() < deadline) {
            LockSupport.parkNanos(100_000);
        }
        if (!running.getAndSet(false)) return;
        Outbound item;
        while ((item = outbound.poll()) != null) {
            fail(item, new IllegalStateException("write RPC stopped"));
        }
        if (requests != null) requests.close();
        publications.values().forEach(Publication::close);
        publications.clear();
        if (aeron != null) aeron.close();
    }

    private record Outbound(Endpoint target, UnsafeBuffer bytes,
                            CompletableFuture<Void> result, long deadlineNanos) {
    }
}
