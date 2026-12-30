package io.hyperraft.runtime.replica;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.parallel.Isolated;

/**
 * CW11 replays the original bounds, ordering and shutdown checks with the
 * coordinated admission policy selected before inbox construction.
 */
@Isolated("Startup policy for the coordinated append lane")
final class GroupedInboxTest extends ReplicaInboxBackpressureTest {
    private static final String POLICY = "hyperraft.experimental.coordinatedWrites";
    private String previous;

    @BeforeEach
    void enableGroupedWrites() {
        previous = System.setProperty(POLICY, "true");
    }

    @AfterEach
    void restoreGroupedWrites() {
        if (previous == null) {
            System.clearProperty(POLICY);
        } else {
            System.setProperty(POLICY, previous);
        }
    }
}
