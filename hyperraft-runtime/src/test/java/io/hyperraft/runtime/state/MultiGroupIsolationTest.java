package io.hyperraft.runtime.state;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ShutdownPolicy;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.io.TempDir;

/**
 * Controlled backlog and callback faults exercise the real shared State owners.
 */
// The outer budget includes creating up to 500 real durable logs. Progress assertions
// after admission retain their independent five-second bounds.
@Timeout(180)
class MultiGroupIsolationTest {
    @Test
    @org.junit.jupiter.api.parallel.ResourceLock(org.junit.jupiter.api.parallel.Resources.SYSTEM_PROPERTIES)
    void eightyPercentHotBacklogYieldsToColdGroupsThroughFiveHundredGroups(@TempDir Path root)
            throws Exception {
        String option = "hyperraft.experimental.applyBatchRead";
        String previous = System.getProperty(option);
        try {
            for (int groups : List.of(10, 100, 500)) {
                GroupId hot = new GroupId("hot");
                int hotEntries = 4 * (groups - 1);
                var logs = committedBacklog(root.resolve("groups-" + groups), hot, hotEntries, groups);
                System.setProperty(option, "false");
                verifyBacklog(logs, hot, hotEntries);
                System.setProperty(option, "true");
                verifyBacklog(logs, hot, hotEntries);
            }
        } finally {
            if (previous == null) {
                System.clearProperty(option);
            } else {
                System.setProperty(option, previous);
            }
        }
    }

    /**
     * Builds each real log in its own directory. The bounded setup pool
     * exits before either pass starts. Both passes use identical committed
     * data in the same Group order and independent State owners.
     */
    private static Map<GroupId, LogStorage> committedBacklog(Path root, GroupId hot, int hotEntries,
                                                            int groups) throws Exception {
        Map<GroupId, LogStorage> logs = new LinkedHashMap<>();
        logs.put(hot, log(root, hot, hotEntries));
        var spec = new ExecutorSpec("isolation-fixture", 4, groups, ShutdownPolicy.DRAIN);
        try (var setup = BoundedExecutorFactory.INSTANCE.create(spec)) {
            var coldLogs = new LinkedHashMap<GroupId, Future<FileLogStorage>>();
            for (int index = 1; index < groups; index++) {
                GroupId cold = new GroupId("cold-" + index);
                coldLogs.put(cold, setup.executor().submit(() -> log(root, cold, 1)));
            }
            for (var cold : coldLogs.entrySet()) {
                logs.put(cold.getKey(), cold.getValue().get());
            }
        }
        return logs;
    }

    private static void verifyBacklog(Map<GroupId, LogStorage> logs, GroupId hot, int hotEntries)
            throws Exception {
        Map<GroupId, CommittedEntryApplier> appliers = new LinkedHashMap<>();
        AtomicInteger hotApplied = new AtomicInteger();
        AtomicInteger firstColdAt = new AtomicInteger(-1);
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch coldDone = new CountDownLatch(logs.size() - 1);
        appliers.put(hot, entry -> {
            if (entry.index() == 1) {
                entered.countDown();
                assertTrue(release.await(5, TimeUnit.SECONDS));
            }
            assertEquals(hotApplied.incrementAndGet(), entry.index());
        });
        for (GroupId cold : logs.keySet()) {
            if (cold.equals(hot)) {
                continue;
            }
            appliers.put(cold, entry -> {
                firstColdAt.compareAndSet(-1, hotApplied.get());
                assertEquals(1, entry.index());
                coldDone.countDown();
            });
        }
        try (var workers = Executors.newSingleThreadExecutor();
             var coordinator = new ApplyCoordinator(logs, appliers, 1, 8, 2)) {
            coordinator.start(workers);
            try {
                coordinator.request(hot);
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                logs.keySet().stream().filter(group -> !group.equals(hot))
                        .forEach(coordinator::request);
                release.countDown();
                assertTrue(coldDone.await(5, TimeUnit.SECONDS));
                assertTrue(firstColdAt.get() >= 1 && firstColdAt.get() <= 8,
                        "cold work must run after a bounded hot batch, not the entire backlog");
                awaitApplied(coordinator, hot, hotEntries);
                logs.forEach((group, log) -> assertEquals(log.commitIndex(),
                        coordinator.view(group).appliedIndex()));
                assertEquals(hotEntries, hotApplied.get());
            } finally {
                release.countDown();
            }
        }
    }

    @Test
    void blockedCallbackDelaysItsStripeButOtherStripeProgressesThenRecovers(@TempDir Path root)
            throws Exception {
        GroupId hot = new GroupId("hot");
        GroupId same = new GroupId("same-b");
        GroupId other = new GroupId("other");
        assertEquals(Math.floorMod(hot.hashCode(), 2), Math.floorMod(same.hashCode(), 2));
        assertNotEquals(Math.floorMod(hot.hashCode(), 2), Math.floorMod(other.hashCode(), 2));
        CountDownLatch entered = new CountDownLatch(1);
        CountDownLatch release = new CountDownLatch(1);
        CountDownLatch otherDone = new CountDownLatch(1);
        CountDownLatch sameDone = new CountDownLatch(1);
        Map<GroupId, LogStorage> logs = Map.of(hot, log(root, hot, 1),
                same, log(root, same, 1), other, log(root, other, 1));
        Map<GroupId, CommittedEntryApplier> appliers = Map.of(
                hot, entry -> { entered.countDown(); assertTrue(release.await(5, TimeUnit.SECONDS)); },
                same, entry -> sameDone.countDown(), other, entry -> otherDone.countDown());
        try (var workers = Executors.newFixedThreadPool(2);
             var coordinator = new ApplyCoordinator(logs, appliers, 2, 8, 2)) {
            coordinator.start(workers);
            try {
                coordinator.request(hot);
                assertTrue(entered.await(5, TimeUnit.SECONDS));
                coordinator.request(same);
                coordinator.request(other);
                assertTrue(otherDone.await(5, TimeUnit.SECONDS));
                assertEquals(1, sameDone.getCount(), "same stripe cannot preempt a callback");
                assertEquals(0, coordinator.view(same).appliedIndex());
                release.countDown();
                assertTrue(sameDone.await(5, TimeUnit.SECONDS));
                for (GroupId group : logs.keySet()) {
                    awaitApplied(coordinator, group, 1);
                }
            } finally {
                release.countDown();
            }
        }
    }

    private static FileLogStorage log(Path root, GroupId group, int entries) {
        FileLogStorage log = new FileLogStorage(root, new NodeId("node"), group);
        List<LogEntry> batch = new ArrayList<>();
        for (int index = 1; index <= entries; index++) {
            batch.add(new LogEntry(index, 1, new byte[] {1}));
        }
        log.append(batch);
        log.commit(entries);
        return log;
    }

    private static void awaitApplied(ApplyCoordinator coordinator, GroupId group, long index) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (coordinator.view(group).appliedIndex() < index && System.nanoTime() < deadline) {
            java.util.concurrent.locks.LockSupport.parkNanos(100_000);
        }
        assertEquals(index, coordinator.view(group).appliedIndex());
        assertEquals(ApplyStatus.RUNNING, coordinator.view(group).status());
    }
}
