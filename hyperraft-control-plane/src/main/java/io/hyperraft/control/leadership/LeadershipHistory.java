package io.hyperraft.control.leadership;

import io.hyperraft.control.operation.OperationEvent;
import io.hyperraft.control.operation.OperationHistory;
import io.hyperraft.control.operation.OperationTimeline;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Owns bounded diagnostic timelines independently of forced governance evidence.
 *
 * <p>A restarted process explicitly marks its new timelines as incomplete.
 * Eviction follows the authoritative journal and never controls admission.
 */
final class LeadershipHistory {
    private final Map<UUID, OperationTimeline> timelines = new HashMap<>();

    synchronized void append(LeadershipTransferIntent record, boolean recovered) {
        UUID id = record.identity().operationId();
        boolean first = !timelines.containsKey(id);
        if (first && timelines.size() >= LeadershipTransferJournal.MAX_RECORDS) {
            throw new IllegalStateException("history exceeds journal bounds");
        }
        var timeline = timelines.computeIfAbsent(id, ignored -> new OperationTimeline(recovered));
        timeline.append(first ? recovered ? OperationEvent.Kind.RECOVERED : OperationEvent.Kind.SUBMITTED
                        : OperationEvent.Kind.STATE_CHANGED,
                LeadershipTransferView.from(record, record.released() ? null : id).operation(),
                record.identity().groupId(), null);
    }

    synchronized void retain(Set<UUID> ids) {
        timelines.keySet().retainAll(ids);
    }

    synchronized OperationHistory get(UUID id) {
        return timelines.get(id).snapshot();
    }
}
