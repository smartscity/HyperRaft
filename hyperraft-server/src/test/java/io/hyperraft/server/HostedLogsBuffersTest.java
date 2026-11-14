package io.hyperraft.server;

import static org.junit.jupiter.api.Assertions.*;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.storage.log.FileLogStorage;
import io.hyperraft.storage.log.FileLogStorageOptions;
import io.hyperraft.storage.log.LogIoObserver;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HostedLogsBuffersTest {
    @Test
    void groupsShareTheNodeBudgetAndRetiringOneDoesNotCloseIt(@TempDir Path root) {
        try (var logs = new HostedLogs(4)) {
            var buffers = logs.writeBuffers();
            assertSame(buffers, logs.writeBuffers());
            var options = new FileLogStorageOptions(65536, LogIoObserver.DISABLED, buffers);
            var firstGroup = new GroupId("first");
            var secondGroup = new GroupId("second");
            var first = new FileLogStorage(root, new NodeId("node"), firstGroup, options);
            var second = new FileLogStorage(root, new NodeId("node"), secondGroup, options);
            logs.retain(firstGroup, first);
            logs.retain(secondGroup, second);
            first.append(new LogEntry(1, 1, new byte[] {1}));
            logs.release(firstGroup);
            assertThrows(IllegalStateException.class, () -> first.append(new LogEntry(2, 1, new byte[] {2})));
            second.append(new LogEntry(1, 1, new byte[] {3}));
            second.commit(1);
            try (var one = buffers.acquire(); var two = buffers.acquire();
                    var three = buffers.acquire(); var four = buffers.acquire()) {
                assertNotSame(one.buffer(), two.buffer());
                assertNotSame(three.buffer(), four.buffer());
            }
        }
    }

    @Test
    void prematureNodeCloseDoesNotRetireLogsOrPoisonThePool(@TempDir Path root) {
        var logs = new HostedLogs(1);
        var buffers = logs.writeBuffers();
        var group = new GroupId("group");
        var log = new FileLogStorage(root, new NodeId("node"), group,
                new FileLogStorageOptions(65536, LogIoObserver.DISABLED, buffers));
        logs.retain(group, log);
        try (var held = buffers.acquire()) {
            assertThrows(IllegalStateException.class, logs::close);
            assertEquals(1, logs.view().size());
            log.append(new LogEntry(1, 1, new byte[] {1}));
            assertNotNull(held.buffer());
        } finally {
            logs.close();
        }
        logs.close();
        assertThrows(IllegalStateException.class, buffers::acquire);
        assertThrows(IllegalStateException.class, logs::writeBuffers);
        assertThrows(IllegalStateException.class, () -> log.append(new LogEntry(2, 1, new byte[] {1})));
    }
}
