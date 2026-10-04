package io.hyperraft.control.operation;

/**
 * Receives credential-free mutation audit facts independently of operation state.
 */
@FunctionalInterface
public interface ControlAuditSink {
    void record(ControlAuditEvent event);
}
