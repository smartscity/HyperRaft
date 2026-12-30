package io.hyperraft.transport.aeron.peer;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

/**
 * Drives CW41 without a wall-clock race or native driver.
 */
final class PeerReceiveInterestTest {
    @Test
    void emptyTurnsWaitForNativeWorkOrWatchdogEvenAcrossClockRollover() {
        var interest = new PeerReceiveInterest();
        long start = Long.MAX_VALUE - 100;
        assertTrue(interest.due(false, start));
        interest.afterTurn(0, false, 0);
        assertFalse(interest.due(false, start + 1));
        assertFalse(interest.due(false, start + PeerDriverProgress.WATCHDOG_NANOS - 1));
        assertTrue(interest.due(false, start + PeerDriverProgress.WATCHDOG_NANOS));
        interest.afterTurn(0, false, 0);
        assertTrue(interest.due(true, start + PeerDriverProgress.WATCHDOG_NANOS + 1));
    }

    @Test
    void abortedFragmentsAndFullBatchesKeepDrainingWithoutAnExtraSignal() {
        var interest = new PeerReceiveInterest();
        assertTrue(interest.due(true, 0));
        interest.afterTurn(0, true, 0);
        assertTrue(interest.due(false, 1));
        interest.afterTurn(100, false, 0);
        assertTrue(interest.due(false, 2));
        interest.afterTurn(1, false, 0);
        assertTrue(interest.due(false, 3));
        interest.afterTurn(0, false, 0);
        assertFalse(interest.due(false, 4));
    }

    @Test
    void registrationMayHaveDrivenTheReceiverBetweenPolls() {
        var interest = new PeerReceiveInterest();
        assertTrue(interest.due(false, 1));
        interest.afterTurn(0, false, 0);
        assertFalse(interest.due(false, 2));
        interest.afterTurn(0, false, 1);
        assertTrue(interest.due(false, 3));
    }
}
