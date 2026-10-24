package io.hyperraft.runtime.membership;

import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.JointMembership;
import io.hyperraft.core.membership.model.MembershipConfiguration;
import io.hyperraft.core.membership.model.StableMembership;
import io.hyperraft.storage.log.ConfigurationCodec;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.storage.snapshot.SnapshotDescriptor;
import io.hyperraft.storage.snapshot.SnapshotStorage;
import java.util.Objects;

/**
 * Owns the effective configuration derived from one Group's durable Raft log.
 *
 * <p>The bootstrap value is used only before persisted membership exists.
 * Refresh runs in the Replica's serialized storage operation after an accepted
 * log mutation becomes durable. Baseline mutation and checkpoint queries are
 * synchronized with local capture; protocol readers use the immutable volatile view.
 * No volatile membership-change operation is needed for recovery.
 */
public final class MembershipLog {
    private final LogStorage log;
    private GroupMembership baseline;
    private long baselineIndex;
    private volatile GroupMembership effective;

    /**
     * Recovers the verified Snapshot baseline and every retained configuration
     * entry after business replay has reconciled the Snapshot/log boundary.
     */
    public static MembershipLog recover(LogStorage log, SnapshotStorage snapshots,
                                        GroupMembership bootstrap) {
        SnapshotDescriptor snapshot = snapshots == null ? null : snapshots.latest().orElse(null);
        GroupMembership baseline = snapshot != null && snapshot.membership() != null
                ? snapshot.membership() : bootstrap;
        long index = snapshot == null ? log.boundaryIndex()
                : snapshot.snapshot().lastIncludedIndex();
        return new MembershipLog(log, baseline, index);
    }

    public MembershipLog(LogStorage log, GroupMembership baseline) {
        this(log, baseline, log.boundaryIndex());
    }

    public MembershipLog(LogStorage log, GroupMembership baseline, long baselineIndex) {
        this.log = Objects.requireNonNull(log, "log");
        this.baseline = Objects.requireNonNull(baseline, "baseline");
        if (baselineIndex < log.boundaryIndex()
                || baselineIndex > log.lastIndex()
                || baseline.configurationLogIndex() > baselineIndex) {
            throw new IllegalArgumentException("invalid membership baseline");
        }
        this.baselineIndex = baselineIndex;
        refresh();
    }

    /**
     * Returns the configuration governing the next Raft protocol decision.
     */
    public GroupMembership current() {
        return effective;
    }

    /**
     * Rebuilds after a durable append, suffix replacement, or truncation.
     *
     * <p>On corruption or an illegal transition the caller must fail the
     * Replica; silently reverting to bootstrap could create two majorities.
     */
    public synchronized GroupMembership refresh() {
        GroupMembership reconstructed = at(log.lastIndex());
        effective = reconstructed;
        return reconstructed;
    }

    /**
     * Returns the membership that was effective at a complete applied index.
     */
    public synchronized GroupMembership at(long index) {
        if (index < baselineIndex || index > log.lastIndex()
                || baselineIndex < log.boundaryIndex()) {
            throw new IllegalStateException("membership boundary outside retained log");
        }
        return reconstruct(log, baseline,
                Math.max(log.firstRetainedIndex(), baselineIndex + 1), index);
    }

    /**
     * Validates a matching checkpoint against still-retained configuration evidence.
     *
     * <p>Startup calls this before Snapshot reconciliation can compact that evidence.
     * A different or unknown local history cannot disprove a remote checkpoint.
     * Call on the startup or shared storage worker, never the protocol hot path.
     */
    public static void validateRetainedSnapshot(LogStorage log, SnapshotDescriptor snapshot) {
        long index = snapshot.snapshot().lastIncludedIndex();
        if (!matches(log, snapshot)) {
            return;
        }
        GroupMembership retained = reconstruct(log, null, log.firstRetainedIndex(), index);
        if (retained != null && !retained.equals(snapshot.membership())) {
            throw new IllegalStateException("Snapshot membership conflicts with retained configuration");
        }
        if (retained == null && snapshot.membership() != null
                && snapshot.membership().configurationLogIndex() >= log.firstRetainedIndex()) {
            throw new IllegalStateException("Snapshot configuration index is not a configuration entry");
        }
    }

    /**
     * Checks an incoming checkpoint against the full known local membership baseline.
     *
     * <p>The install storage worker calls this before publishing the generation.
     * A legacy checkpoint is allowed only when no configuration has yet taken effect
     * at that matching position. Unknown or conflicting uncommitted history is left
     * to the existing Snapshot/log reconciliation rules.
     */
    public synchronized void validateSnapshot(SnapshotDescriptor snapshot) {
        long index = snapshot.snapshot().lastIncludedIndex();
        if (index < baselineIndex || !matches(log, snapshot)) {
            return;
        }
        GroupMembership expected = at(index);
        if (snapshot.membership() == null ? expected.configurationLogIndex() != 0
                : !expected.equals(snapshot.membership())) {
            throw new IllegalStateException("Snapshot membership conflicts with local checkpoint");
        }
    }

    private static boolean matches(LogStorage log, SnapshotDescriptor snapshot) {
        long index = snapshot.snapshot().lastIncludedIndex();
        return index >= log.boundaryIndex() && index <= log.lastIndex()
                && log.term(index) == snapshot.snapshot().lastIncludedTerm();
    }

    private static GroupMembership reconstruct(LogStorage log, GroupMembership baseline,
                                               long first, long index) {
        GroupMembership result = baseline;
        ConfigurationCodec codec = new ConfigurationCodec();
        for (long position = first; position <= index; position++) {
            LogEntry entry = log.entry(position).orElseThrow(
                    () -> new IllegalStateException("missing configuration scan entry"));
            if (entry.kind() == LogEntryKind.CONFIGURATION) {
                MembershipConfiguration next = codec.decode(entry.payload());
                if (result != null) {
                    validateTransition(result.configuration(), next);
                }
                result = new GroupMembership(next, position);
            }
        }
        return result;
    }

    /**
     * Advances the compaction baseline after a verified Snapshot is published.
     *
     * <p>The caller supplies the exact configuration at the Snapshot boundary.
     * This retains the configuration when its log entry is compacted away.
     */
    public synchronized void snapshotBaseline(GroupMembership membership, long snapshotIndex) {
        Objects.requireNonNull(membership, "membership");
        if (membership.configurationLogIndex() > snapshotIndex
                || snapshotIndex < log.boundaryIndex()
                || !at(snapshotIndex).equals(membership)) {
            throw new IllegalArgumentException("Snapshot membership conflicts with log");
        }
        baseline = membership;
        baselineIndex = snapshotIndex;
    }

    /**
     * Uses an installed Snapshot as the verified base for the retained suffix.
     */
    public synchronized void installedBaseline(GroupMembership membership, long snapshotIndex) {
        Objects.requireNonNull(membership, "membership");
        if (snapshotIndex != log.boundaryIndex()
                || membership.configurationLogIndex() > snapshotIndex) {
            throw new IllegalArgumentException("installed Snapshot membership boundary mismatch");
        }
        baseline = membership;
        baselineIndex = snapshotIndex;
        refresh();
    }

    private static void validateTransition(MembershipConfiguration before,
                                           MembershipConfiguration after) {
        if (before instanceof StableMembership stable
                && after instanceof StableMembership next) {
            if (!stable.members().voters().equals(next.members().voters())) {
                throw new IllegalStateException("voter change skipped Joint configuration");
            }
            return;
        }
        if (before instanceof StableMembership stable
                && after instanceof JointMembership joint) {
            if (!stable.members().equals(joint.previous())) {
                throw new IllegalStateException("Joint previous configuration mismatch");
            }
            return;
        }
        if (before instanceof JointMembership joint
                && after instanceof StableMembership stable) {
            if (!joint.next().equals(stable.members())) {
                throw new IllegalStateException("Joint final configuration mismatch");
            }
            return;
        }
        throw new IllegalStateException("multiple Joint configurations in one transition");
    }
}
