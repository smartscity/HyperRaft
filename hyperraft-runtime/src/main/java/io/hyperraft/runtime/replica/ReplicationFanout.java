package io.hyperraft.runtime.replica;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.protocol.Replication;
import java.util.concurrent.CompletionStage;
import java.util.function.Function;
import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;

/**
 * Encodes equal replication bodies once during a synchronous append fan-out.
 *
 * <p>The dispatcher discards this sender on leaving the send loop. Up to two
 * successful encodings cover an initial batch and its possible continuation.
 * The channel copies each payload into a fresh envelope before transport.
 */
@RequiredArgsConstructor(access = AccessLevel.PACKAGE)
final class ReplicationFanout implements ReplicationSender {
    private final ReplicaPeerChannel channel;
    private final Function<Replication, byte[]> encoder;
    private Body first;
    private Body second;

    @Override
    public CompletionStage<Void> replicate(NodeId peer, long id, Replication request) {
        return channel.sendReplication(peer, id, payload(request));
    }

    /**
     * Matches the full immutable request, including the prefix, advertised
     * commit index and entry content. A codec failure leaves both slots intact.
     */
    private byte[] payload(Replication request) {
        if (first != null && first.request().equals(request)) {
            return first.bytes();
        }
        if (second != null && second.request().equals(request)) {
            return second.bytes();
        }
        byte[] encoded = encoder.apply(request);
        if (first == null) {
            first = new Body(request, encoded);
        } else if (second == null) {
            second = new Body(request, encoded);
        }
        return encoded;
    }

    private record Body(Replication request, byte[] bytes) {}
}
