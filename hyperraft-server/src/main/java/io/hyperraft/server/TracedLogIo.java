package io.hyperraft.server;

import io.hyperraft.observability.DiagnosticSpan;
import io.hyperraft.storage.log.LogIoObserver;

/**
 * Adapts existing physical I/O callbacks to opt-in JFR spans with log identity.
 *
 * <p>The storage port isolates observer failures and owns all force ordering.
 * This adapter has no mutable protocol state or recording lifecycle.
 */
record TracedLogIo(LogIoObserver delegate, String node, String group) implements LogIoObserver {
    static LogIoObserver wrap(LogIoObserver observer, String node, String group) {
        return Boolean.getBoolean("hyperraft.diagnostics")
                ? new TracedLogIo(observer, node, group) : observer;
    }

    @Override
    public void forced(ForceTarget target, long durationNanos) {
        DiagnosticSpan.completed("FORCE_" + target.name(), node, group, durationNanos);
        delegate.forced(target, durationNanos);
    }

    @Override
    public void forced(long durationNanos) {
        DiagnosticSpan.completed("FORCE", node, group, durationNanos);
        delegate.forced(durationNanos);
    }

    @Override
    public void wrote(long bytes) {
        delegate.wrote(bytes);
    }

    @Override
    public void created() {
        delegate.created();
    }

    @Override
    public void rotated() {
        delegate.rotated();
    }

    @Override
    public void truncated(long bytes) {
        delegate.truncated(bytes);
    }
}
