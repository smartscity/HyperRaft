package io.hyperraft.runtime.replica;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.observability.metric.AppendBytesObservation;
import io.hyperraft.runtime.failure.RuntimeFailure;
import java.util.ArrayList;
import java.util.List;

/**
 * Owns the receipt-to-entry binding and retained byte credit for one bounded append.
 *
 * <p>Only the Replica dispatcher binds and completes receipts. After storage admission
 * the worker releases the credit on I/O exit, even if the owner stops meanwhile.
 */
record LeaderAppendBatch(List<ReplicaInbox.Append> requests, List<LogEntry> entries, Runnable release) {

    /**
     * Reserves indices relative to a durable or immutable submitted prefix.
     * The latter cannot be offered to peers until the preceding worker succeeds.
     */
    static LeaderAppendBatch reserve(List<ReplicaInbox.Append> requests, long previousIndex,
                                     long term, AppendBytesObservation bytes) {
        List<LogEntry> entries = new ArrayList<>(requests.size());
        long next = previousIndex;
        long retained = 0;
        for (var request : requests) {
            LogEntry entry = new LogEntry(++next, term, request.payload());
            entries.add(entry);
            retained += entry.payloadLength() + 33L;
            if (request.application() != null) {
                request.application().bind(entry);
            }
        }
        return new LeaderAppendBatch(requests, List.copyOf(entries), bytes.pending(retained));
    }

    /**
     * Completes only local durable receipts. Client success still requires committed Apply.
     */
    void complete() {
        for (int i = 0; i < requests.size(); i++) {
            requests.get(i).result().complete(entries.get(i));
        }
    }

    /**
     * A sent reservation can survive on remote replicas even after local shutdown.
     */
    void fail(Throwable failure) {
        Throwable outcome = failure instanceof RuntimeFailure
                ? new IllegalStateException("replicated append outcome is unknown", failure) : failure;
        requests.forEach(request -> request.result().completeExceptionally(outcome));
    }
}
