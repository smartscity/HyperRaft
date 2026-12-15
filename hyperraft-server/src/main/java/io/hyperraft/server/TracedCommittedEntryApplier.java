package io.hyperraft.server;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.observability.ServerObservability;
import io.hyperraft.observability.WriteTimeline;
import io.hyperraft.runtime.state.CommittedEntryApplier;
import io.hyperraft.runtime.state.WriteApplication;

/**
 * Emits optional apply-completion trace points without retaining protocol state.
 */
record TracedCommittedEntryApplier(CommittedEntryApplier delegate, String node, String group)
        implements CommittedEntryApplier {
    /**
     * Applies the same decorator order to initial and dynamically attached Groups.
     */
    static CommittedEntryApplier observe(CommittedEntryApplier delegate, NodeId node, GroupId group,
                                         ServerObservability observability) {
        var traced = new TracedCommittedEntryApplier(delegate, node.value(), group.value());
        return observability.enabled()
                ? new ObservedCommittedEntryApplier(traced, observability.state()) : traced;
    }

    @Override
    public void apply(LogEntry entry) throws Exception {
        apply(entry, null);
    }

    @Override
    public void apply(LogEntry entry, WriteApplication waiting) throws Exception {
        try (var span = io.hyperraft.observability.DiagnosticSpan.start(
                "APPLY_EXECUTE", node, group, 0, entry.index())) {
            delegate.apply(entry, waiting);
        }
        WriteTimeline.record(node, group, WriteTimeline.Stage.APPLIED, entry.index(),
                entry.index(), 0, entry.payloadLength(), 0);
    }
}
