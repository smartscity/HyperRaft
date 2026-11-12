package io.hyperraft.runtime.replica;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.observability.WriteTimeline.Stage;
import io.hyperraft.runtime.config.AppendSettings;
import io.hyperraft.storage.log.LogStorage;
import java.util.ArrayList;
import java.util.List;

/**
 * Immutable blocking work consumed by a Replica's ordered storage queue.
 *
 * <p>Commands contain no protocol continuation. Only adjacent, contiguous
 * appends in the same term can share one physical append call.
 */
sealed interface StorageWrite permits StorageWrite.Action, StorageWrite.Append, StorageWrite.Commit {
    void execute();

    default int entries() {
        return 0;
    }

    default long bytes() {
        return 0;
    }

    default StorageWrite merge(StorageWrite next, AppendSettings settings) {
        return null;
    }

    record Action(Runnable operation) implements StorageWrite {
        @Override
        public void execute() {
            operation.run();
        }
    }

    /**
     * Carries an owner-qualified current-term commit target to durable storage.
     *
     * <p>The protocol owner alone certifies the quorum. Execution independently
     * checks the locally durable index and its term before writing metadata;
     * accepted memory entries cannot satisfy either check. No protocol callback
     * runs here, and this phase does not coalesce pending commit targets.
     */
    record Commit(LogStorage log, long index, long term, ReplicaWriteTimeline timeline)
            implements StorageWrite {
        public Commit {
            java.util.Objects.requireNonNull(log, "log");
            java.util.Objects.requireNonNull(timeline, "timeline");
            if (index < 1 || term < 1) {
                throw new IllegalArgumentException("invalid commit target");
            }
        }

        @Override
        public void execute() {
            if (index > log.lastIndex() || log.term(index) != term) {
                throw new IllegalStateException("commit target is outside its durable term");
            }
            timeline.record(Stage.COMMIT_IO_BEGIN, index);
            log.commit(index);
            timeline.record(Stage.COMMIT_DURABLE, index);
        }
    }

    record Append(LogStorage log, ReplicaWriteTimeline timeline, List<LogEntry> batch)
            implements StorageWrite {
        public Append {
            batch = List.copyOf(batch);
            if (batch.isEmpty()) {
                throw new IllegalArgumentException("empty storage append");
            }
        }

        @Override
        public int entries() {
            return batch.size();
        }

        @Override
        public long bytes() {
            return batch.stream().mapToLong(entry -> entry.payloadLength() + 33L).sum();
        }

        @Override
        public StorageWrite merge(StorageWrite next, AppendSettings settings) {
            if (!(next instanceof Append other) || log != other.log || timeline != other.timeline
                    || entries() + other.entries() > settings.maxEntries()
                    || bytes() + other.bytes() > settings.maxBytes()
                    || batch.getLast().index() + 1 != other.batch.getFirst().index()
                    || batch.getLast().term() != other.batch.getFirst().term()) {
                return null;
            }
            var combined = new ArrayList<>(batch);
            combined.addAll(other.batch);
            return new Append(log, timeline, combined);
        }

        @Override
        public void execute() {
            if (batch.getFirst().index() != log.lastIndex() + 1) {
                throw new IllegalStateException("noncontiguous storage append");
            }
            timeline.record(Stage.IO_BEGIN, batch);
            log.append(batch);
            timeline.record(Stage.DURABLE, batch);
        }
    }
}
