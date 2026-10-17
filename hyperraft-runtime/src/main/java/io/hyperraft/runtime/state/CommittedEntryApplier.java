package io.hyperraft.runtime.state;

import io.hyperraft.core.log.LogEntry;

/**
 * Internal MVP boundary for ordered committed entries; not a business
 * StateMachine API.
 */
@FunctionalInterface
public interface CommittedEntryApplier {
    void apply(LogEntry entry) throws Exception;

    /**
     * Optional local result delivery; untyped appliers have no business result.
     */
    default void apply(LogEntry entry, WriteApplication waiting) throws Exception {
        apply(entry);
    }
}
