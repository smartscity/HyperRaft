package io.hyperraft.integration;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.runtime.config.ElectionConfig;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.stream.IntStream;

/** Current architecture gate: hosted Group count must not allocate one executor per Group. */
final class ResourceOwnershipAcceptanceTest {
    @Test
    void oneTenAndHundredGroupsUseBoundedServerOwnedWorkers(@TempDir Path temporary)
            throws Exception {
        ElectionConfig timing =
                new ElectionConfig(
                        Duration.ofMillis(350), Duration.ofMillis(700), Duration.ofMillis(80));
        for (int count : List.of(1, 10, 100)) {
            List<GroupId> groups =
                    IntStream.range(0, count)
                            .mapToObj(index -> new GroupId("resource-group-" + index))
                            .toList();
            Path directory = Files.createDirectories(temporary.resolve("groups-" + count));
            try (ClusterHarness cluster = new ClusterHarness(directory, 1, timing, groups)) {
                cluster.start(0);
                assertEquals(count, cluster.server(0).replicas().size());
                long workers =
                        Thread.getAllStackTraces().keySet().stream()
                                .filter(Thread::isAlive)
                                .filter(thread -> thread.getName().startsWith("hyperraft-node-1-"))
                                .count();
                assertTrue(workers > 0, "Server workers must be running");
                assertTrue(
                        workers <= 6,
                        () -> count + " Groups created " + workers + " Server workers");
            }
        }
    }
}
