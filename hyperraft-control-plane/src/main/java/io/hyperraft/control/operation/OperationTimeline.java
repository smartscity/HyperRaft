package io.hyperraft.control.operation;

import io.hyperraft.control.rebalance.RebalanceStatus;
import io.hyperraft.core.identity.GroupId;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Owns bounded diagnostic history under the containing operation's monitor.
 *
 * <p>The first event and the most recent 127 events are retained. Sequence gaps
 * and the discarded count make truncation explicit. History is not persisted;
 * recovered admission receipts start a visibly incomplete timeline.
 */
public final class OperationTimeline {
    static final int CAPACITY = 128;
    private final List<OperationEvent> events = new ArrayList<>();
    private final boolean recovered;
    private long sequence;
    private long discarded;

    public OperationTimeline(boolean recovered) {
        this.recovered = recovered;
    }

    public synchronized void append(OperationEvent.Kind kind, OperationView view,
                GroupId groupId, RebalanceStatus.Phase phase) {
        Instant at = view.updatedAt();
        if (!events.isEmpty() && at.isBefore(events.getLast().at())) {
            at = events.getLast().at();
        }
        OperationEvent event = new OperationEvent(++sequence, at, kind,
                view.status(), groupId, phase, view.failureCode(), view.groupsTotal(),
                view.groupsCompleted(), view.groupsBlocked());
        if (events.size() == CAPACITY) {
            events.remove(1);
            discarded++;
        }
        events.add(event);
    }

    synchronized boolean samePhase(GroupId groupId, RebalanceStatus.Phase phase) {
        if (events.isEmpty()) {
            return false;
        }
        OperationEvent last = events.getLast();
        return last.kind() == OperationEvent.Kind.REBALANCE_PHASE
                && groupId.equals(last.groupId()) && phase == last.phase();
    }

    public synchronized OperationHistory snapshot() {
        return new OperationHistory(List.copyOf(events), discarded, recovered);
    }
}
