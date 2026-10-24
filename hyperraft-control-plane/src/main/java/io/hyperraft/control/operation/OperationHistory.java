package io.hyperraft.control.operation;

import java.util.List;

/**
 * Bounded retained event history and explicit loss/recovery metadata.
 */
public record OperationHistory(List<OperationEvent> events, long discardedEvents,
                               boolean recovered) {
    public OperationHistory {
        events = List.copyOf(events);
        if (events.size() > OperationTimeline.CAPACITY || discardedEvents < 0) {
            throw new IllegalArgumentException("invalid history bounds");
        }
    }
}
