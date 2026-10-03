package io.hyperraft.client.request;

import io.hyperraft.client.WriteFailure;
import io.hyperraft.client.channel.ClientChannel;
import io.hyperraft.client.routing.ClientRouter;
import io.hyperraft.core.command.WriteResult;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.rpc.WriteRequest;
import io.hyperraft.transport.rpc.WriteResponse;
import io.hyperraft.transport.rpc.WriteStatus;

import java.util.HashSet;
import java.util.Set;

/**
 * Owns one write's finite bootstrap probe and its unresolved successful-offer
 * state.
 */
final class WriteExchange extends ClientExchange<WriteResult> {
    private enum Delivery {
        UNSENT,
        SENT_UNRESOLVED
    }

    private final WriteRequest request;
    private final ClientRouter router;
    private final ClientChannel channel;
    private final Set<NodeId> attempted = new HashSet<>();
    private Delivery delivery = Delivery.UNSENT;
    private NodeId lastTarget;

    WriteExchange(
            WriteRequest request,
            long deadline,
            ClientRouter router,
            ClientChannel channel,
            Runnable release) {
        super(request.requestId(), deadline, release);
        this.request = request;
        this.router = router;
        this.channel = channel;
    }

    @Override
    synchronized void start() {
        if (done()) {
            return;
        }
        ClientRouter.Selection selection = router.next(request.groupId(), attempted);
        if (selection == null || System.nanoTime() >= deadline()) {
            timedOut();
            return;
        }
        attempted.add(selection.nodeId());
        lastTarget = selection.nodeId();
        try {
            channel.send(selection.endpoint(), request, deadline())
                    .whenComplete((ignored, failure) -> offered(failure));
        } catch (RuntimeException failure) {
            start(); // The send boundary threw before a successful offer.
        }
    }

    private synchronized void offered(Throwable failure) {
        if (done()) {
            return;
        }
        if (failure == null) {
            delivery = Delivery.SENT_UNRESOLVED;
        } else {
            start(); // Exceptional send completion proves no offer succeeded.
        }
    }

    synchronized void response(WriteResponse response) {
        if (done()) {
            return;
        }
        switch (response.status()) {
            case SUCCESS -> {
                router.hint(
                        request.groupId(),
                        response.leaderHint() == null ? lastTarget : response.leaderHint());
                succeed(new WriteResult(response.logIndex(), response.term()));
            }
            case NOT_LEADER -> {
                delivery = Delivery.UNSENT;
                router.hint(request.groupId(), response.leaderHint());
                start();
            }
            default -> fail(new WriteFailure(response.status()));
        }
    }

    @Override
    synchronized void timedOut() {
        fail(
                new WriteFailure(
                        delivery == Delivery.SENT_UNRESOLVED
                                ? WriteStatus.UNKNOWN_OUTCOME
                                : WriteStatus.NOT_LEADER));
    }

    @Override
    synchronized void transportFailed() {
        fail(
                new WriteFailure(
                        delivery == Delivery.SENT_UNRESOLVED
                                ? WriteStatus.UNKNOWN_OUTCOME
                                : WriteStatus.SERVER_STOPPED));
    }
}
