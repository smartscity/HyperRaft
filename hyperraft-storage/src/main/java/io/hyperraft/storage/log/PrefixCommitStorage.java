package io.hyperraft.storage.log;

import io.hyperraft.core.log.LogEntry;
import java.util.List;
import java.util.function.LongSupplier;

/**
 * Optional capability to publish an already eligible commit with a later append.
 *
 * <p>The Replica owner qualifies the old durable prefix using the usual term,
 * membership and quorum rules. Other {@link LogStorage} adapters may continue
 * to persist appends and commits separately.
 *
 * <p>During monotonic append and commit mutations, reads of the published
 * last index, commit index and durable prefix terms must remain memory-only
 * and independent of the worker's mutation lock. This permits the dispatcher
 * to reserve the next batch while the durable tail's commit is in progress.
 */
public interface PrefixCommitStorage extends LogStorage {
    /**
     * Forces a nonempty batch and samples the commit index once, immediately
     * before publishing both bounds in a single durable metadata image.
     *
     * <p>The supplier runs on the storage worker under the mutation lock. It
     * must read only the nonblocking, operation-local qualification published
     * by the Replica owner. It must never call back into storage or the protocol.
     * The result is bounded by the commit and last indices before this append.
     * Later advances require another commit decision on the Replica owner.
     *
     * <p>A failed mutation requires recovery. Callers cannot use a failed
     * operation to acknowledge the batch or signal Apply.
     */
    void appendWithCommit(List<LogEntry> entries, LongSupplier eligibleCommit);

    /**
     * Samples a qualified old prefix once at the layout's publication point.
     *
     * <p>A journal writing records and bounds as one durable unit can sample
     * before that unit is forced. Other implementations keep the after-force
     * semantics of {@link #appendWithCommit}. The caller must recheck advances
     * on the owner after completion. The new entries cannot qualify themselves.
     */
    default void appendAtPublication(List<LogEntry> entries, LongSupplier eligibleCommit) {
        appendWithCommit(entries, eligibleCommit);
    }
}
