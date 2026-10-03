package io.hyperraft.transport.peer;

@FunctionalInterface
public interface PeerInbound {
    /**
     * BACKPRESSURED must have no protocol side effect because delivery may be
     * retried.
     */
    PeerAdmission admit(PeerMessage message);
}
