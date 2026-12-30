package io.hyperraft.transport.peer.internal;

import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.transport.peer.PeerMessage;
import java.util.concurrent.CompletionStage;

/**
 * Optional internal admission of two ready messages to the same endpoint.
 * Each result is strictly local and carries its own timeout and capacity charge.
 */
public interface PairedOffer {
    Results sendPair(Endpoint target, PeerMessage first, PeerMessage second);

    record Results(CompletionStage<Void> first, CompletionStage<Void> second) {}
}
