package io.hyperraft.transport.peer;

/**
 * Adds caller-driven receive and publication work to a compatible peer transport.
 *
 * <p>Opening a duty prepares native resources without submitting an internal task.
 * One external execution owner supplies all duty calls and must stop them before
 * closing this transport. The original {@link PeerTransport#start} remains available.
 */
public interface DrivenPeerTransport extends PeerTransport {
    /**
     * Opens exactly one transport lifetime without starting another poll worker.
     *
     * <p>The readiness callback must be nonblocking and must not throw. Successful
     * send admission invokes it after publishing work. The caller's wake permit
     * must survive notification before worker startup or immediately before park.
     * Another open/start after this driven opening, including after close, fails
     * before acquiring a second owner. Legacy-only restart remains provider-owned.
     */
    PeerTransportDuty openDuty(PeerInbound inbound, Runnable ready);
}
