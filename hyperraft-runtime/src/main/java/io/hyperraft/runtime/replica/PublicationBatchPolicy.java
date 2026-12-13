package io.hyperraft.runtime.replica;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.protocol.Replication;
import java.util.List;

/**
 * Eligibility for sharing a physical publication across two data requests.
 * Both peers retain the ordinary per-RPC bounds. Probes, older terms, and
 * configuration entries always use the single-request path.
 */
final class PublicationBatchPolicy {
    private PublicationBatchPolicy() {}

    static boolean accepts(Replication request) {
        return request.prevLogTerm() <= request.term()
                && accepts(request.entries(), request.term(), request.prevLogIndex());
    }

    static boolean accepts(List<LogEntry> entries, long term, long previous) {
        if (entries.isEmpty() || entries.size() > 32) {
            return false;
        }
        int bytes = 0;
        for (var entry : entries) {
            if (entry.kind() != LogEntryKind.DATA || entry.term() != term
                    || entry.index() != ++previous || entry.payloadLength() > 32 * 1024) {
                return false;
            }
            bytes += entry.payloadLength() + 33;
        }
        return bytes <= 48 * 1024;
    }
}
