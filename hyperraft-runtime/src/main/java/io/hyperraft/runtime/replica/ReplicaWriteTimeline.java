package io.hyperraft.runtime.replica;

import io.hyperraft.observability.WriteTimeline;
import io.hyperraft.core.log.LogEntry;
import java.util.List;

/**
 * Prebound replica identity for non-authoritative write trace points.
 */
record ReplicaWriteTimeline(String node, String group) {
    void record(WriteTimeline.Stage stage, List<LogEntry> entries) {
        if (WriteTimeline.enabled() && !entries.isEmpty()) {
            WriteTimeline.record(node, group, stage, entries.getFirst().index(),
                    entries.getLast().index(), entries.size(),
                    entries.stream().mapToLong(LogEntry::payloadLength).sum(), 0);
        }
    }

    void record(WriteTimeline.Stage stage, long index) {
        WriteTimeline.record(node, group, stage, index, index, 0, 0, 0);
    }
}
