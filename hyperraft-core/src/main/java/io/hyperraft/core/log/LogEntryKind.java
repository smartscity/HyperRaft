package io.hyperraft.core.log;

/**
 * DATA is an application Command; NO_OP establishes a Leader's current term.
 */
public enum LogEntryKind {
    DATA,
    NO_OP
}
