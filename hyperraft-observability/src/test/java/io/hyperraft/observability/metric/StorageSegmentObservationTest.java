package io.hyperraft.observability.metric;

import io.hyperraft.core.identity.GroupId;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertTrue;

class StorageSegmentObservationTest {
    @Test
    void withdrawnGroupReleasesInventoryAndStaleSlotCannotRepublish() {
        try (PrometheusObservationRegistry registry =
                     new PrometheusObservationRegistry("c", "n", false)) {
            StorageSegmentObservation observation = StorageSegmentObservation.bind(registry);
            GroupId group = new GroupId("g");
            StorageSegmentObservation.Slot former = observation.group(group);
            former.publish(2, 4096);
            observation.unregister(group);
            former.publish(3, 8192);
            String withdrawn = registry.scrape();
            assertTrue(withdrawn.contains(
                    "hyperraft_storage_segments{cluster_id=\"c\",node_id=\"n\"} 0.0"));
            assertTrue(withdrawn.contains(
                    "hyperraft_storage_active_segment_bytes{cluster_id=\"c\",node_id=\"n\"} 0.0"));

            observation.group(group).publish(1, 1024);
            String rebuilt = registry.scrape();
            assertTrue(rebuilt.contains(
                    "hyperraft_storage_segments{cluster_id=\"c\",node_id=\"n\"} 1.0"));
            assertTrue(rebuilt.contains(
                    "hyperraft_storage_active_segment_bytes{cluster_id=\"c\",node_id=\"n\"} 1024.0"));
        }
    }
}
