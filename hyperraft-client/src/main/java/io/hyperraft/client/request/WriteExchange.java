package io.hyperraft.client.request;

import io.hyperraft.client.WriteFailure;
import io.hyperraft.client.channel.ClientChannel;
import io.hyperraft.client.routing.ClientRouter;
import io.hyperraft.core.command.Command;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.client.WriteRetryPolicy;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.transport.rpc.WriteRequest;
import io.hyperraft.transport.rpc.WriteResponse;
import io.hyperraft.transport.rpc.WriteStatus;

import java.util.HashSet;
import java.util.Set;

/**
 * Owns one write's finite bootstrap probe and unresolved delivery state.
 *
 * <p>Submission becomes ambiguous before entering the channel: a successful
 * offer can precede its completion callback. Only an explicit no-offer failure
 * or pre-append NOT_LEADER response permits another attempt.
 */
final class WriteExchange<R> extends ClientExchange<R> {
    private enum Delivery {
        UNSENT,
        OFFER_UNRESOLVED
    }

    private final Command<R> command;
    private final CommandCodec codec;
    private final WriteRetryPolicy retryPolicy;
    private final WriteRequest request;
    private final ClientRouter router;
    private final ClientChannel channel;
    private final Set<NodeId> attempted = new HashSet<>();
    private Delivery delivery = Delivery.UNSENT;
    private NodeId lastTarget;

    WriteExchange(
            WriteRequest request, Command<R> command, CommandCodec codec, WriteRetryPolicy retryPolicy,
            long deadline,
            ClientRouter router,
            ClientChannel channel,
            Runnable release) {
        super(request.requestId(), deadline, release);
        this.request = request;
        this.command = command;
        this.codec = codec;
        this.retryPolicy = retryPolicy;
        this.router = router;
        this.channel = channel;
    }

    @Override
    synchronized void start() {
        if (done()) {
            return;
        }
        if (retryPolicy == WriteRetryPolicy.NONE && !attempted.isEmpty()) {
            fail(new WriteFailure(WriteStatus.NOT_LEADER));
            return;
        }
        ClientRouter.Selection selection = router.next(request.groupId(), attempted);
        if (selection == null || System.nanoTime() >= deadline()) {
            timedOut();
            return;
        }
        attempted.add(selection.nodeId());
        lastTarget = selection.nodeId();
        delivery = Delivery.OFFER_UNRESOLVED;
        try {
            channel.send(selection.endpoint(), request, deadline())
                    .whenComplete((ignored, failure) -> offered(failure));
        } catch (RuntimeException failure) {
            delivery = Delivery.UNSENT;
            start(); // The send boundary threw before a successful offer.
        }
    }

    private synchronized void offered(Throwable failure) {
        if (done()) {
            return;
        }
        if (failure != null) {
            delivery = Delivery.UNSENT;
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
                try {
                    succeed(codec.decodeResult(command, response.body()));
                } catch (RuntimeException failure) {
                    fail(new WriteFailure(WriteStatus.RESULT_DECODE_FAILED));
                }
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
                        delivery == Delivery.OFFER_UNRESOLVED
                                ? WriteStatus.UNKNOWN_OUTCOME
                                : WriteStatus.NOT_LEADER));
    }

    @Override
    synchronized void transportFailed() {
        fail(
                new WriteFailure(
                        delivery == Delivery.OFFER_UNRESOLVED
                                ? WriteStatus.UNKNOWN_OUTCOME
                                : WriteStatus.SERVER_STOPPED));
    }
}
