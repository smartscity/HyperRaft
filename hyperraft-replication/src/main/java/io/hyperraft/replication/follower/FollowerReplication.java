package io.hyperraft.replication.follower;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.protocol.Replication;
import io.hyperraft.storage.log.LogStorage;
import java.util.List;
import java.util.Objects;

/** Validates a follower append without performing disk I/O on the Replica dispatcher. */
public final class FollowerReplication {
    public Decision inspect(LogStorage log, Replication request) {
        Objects.requireNonNull(log, "log");
        Objects.requireNonNull(request, "request");
        long lastIndex = log.lastIndex();
        if (request.prevLogIndex() > lastIndex) {
            return Decision.reject(lastIndex + 1);
        }
        if (request.prevLogIndex() > 0 && log.entry(request.prevLogIndex())
                .orElseThrow().term() != request.prevLogTerm()) {
            long first = request.prevLogIndex();
            long conflictingTerm = log.entry(first).orElseThrow().term();
            while (first > 1 && log.entry(first - 1).orElseThrow().term() == conflictingTerm) {
                first--;
            }
            return Decision.reject(first);
        }
        List<LogEntry> incoming = request.entries();
        int firstDifferent = incoming.size();
        for (int offset = 0; offset < incoming.size(); offset++) {
            LogEntry existing = log.entry(incoming.get(offset).index()).orElse(null);
            if (existing == null || !existing.equals(incoming.get(offset))) {
                firstDifferent = offset;
                break;
            }
        }
        long keepIndex = firstDifferent == incoming.size() ? lastIndex
                : request.prevLogIndex() + firstDifferent;
        if (keepIndex < log.commitIndex()) {
            return Decision.reject(log.commitIndex() + 1);
        }
        List<LogEntry> replacement = firstDifferent == incoming.size()
                ? List.of() : incoming.subList(firstDifferent, incoming.size());
        long matched = request.prevLogIndex() + incoming.size();
        long newCommit = Math.max(log.commitIndex(),
                Math.min(request.leaderCommit(), matched));
        return new Decision(true, matched, 0, keepIndex, replacement, newCommit);
    }

    public record Decision(boolean accepted, long matchIndex, long conflictIndex,
                           long keepIndex, List<LogEntry> replacement,
                           long commitIndex) {
        public Decision {
            replacement = List.copyOf(replacement);
        }

        private static Decision reject(long conflictIndex) {
            return new Decision(false, 0, conflictIndex, 0, List.of(), 0);
        }
    }
}
