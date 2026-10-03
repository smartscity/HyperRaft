package io.hyperraft.runtime.replica;

import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerMessage;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Static typed bindings isolate envelope decoding from each protocol flow.
 */
final class PeerMessageDispatcher implements Consumer<PeerMessage> {
    private final Map<MessageType, Consumer<PeerMessage>> handlers;

    PeerMessageDispatcher(Map<MessageType, Consumer<PeerMessage>> handlers) {
        this.handlers = Map.copyOf(handlers);
    }

    @Override
    public void accept(PeerMessage message) {
        try {
            handlers.get(message.type()).accept(message);
        } catch (IllegalArgumentException malformed) {
            // A malformed peer payload is discarded before protocol handling.
        }
    }

    static <T> Consumer<PeerMessage> bind(Function<byte[], T> decode, Consumer<PeerRequest<T>> handler) {
        return message -> handler.accept(new PeerRequest<>(message.sourceNodeId(),
                message.requestId(), decode.apply(message.payload())));
    }
}
