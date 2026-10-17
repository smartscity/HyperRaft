package io.hyperraft.server;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.observability.metric.PrometheusObservationRegistry;
import io.hyperraft.observability.metric.StorageSegmentObservation;
import io.hyperraft.storage.log.FileLogStorage;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertTrue;

class ObservedLogStorageTest {
    @TempDir
    Path directory;

    @Test
    void segmentInventoryFollowsRotationAndSuffixTruncation() {
        GroupId group = new GroupId("g");
        FileLogStorage file = new FileLogStorage(directory, new NodeId("n"), group,
                64 * 1024);
        try (PrometheusObservationRegistry registry =
                     new PrometheusObservationRegistry("c", "n", false)) {
            ObservedLogStorage observed = new ObservedLogStorage(file, registry,
                    StorageSegmentObservation.bind(registry).group(group));
            for (int index = 1; index <= 3; index++) {
                observed.append(new LogEntry(index, 1, LogEntryKind.DATA,
                        new byte[30_000]));
            }
            assertTrue(registry.scrape().contains(
                    "hyperraft_storage_segments{cluster_id=\"c\",node_id=\"n\"} 2.0"));
            observed.truncateSuffix(1);
            String scrape = registry.scrape();
            assertTrue(scrape.contains(
                    "hyperraft_storage_segments{cluster_id=\"c\",node_id=\"n\"} 1.0"));
            assertTrue(scrape.contains("hyperraft_storage_active_segment_bytes"));
        }
    }
}
