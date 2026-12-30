package io.hyperraft.runtime.replica;

import io.hyperraft.core.protocol.Replication;
import io.hyperraft.runtime.config.ReplicationWindowSettings;
import java.util.LinkedHashMap;

/**
 * Owner-confined bounded contiguous requests for one peer and leadership epoch.
 *
 * <p>Sent progress is independent of confirmed match progress. Requests retain
 * immutable payloads and correlation IDs until acknowledgement, conflict,
 * snapshot or epoch invalidation. No retries allocate an additional flight.
 */
final class PeerReplicationWindow {
    private static final int BATCH_BYTES = 48 * 1024;
    private final ReplicationWindowSettings limits;
    private final LinkedHashMap<Long, LeaderReplicationSession.Request> requests = new LinkedHashMap<>();
    private long bytes;
    private long lastAdmissionDeadline;

    PeerReplicationWindow(ReplicationWindowSettings limits) {
        this.limits = limits;
    }

    boolean canSend() {
        return probeOnly() || requests.size() < limits.maxRequests()
                && bytes + BATCH_BYTES <= limits.maxBytes();
    }

    boolean ready(long now) {
        return canSend() || requests.values().stream().anyMatch(request -> now >= request.deadline());
    }

    long nextIndex(long confirmedNext) {
        return requests.isEmpty() ? confirmedNext
                : Math.max(confirmedNext, requests.lastEntry().getValue().sentThrough() + 1);
    }

    void track(LeaderReplicationSession.Request request) {
        if (probeOnly()) {
            clear();
        }
        long size = size(request.replication());
        if (requests.size() >= limits.maxRequests() || bytes + size > limits.maxBytes()
                || requests.containsKey(request.id())) {
            throw new IllegalStateException("replication window capacity or duplicate identity");
        }
        if (!requests.isEmpty()) {
            var last = requests.lastEntry().getValue();
            if (request.previous() != last.sentThrough() || request.replication().entries().isEmpty()) {
                throw new IllegalStateException("replication window must be contiguous data");
            }
        }
        requests.put(request.id(), request);
        bytes += size;
        lastAdmissionDeadline = request.deadline();
    }

    LeaderReplicationSession.Request get(long id) {
        return requests.get(id);
    }

    /**
     * Requires the exact tracked predecessor, including across a timeout
     * renewal. An equal payload from another attempt cannot extend this window.
     */
    boolean endsWith(Replication request) {
        return !requests.isEmpty() && requests.lastEntry().getValue().replication() == request;
    }

    /**
     * The sole remaining data flight must still be the newest admission.
     * Renewing its timeout cannot renew the refill opportunity. A transport
     * completion is a hint for scheduling only.
     */
    boolean awaitingPeer(long term, long now, long timeout, long budget) {
        if (requests.size() != 1 || budget <= 0) {
            return false;
        }
        var request = requests.firstEntry().getValue();
        long age = now - (lastAdmissionDeadline - timeout);
        return age >= 0 && age < budget && request.deadline() == lastAdmissionDeadline
                && request.replication().term() == term && request.offered()
                && HotRefill.full(request.replication());
    }

    boolean carries(long tail) {
        if (requests.isEmpty()) {
            return false;
        }
        var last = requests.lastEntry().getValue();
        return !last.replication().entries().isEmpty() && last.sentThrough() == tail;
    }

    /**
     * Requires a contiguous series of successful local offers. A later
     * request alone cannot repair a failed or still queued predecessor.
     */
    boolean offeredThrough(long term, long tail) {
        for (var request : requests.values()) {
            if (request.replication().term() != term || !request.offered()
                    || request.replication().entries().isEmpty()) {
                return false;
            }
            // A queued successor must neither invalidate this exact prefix
            // nor certify it on behalf of a failed or retired predecessor.
            if (request.sentThrough() >= tail) {
                return request.sentThrough() == tail;
            }
        }
        return false;
    }

    LeaderReplicationSession.Request retry(long now, long timeout) {
        for (var entry : requests.entrySet()) {
            var request = entry.getValue();
            if (now >= request.deadline()) {
                var renewed = new LeaderReplicationSession.Request(request.id(), request.replication(), now + timeout);
                entry.setValue(renewed);
                return renewed;
            }
        }
        return null;
    }

    void retireThrough(long index) {
        var iterator = requests.values().iterator();
        while (iterator.hasNext()) {
            var request = iterator.next();
            // The tracked flights are strictly contiguous. A later ACK
            // can retire several flights but never cross an uncovered one.
            if (request.sentThrough() > index) {
                break;
            }
            bytes -= size(request.replication());
            iterator.remove();
        }
    }

    boolean isEmpty() {
        return requests.isEmpty();
    }

    private boolean probeOnly() {
        return requests.size() == 1 && requests.firstEntry().getValue().replication().entries().isEmpty();
    }

    void clear() {
        requests.clear();
        bytes = 0;
    }

    private static long size(Replication request) {
        long total = 0;
        for (var entry : request.entries()) {
            total += entry.payloadLength() + 21L;
        }
        return total;
    }
}
