package io.hyperraft.runtime.replica;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.runtime.config.AppendSettings;
import io.hyperraft.storage.log.LogStorage;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;

/**
 * Owns the bounded accepted prefix used only by the current Leader's replication.
 *
 * <p>The protocol owner retains immutable entries until it collects their durable
 * completion. This view never changes storage, election or commit progress. RPC
 * windows independently retain their bounded payloads after this view retires.
 */
final class AcceptedLeaderLog {
    private final TreeMap<Long, LogEntry> entries = new TreeMap<>();
    private AppendSettings limits = AppendSettings.defaults();
    private long term = -1;
    private long bytes;

    void configure(AppendSettings settings) {
        if (!entries.isEmpty()) {
            throw new IllegalStateException("accepted log settings changed during leadership");
        }
        limits = settings;
    }

    void accept(long currentTerm, long durableIndex, List<LogEntry> batch) {
        if (term != currentTerm) {
            if (!entries.isEmpty()) {
                throw new IllegalStateException("accepted log crossed a leadership epoch");
            }
            term = currentTerm;
        }
        long expected = entries.isEmpty() ? durableIndex + 1 : entries.lastKey() + 1;
        long additionalBytes = 0;
        for (LogEntry entry : batch) {
            if (entry.index() != expected++ || entry.term() != currentTerm) {
                throw new IllegalStateException("accepted log must be contiguous in its epoch");
            }
            additionalBytes += entry.payloadLength() + 33L;
        }
        if (entries.size() + batch.size() > limits.capacity()
                || bytes + additionalBytes > limits.queuedBytes()) {
            throw new IllegalStateException("accepted log exceeds retained storage credits");
        }
        for (LogEntry entry : batch) {
            entries.put(entry.index(), entry);
        }
        bytes += additionalBytes;
    }

    /**
     * Retires only the append range whose completion is being collected by its owner.
     */
    void durable(long through) {
        var iterator = entries.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            if (entry.getKey() > through) {
                break;
            }
            bytes -= entry.getValue().payloadLength() + 33L;
            iterator.remove();
        }
    }

    long lastIndex(long durableIndex) {
        return entries.isEmpty() ? durableIndex : Math.max(durableIndex, entries.lastKey());
    }

    /**
     * Captures an accepted batch and its exact prefix without reading disk payloads.
     *
     * <p>A missing prefix falls back to the existing durable/cold-read paths. The
     * owner cannot concurrently change term, install a snapshot or truncate logs.
     */
    Replication next(NodeId leader, long currentTerm, long committed, long nextIndex,
                     LogStorage durable) {
        if (currentTerm != term || !entries.containsKey(nextIndex)) {
            return null;
        }
        long previous = nextIndex - 1;
        LogEntry prefix = entries.get(previous);
        if (prefix == null && previous > durable.lastIndex()) {
            return null;
        }
        long previousTerm = prefix == null ? durable.term(previous) : prefix.term();
        var batch = new ArrayList<LogEntry>();
        long batchBytes = 0;
        long expected = nextIndex;
        for (LogEntry entry : entries.tailMap(nextIndex, true).values()) {
            long size = entry.payloadLength() + 33L;
            if (entry.index() != expected || batch.size() == limits.maxEntries()
                    || (!batch.isEmpty() && batchBytes + size > limits.maxBytes())) {
                break;
            }
            batch.add(entry);
            batchBytes += size;
            expected++;
        }
        return new Replication(currentTerm, leader, previous, previousTerm, committed, batch);
    }

    void clear() {
        entries.clear();
        bytes = 0;
        term = -1;
    }
}
