package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ReplicaScheduleTest {
    @Test
    void duplicateSignalsAndSignalDuringTurnRetainOneFairTicket(@TempDir Path root) throws Exception {
        try (var fixture = new ReplicaDispatchFixture(root)) {
            var wake = new AtomicInteger();
            var schedule = new ReplicaSchedule(wake::incrementAndGet);
            var first = schedule.add(fixture.add(false));
            var second = schedule.add(fixture.add(false));
            first.run();
            first.run();
            assertSame(first, schedule.claim(10));
            first.run();
            schedule.finish(first, false, 500, true);
            assertSame(second, schedule.claim(10), "a signaled running Group returns to the tail");
            schedule.finish(second, false, Long.MAX_VALUE, true);
            assertSame(first, schedule.claim(10), "the signal wins over an old computed deadline");
            schedule.finish(first, false, 500, true);
            assertNull(schedule.claim(499));
            assertEquals(500, schedule.nextDeadlineNanos(100));
            assertSame(first, schedule.claim(500));
            assertEquals(3, wake.get());
        }
    }

    @Test
    void indexedTimersUpdateRemoveAndDetachWithoutStaleIdentities(@TempDir Path root) throws Exception {
        try (var fixture = new ReplicaDispatchFixture(root)) {
            var schedule = new ReplicaSchedule(() -> {});
            var one = schedule.add(fixture.add(false));
            var two = schedule.add(fixture.add(false));
            var three = schedule.add(fixture.add(false));
            for (int due : new int[] {300, 100, 200}) {
                var claimed = schedule.claim(0);
                schedule.finish(claimed, false, due, true);
            }
            assertEquals(100, schedule.nextDeadlineNanos(0));
            two.run();
            assertSame(two, schedule.claim(0));
            schedule.finish(two, false, 400, true);
            assertEquals(200, schedule.nextDeadlineNanos(0));
            schedule.remove(three.replica());
            three.run();
            assertEquals(300, schedule.nextDeadlineNanos(0));
            assertSame(one, schedule.claim(300));
            schedule.remove(one.replica());
            schedule.finish(one, true, 301, true);
            assertNull(schedule.claim(399), "detached running work cannot revive its identity");
            assertSame(two, schedule.claim(400));
            schedule.close();
            two.run();
            schedule.finish(two, true, 0, true);
            assertNull(schedule.claim(Long.MAX_VALUE));
            assertEquals(Long.MAX_VALUE, schedule.nextDeadlineNanos(0));
        }
    }

    @Test
    void wakeCallbackRunsOutsideScheduleMonitor(@TempDir Path root) throws Exception {
        try (var fixture = new ReplicaDispatchFixture(root)) {
            ReplicaSchedule[] reference = new ReplicaSchedule[1];
            reference[0] = new ReplicaSchedule(() -> assertFalse(Thread.holdsLock(reference[0])));
            var ticket = reference[0].add(fixture.add(false));
            ticket.run();
            assertSame(ticket, reference[0].claim(0));
        }
    }
}
