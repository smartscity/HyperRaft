package io.hyperraft.server.rpc;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.transport.aeron.rpc.AeronWriteServer;
import io.hyperraft.transport.rpc.AdminRequest;
import io.hyperraft.transport.rpc.AdminResponse;
import io.hyperraft.transport.rpc.AdminStatus;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.observability.metric.TransportObservation;
import java.util.Map;
import java.util.Objects;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/**
 * Bounded control request admission outside the Aeron and Raft pollers.
 *
 * <p>At most 256 accepted requests occupy shared Server administration
 * workers or await their owning Raft completion. Shutdown explicitly answers
 * accepted requests with SERVER_STOPPED; a command already in progress can
 * still have an ambiguous Raft effect that callers must reconcile.
 */
final class AdminRequestExecution implements AutoCloseable {
    private final AeronWriteServer transport;
    private final QueueSlot observation;
    private final TransportObservation transportObservation;
    private final Semaphore credits = new Semaphore(256);
    private final Map<Key, Pending> pending = new ConcurrentHashMap<>();
    private volatile Function<AdminRequest, CompletionStage<AdminResponse>> handler;
    private volatile ExecutorService workers;
    private volatile boolean accepting;

    AdminRequestExecution(AeronWriteServer transport) {
        this(transport, QueueSlot.DISABLED, TransportObservation.disabled());
    }

    AdminRequestExecution(AeronWriteServer transport, QueueSlot observation) {
        this(transport, observation, TransportObservation.disabled());
    }

    AdminRequestExecution(AeronWriteServer transport, QueueSlot observation,
                          TransportObservation transportObservation) {
        this.transport = Objects.requireNonNull(transport, "transport");
        this.observation = Objects.requireNonNull(observation, "observation");
        this.transportObservation = Objects.requireNonNull(
                transportObservation, "transportObservation");
    }

    synchronized void bind(Function<AdminRequest, CompletionStage<AdminResponse>> handler) {
        if (this.handler != null || accepting) {
            throw new IllegalStateException("Administration already bound");
        }
        this.handler = Objects.requireNonNull(handler, "handler");
    }

    synchronized void start(ExecutorService executor) {
        if (handler == null || workers != null) {
            throw new IllegalStateException("Administration not bound or already started");
        }
        workers = Objects.requireNonNull(executor, "executor");
        accepting = true;
    }

    void receive(AdminRequest request) {
        if (!accepting) {
            respond(request, AdminStatus.SERVER_STOPPED);
            return;
        }
        Key key = new Key(request.replyEndpoint(), request.requestId());
        if (pending.containsKey(key)) {
            return;
        }
        if (!credits.tryAcquire()) {
            observation.rejected();
            respond(request, AdminStatus.BACKPRESSURE);
            return;
        }
        Pending admitted = new Pending(key, request);
        if (pending.putIfAbsent(key, admitted) != null) {
            credits.release();
            return;
        }
        observation.admitted();
        try {
            workers.execute(() -> dispatch(admitted));
        } catch (RejectedExecutionException failure) {
            observation.rejected();
            admitted.finish(AdminResponse.failure(request.requestId(),
                    AdminStatus.BACKPRESSURE, null));
        }
    }

    private void dispatch(Pending admitted) {
        if (!accepting) {
            admitted.finish(AdminResponse.failure(admitted.request.requestId(),
                    AdminStatus.SERVER_STOPPED, null));
            return;
        }
        try {
            handler.apply(admitted.request).whenComplete((response, failure) -> {
                if (failure != null || response == null) {
                    admitted.finish(AdminResponse.failure(admitted.request.requestId(),
                            AdminStatus.INTERNAL, null));
                } else {
                    admitted.finish(response);
                }
            });
        } catch (RuntimeException failure) {
            admitted.finish(AdminResponse.failure(admitted.request.requestId(),
                    AdminStatus.INTERNAL, null));
        }
    }

    private void respond(AdminRequest request, AdminStatus status) {
        transportObservation.adminCompleted(status == AdminStatus.SUCCESS);
        try {
            transport.send(request.replyEndpoint(),
                    AdminResponse.failure(request.requestId(), status, null));
        } catch (RuntimeException ignored) {
            // The caller treats a lost reply as ambiguous and reobserves.
        }
    }

    @Override
    public synchronized void close() {
        accepting = false;
        for (Pending admitted : pending.values()) {
            admitted.finish(AdminResponse.failure(admitted.request.requestId(),
                    AdminStatus.SERVER_STOPPED, null));
        }
        observation.close();
    }

    private record Key(Endpoint endpoint, long requestId) {}

    private final class Pending {
        private final Key key;
        private final AdminRequest request;
        private final AtomicBoolean completed = new AtomicBoolean();

        private Pending(Key key, AdminRequest request) {
            this.key = key;
            this.request = request;
        }

        private void finish(AdminResponse response) {
            if (completed.compareAndSet(false, true)) {
                pending.remove(key, this);
                credits.release();
                observation.drained();
                transportObservation.adminCompleted(response.status() == AdminStatus.SUCCESS);
                try {
                    transport.send(request.replyEndpoint(), response);
                } catch (RuntimeException ignored) {
                    // Admission has ended; the caller must reconcile a lost reply.
                }
            }
        }
    }
}
