package io.hyperraft.replication.follower;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.storage.log.LogStorage;

import java.util.List;
import java.util.Objects;

/**
 * Validates a follower append without performing disk I/O on the Replica
 * dispatcher.
 */
public final class FollowerReplication {
    public Decision inspect(LogStorage log, Replication request) {
        Objects.requireNonNull(log, "log");
        Objects.requireNonNull(request, "request");
        long lastIndex = log.lastIndex();
        if (request.prevLogIndex() < log.boundaryIndex()) {
            return Decision.reject(log.firstRetainedIndex());
        }
        if (request.prevLogIndex() > lastIndex) {
            return Decision.reject(lastIndex + 1);
        }
        long conflict = conflictingPrefix(log, request);
        if (conflict > 0) {
            return Decision.reject(conflict);
        }
        List<LogEntry> incoming = request.entries();
        long matched = request.prevLogIndex() + incoming.size();
        long priorCommit = log.commitIndex();
        long newCommit = Math.max(priorCommit, Math.min(request.leaderCommit(), matched));
        if (request.prevLogIndex() == lastIndex) {
            // Prefix term and snapshot boundary already matched. The immutable
            // RPC is contiguous, so there is no retained suffix to inspect.
            return new Decision(true, matched, 0, lastIndex, incoming, newCommit);
        }
        int firstDifferent = firstDifference(log, incoming);
        long keepIndex =
                firstDifferent == incoming.size()
                        ? lastIndex
                        : request.prevLogIndex() + firstDifferent;
        if (keepIndex < priorCommit) {
            return Decision.reject(priorCommit + 1);
        }
        List<LogEntry> replacement =
                firstDifferent == incoming.size()
                        ? List.of()
                        : incoming.subList(firstDifferent, incoming.size());
        return new Decision(true, matched, 0, keepIndex, replacement, newCommit);
    }

    private long conflictingPrefix(LogStorage log, Replication request) {
        long index = request.prevLogIndex();
        if (index == 0 || log.term(index) == request.prevLogTerm()) {
            return 0;
        }
        long term = log.term(index);
        while (index > log.firstRetainedIndex() && log.term(index - 1) == term) {
            index--;
        }
        return index;
    }

    private int firstDifference(LogStorage log, List<LogEntry> incoming) {
        for (int offset = 0; offset < incoming.size(); offset++) {
            LogEntry existing = log.entry(incoming.get(offset).index()).orElse(null);
            if (existing == null || !existing.equals(incoming.get(offset))) {
                return offset;
            }
        }
        return incoming.size();
    }

    public record Decision(
            boolean accepted,
            long matchIndex,
            long conflictIndex,
            long keepIndex,
            List<LogEntry> replacement,
            long commitIndex) {
        public Decision {
            replacement = List.copyOf(replacement);
        }

        private static Decision reject(long conflictIndex) {
            return new Decision(false, 0, conflictIndex, 0, List.of(), 0);
        }
    }
}
