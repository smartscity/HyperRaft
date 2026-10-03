package io.hyperraft.transport.peer;

/**
 * Result of attempting to hand an inbound peer message to its replica owner.
 */
public enum PeerAdmission {
    ACCEPTED,
    BACKPRESSURED,
    REJECTED,
    STOPPED
}
