package io.hyperraft.runtime.replica;

import io.hyperraft.transport.peer.PeerMessage;
import java.util.List;
import java.util.function.Consumer;

/**
 * A bounded inbox extraction transferred to the single Replica dispatcher.
 *
 * <p>Invocation runs outside the inbox monitor. Accepted requests retain terminal
 * failure ownership even if a protocol callback throws before registering work
 * with its next owner. ReplicaAgent serializes dispatch and lifecycle shutdown;
 * Inbox.stop rejects only work that has not transferred to this owner.
 */
sealed interface ReplicaInboxWork {
    void execute();

    record Peer(PeerMessage message, Consumer<PeerMessage> handler) implements ReplicaInboxWork {
        @Override
        public void execute() {
            handler.accept(message);
        }
    }

    record Appends(List<ReplicaInbox.Append> requests,
                   Consumer<List<ReplicaInbox.Append>> handler) implements ReplicaInboxWork {
        @Override
        public void execute() {
            try {
                handler.accept(requests);
            } catch (RuntimeException | Error failure) {
                requests.forEach(request -> request.result().completeExceptionally(failure));
                throw failure;
            }
        }
    }

    record Change(ReplicaInbox.Change request,
                  Consumer<ReplicaInbox.Change> handler) implements ReplicaInboxWork {
        @Override
        public void execute() {
            try {
                handler.accept(request);
            } catch (RuntimeException | Error failure) {
                request.result().completeExceptionally(failure);
                throw failure;
            }
        }
    }

    record Transfer(ReplicaInbox.Transfer request,
                    Consumer<ReplicaInbox.Transfer> handler) implements ReplicaInboxWork {
        @Override
        public void execute() {
            try {
                handler.accept(request);
            } catch (RuntimeException | Error failure) {
                request.result().completeExceptionally(failure);
                throw failure;
            }
        }
    }
}
