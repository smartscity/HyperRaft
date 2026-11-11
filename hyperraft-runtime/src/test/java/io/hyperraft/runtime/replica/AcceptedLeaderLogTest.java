package io.hyperraft.runtime.replica;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.runtime.config.AppendSettings;
import io.hyperraft.storage.log.FileLogStorage;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Specifies accepted-prefix replication independently of durable publication.
 */
class AcceptedLeaderLogTest {
    private static final NodeId LOCAL = new NodeId("local");

    @Test
    void capturesUndurablePrefixAndRetiresOnlyCollectedRange(@TempDir Path root) {
        var durable = new FileLogStorage(root, LOCAL, new GroupId("accepted"));
        var accepted = new AcceptedLeaderLog();
        var first = new LogEntry(1, 3, new byte[] {1});
        var second = new LogEntry(2, 3, new byte[] {2});
        accepted.accept(3, 0, List.of(first));
        accepted.accept(3, 0, List.of(second));
        var next = accepted.next(LOCAL, 3, 0, 2, durable);
        assertEquals(1, next.prevLogIndex());
        assertEquals(3, next.prevLogTerm());
        assertEquals(List.of(second), next.entries());
        assertEquals(0, durable.lastIndex());
        assertEquals(0, durable.commitIndex());
        durable.append(List.of(first, second));
        assertNotNull(accepted.next(LOCAL, 3, 0, 1, durable),
                "worker publication alone does not retire owner-held entries");
        accepted.durable(1);
        assertNull(accepted.next(LOCAL, 3, 0, 1, durable));
        assertEquals(3, accepted.next(LOCAL, 3, 0, 2, durable).prevLogTerm());
        accepted.durable(2);
        assertNull(accepted.next(LOCAL, 3, 0, 2, durable));
        assertEquals(List.of(second), next.entries(), "an in-flight immutable request survives retirement");
    }

    @Test
    void admissionBoundsAndEpochLossDoNotCreateDurableProgress(@TempDir Path root) {
        var durable = new FileLogStorage(root, LOCAL, new GroupId("bounds"));
        var accepted = new AcceptedLeaderLog();
        accepted.configure(new AppendSettings(2, 49152, 2, 49152, Duration.ZERO));
        accepted.accept(1, 0, List.of(new LogEntry(1, 1, new byte[] {1}),
                new LogEntry(2, 1, new byte[] {2})));
        assertThrows(IllegalStateException.class,
                () -> accepted.accept(1, 0, List.of(new LogEntry(3, 1, new byte[] {3}))));
        assertThrows(IllegalStateException.class,
                () -> accepted.accept(2, 0, List.of(new LogEntry(1, 2, new byte[] {3}))));
        assertNull(accepted.next(LOCAL, 2, 0, 1, durable));
        assertEquals(0, durable.lastIndex());
        accepted.clear();
        assertNull(accepted.next(LOCAL, 1, 0, 1, durable));
        accepted.accept(2, 0, List.of(new LogEntry(1, 2, new byte[] {4})));
        assertEquals(2, accepted.next(LOCAL, 2, 0, 1, durable).term());
    }

    @Test
    void byteLimitIncludesRecordEnvelope(@TempDir Path root) {
        var accepted = new AcceptedLeaderLog();
        accepted.configure(new AppendSettings(4, 32801, 4, 32801, Duration.ZERO));
        accepted.accept(1, 0, List.of(new LogEntry(1, 1, new byte[32768])));
        assertThrows(IllegalStateException.class,
                () -> accepted.accept(1, 0, List.of(new LogEntry(2, 1, new byte[1]))));
    }
}
