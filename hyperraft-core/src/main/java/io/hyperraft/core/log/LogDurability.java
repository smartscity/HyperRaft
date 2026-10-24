package io.hyperraft.core.log;

/**
 * Describes what a completed log append promises about stable storage.
 */
public enum LogDurability {
    SYNC_CONFIRMED,
    NON_SYNC,
    UNKNOWN
}
