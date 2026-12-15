package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.assertThrows;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.parallel.Isolated;

/**
 * Replays the overload, failure and wakeup suite with monitor-confined lanes.
 */
@Isolated("Replica polling is selected at startup")
final class LeanInboxTest extends ReplicaInboxBackpressureTest {
    private static final String OPTION = "hyperraft.experimental.leanPolling";
    private String previous;

    @BeforeEach
    void enable() {
        previous = System.setProperty(OPTION, "true");
    }

    @AfterEach
    void restore() {
        if (previous == null) {
            System.clearProperty(OPTION);
        } else {
            System.setProperty(OPTION, previous);
        }
    }

    @Test
    void zeroCapacityIsRejectedByBothPolicies() {
        assertThrows(IllegalArgumentException.class, () -> new InboxLane<>(0, false));
        assertThrows(IllegalArgumentException.class, () -> new InboxLane<>(0, true));
    }
}
