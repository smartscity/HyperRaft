package io.hyperraft.storage.log;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.zip.CRC32;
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

    @Test
    void noOpKindSurvivesDurableReopen(@TempDir Path root) {
        NodeId node = new NodeId("node-1");
        GroupId group = new GroupId("group-a");
        FileLogStorage log = new FileLogStorage(root, node, group);
        log.append(new LogEntry(1, 2, LogEntryKind.NO_OP, new byte[0]));
        log.commit(1);

        FileLogStorage reopened = new FileLogStorage(root, node, group);
        assertEquals(LogEntryKind.NO_OP, reopened.entry(1).orElseThrow().kind());
        assertEquals(1, reopened.commitIndex());
    }

    @Test
    void versionOneEntriesLoadAsDataAndUpgradeOnAppend(@TempDir Path root)
            throws Exception {
        NodeId node = new NodeId("node-1");
        GroupId group = new GroupId("group-a");
        Path file = root.resolve(component(node.value())).resolve(component(group.value()))
                .resolve("log.data");
        Files.createDirectories(file.getParent());
        ByteBuffer old = ByteBuffer.allocate(45).order(ByteOrder.BIG_ENDIAN);
        old.putInt(0x48524c47).putInt(1).putLong(1).putInt(1);
        old.putLong(1).putLong(3).putInt(1).put((byte) 7);
        CRC32 checksum = new CRC32();
        checksum.update(old.array(), 0, old.position());
        old.putInt((int) checksum.getValue());
        Files.write(file, old.array());

        FileLogStorage loaded = new FileLogStorage(root, node, group);
        assertEquals(LogEntryKind.DATA, loaded.entry(1).orElseThrow().kind());
        assertEquals(1, loaded.commitIndex());
        loaded.append(new LogEntry(2, 4, LogEntryKind.NO_OP, new byte[0]));
        FileLogStorage upgraded = new FileLogStorage(root, node, group);
        assertEquals(LogEntryKind.DATA, upgraded.entry(1).orElseThrow().kind());
        assertEquals(LogEntryKind.NO_OP, upgraded.entry(2).orElseThrow().kind());
    }

    private static String component(String value) {
        return Base64.getUrlEncoder().withoutPadding()
                .encodeToString(value.getBytes(StandardCharsets.UTF_8));
    }
}
