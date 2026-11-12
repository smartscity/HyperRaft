package io.hyperraft.runtime.replica;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.observability.WriteTimeline.Stage;
import io.hyperraft.runtime.config.AppendSettings;
import io.hyperraft.storage.log.LogStorage;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Immutable blocking work consumed by a Replica's ordered storage queue.
 *
 * <p>Commands contain no protocol continuation. Only adjacent compatible typed
 * work shares a publication; exclusive or opaque actions never merge. Merge
 * selection performs no storage access while the queue monitor is held.
 */
sealed interface StorageWrite permits StorageWrite.Action, StorageWrite.Append,
        StorageWrite.Commit, StorageWrite.CommitBatch, StorageWrite.AppendCommit {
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
     * <p>Only the protocol owner certifies quorum. The worker checks the locally
     * durable index and its indexed term; accepted memory never satisfies either
     * check. The immutable target remains unchanged after execution starts.
     */
    record Commit(LogStorage log, long index, long term, ReplicaWriteTimeline timeline)
            implements StorageWrite {
        public Commit {
            Objects.requireNonNull(log, "log");
            Objects.requireNonNull(timeline, "timeline");
            if (index < 1 || term < 1) {
                throw new IllegalArgumentException("invalid commit target");
            }
        }

        /**
         * Checks a later immutable target without consulting storage.
         */
        boolean followedBy(Commit next) {
            return log == next.log && timeline == next.timeline && term == next.term && index < next.index;
        }

        /**
         * Requires an append entirely after this commit target and in its term.
         */
        boolean supports(Append append) {
            if (log != append.log || timeline != append.timeline || index >= append.batch.getFirst().index()) {
                return false;
            }
            for (LogEntry entry : append.batch) {
                if (entry.term() != term) {
                    return false;
                }
            }
            return true;
        }

        /**
         * Validates against the prefix captured before any new append is written.
         */
        void validateDurable(long durableLast) {
            if (index > durableLast || log.term(index) != term) {
                throw new IllegalStateException("commit target is outside its durable term");
            }
        }

        @Override
        public StorageWrite merge(StorageWrite next, AppendSettings settings) {
            if (next instanceof Commit other && followedBy(other)) {
                return new CommitBatch(List.of(this, other));
            }
            if (next instanceof Append append && supports(append)) {
                return new AppendCommit(append, new CommitBatch(List.of(this)));
            }
            return null;
        }

        @Override
        public void execute() {
            timeline.record(Stage.COMMIT_IO_BEGIN, index);
            validateDurable(log.lastIndex());
            log.commit(index);
            timeline.record(Stage.COMMIT_DURABLE, index);
        }
    }

    /**
     * Owns a bounded immutable set of increasing targets sharing one publication.
     *
     * <p>Original queue tickets remain independent; this command only combines
     * their physical write. Every target retains its own begin/durable markers.
     */
    record CommitBatch(List<Commit> targets) implements StorageWrite {
        public CommitBatch {
            targets = List.copyOf(targets);
            if (targets.isEmpty() || targets.size() > CommitProgress.CAPACITY) {
                throw new IllegalArgumentException("commit batch outside receipt bound");
            }
            for (int index = 1; index < targets.size(); index++) {
                if (!targets.get(index - 1).followedBy(targets.get(index))) {
                    throw new IllegalArgumentException("incompatible commit targets");
                }
            }
        }

        Commit maximum() {
            return targets.getLast();
        }

        void record(Stage stage) {
            for (Commit target : targets) {
                target.timeline.record(stage, target.index);
            }
        }

        void validateDurable(long durableLast) {
            for (Commit target : targets) {
                target.validateDurable(durableLast);
            }
        }

        @Override
        public StorageWrite merge(StorageWrite next, AppendSettings settings) {
            if (next instanceof Commit commit && targets.size() < CommitProgress.CAPACITY
                    && maximum().followedBy(commit)) {
                var combined = new ArrayList<>(targets);
                combined.add(commit);
                return new CommitBatch(combined);
            }
            if (next instanceof Append append && maximum().supports(append)) {
                return new AppendCommit(append, this);
            }
            return null;
        }

        @Override
        public void execute() {
            record(Stage.COMMIT_IO_BEGIN);
            Commit maximum = maximum();
            validateDurable(maximum.log.lastIndex());
            maximum.log.commit(maximum.index);
            record(Stage.COMMIT_DURABLE);
        }
    }

    record Append(LogStorage log, ReplicaWriteTimeline timeline, List<LogEntry> batch)
            implements StorageWrite {
        public Append {
            Objects.requireNonNull(log, "log");
            Objects.requireNonNull(timeline, "timeline");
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
            long bytes = 0;
            for (LogEntry entry : batch) {
                bytes += entry.payloadLength() + 33L;
            }
            return bytes;
        }

        @Override
        public StorageWrite merge(StorageWrite next, AppendSettings settings) {
            if (next instanceof Commit commit && commit.supports(this)) {
                return new AppendCommit(this, new CommitBatch(List.of(commit)));
            }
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

    /**
     * Publishes compatible appends and an already durable commit prefix together.
     *
     * <p>The existing replaceSuffix operation is used only with its keep index
     * equal to the current durable tail, so truncation is a no-op. Data force
     * still precedes metadata publication. A newly appended entry can never be
     * used as this transaction's commit target.
     */
    record AppendCommit(Append append, CommitBatch commits) implements StorageWrite {
        public AppendCommit {
            Objects.requireNonNull(append, "append");
            Objects.requireNonNull(commits, "commits");
            if (!commits.maximum().supports(append)) {
                throw new IllegalArgumentException("append cannot publish this commit prefix");
            }
        }

        @Override
        public int entries() {
            return append.entries();
        }

        @Override
        public long bytes() {
            return append.bytes();
        }

        @Override
        public StorageWrite merge(StorageWrite next, AppendSettings settings) {
            if (next instanceof Append) {
                StorageWrite combined = append.merge(next, settings);
                if (combined instanceof Append combinedAppend && commits.maximum().supports(combinedAppend)) {
                    return new AppendCommit(combinedAppend, commits);
                }
            }
            if (next instanceof Commit commit && commit.supports(append)) {
                StorageWrite combined = commits.merge(next, settings);
                if (combined instanceof CommitBatch combinedCommits) {
                    return new AppendCommit(append, combinedCommits);
                }
            }
            return null;
        }

        @Override
        public void execute() {
            commits.record(Stage.COMMIT_IO_BEGIN);
            long durableLast = append.log.lastIndex();
            commits.validateDurable(durableLast);
            if (append.batch.getFirst().index() != durableLast + 1) {
                throw new IllegalStateException("combined append would replace an existing suffix");
            }
            append.timeline.record(Stage.IO_BEGIN, append.batch);
            append.log.replaceSuffix(durableLast, append.batch, commits.maximum().index);
            append.timeline.record(Stage.DURABLE, append.batch);
            commits.record(Stage.COMMIT_DURABLE);
        }
    }
}
