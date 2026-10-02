package io.hyperraft.storage.log;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FileLogStorageTest {
    @Test
    void durableReopenKeepsGroupsSeparateAndRefusesCommittedTruncation(@TempDir Path root) {
        NodeId node = new NodeId("node-1");
        GroupId a = new GroupId("group-a");
        GroupId b = new GroupId("group-b");
        FileLogStorage logA = new FileLogStorage(root, node, a);
        FileLogStorage logB = new FileLogStorage(root, node, b);
        logA.append(List.of(new LogEntry(1, 1, new byte[] {1}),
                new LogEntry(2, 1, new byte[] {2})));
        logA.commit(1);
        logB.append(new LogEntry(1, 2, new byte[] {3}));
        assertThrows(IllegalArgumentException.class, () -> logA.truncateSuffix(0));
        logA.truncateSuffix(1);
        logA.append(new LogEntry(2, 3, new byte[] {4}));

        FileLogStorage reopenedA = new FileLogStorage(root, node, a);
        FileLogStorage reopenedB = new FileLogStorage(root, node, b);
        assertEquals(1, reopenedA.commitIndex());
        assertEquals(new LogEntry(2, 3, new byte[] {4}),
                reopenedA.entry(2).orElseThrow());
        assertEquals(0, reopenedB.commitIndex());
        assertEquals(new LogEntry(1, 2, new byte[] {3}),
                reopenedB.entry(1).orElseThrow());
    }
}
