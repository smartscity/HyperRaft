package io.hyperraft.storage.log;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Compacted boundary, matching suffix, conflict, and durable reopen rules. */
class SnapshotLogBoundaryTest {
    private static final NodeId NODE = new NodeId("node");
    private static final GroupId GROUP = new GroupId("group");

    @Test
    void compactionRetainsBoundaryTermAndCommittedTail(@TempDir Path root) {
        FileLogStorage log = new FileLogStorage(root, NODE, GROUP);
        log.append(List.of(entry(1, 1), entry(2, 1), entry(3, 2), entry(4, 2)));
        log.commit(3);
        assertThrows(IllegalArgumentException.class, () -> log.compactPrefix(4, 2));
        log.compactPrefix(3, 2);
        assertEquals(3, log.boundaryIndex());
        assertEquals(2, log.boundaryTerm());
        assertEquals(2, log.term(3));
        assertEquals(4, log.firstRetainedIndex());
        assertFalse(log.entry(3).isPresent());
        assertEquals(4, log.lastIndex());
        assertEquals(3, log.commitIndex());

        FileLogStorage reopened = new FileLogStorage(root, NODE, GROUP);
        assertEquals(3, reopened.boundaryIndex());
        assertEquals(2, reopened.term(3));
        assertEquals(2, reopened.entry(4).orElseThrow().term());
    }

    @Test
    void installRetainsMatchingSuffixAndDropsConflictingUncommittedSuffix(@TempDir Path root) {
        FileLogStorage matching = new FileLogStorage(root.resolve("matching"), NODE, GROUP);
        matching.append(List.of(entry(1, 1), entry(2, 2), entry(3, 2), entry(4, 3)));
        matching.commit(2);
        matching.installSnapshot(3, 2);
        assertEquals(4, matching.lastIndex());
        assertEquals(3, matching.boundaryIndex());
        assertEquals(3, matching.commitIndex());
        assertEquals(3, matching.entry(4).orElseThrow().term());

        FileLogStorage conflict = new FileLogStorage(root.resolve("conflict"), NODE, GROUP);
        conflict.append(List.of(entry(1, 1), entry(2, 2), entry(3, 2)));
        conflict.commit(2);
        conflict.installSnapshot(3, 3);
        assertEquals(3, conflict.lastIndex());
        assertEquals(3, conflict.boundaryTerm());
        assertFalse(conflict.entry(3).isPresent());
        assertEquals(3, conflict.commitIndex());
    }

    @Test
    void committedConflictCannotBeDiscarded(@TempDir Path root) {
        FileLogStorage log = new FileLogStorage(root, NODE, GROUP);
        log.append(List.of(entry(1, 1), entry(2, 1), entry(3, 2)));
        log.commit(3);
        assertThrows(IllegalStateException.class, () -> log.installSnapshot(2, 9));
        assertEquals(0, log.boundaryIndex());
        assertEquals(3, log.lastIndex());
    }

    @Test
    void committedBoundaryTermCannotBeReplacedByConflictingSnapshot(@TempDir Path root) {
        FileLogStorage log = new FileLogStorage(root, NODE, GROUP);
        log.append(entry(1, 1));
        log.commit(1);
        log.compactPrefix(1, 1);
        assertThrows(IllegalStateException.class, () -> log.installSnapshot(1, 2));
        assertEquals(1, log.boundaryTerm());
        assertEquals(1, log.commitIndex());
    }

    private static LogEntry entry(long index, long term) {
        return new LogEntry(index, term, new byte[] {(byte) index});
    }
}
