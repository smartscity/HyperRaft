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
 * Refresh runs on the Replica owner after an accepted log mutation becomes
 * durable. Snapshot capture may ask for the configuration at an applied index.
 * No volatile membership-change operation is needed for recovery.
 */
public final class MembershipLog {
    private final LogStorage log;
    private final ConfigurationCodec codec = new ConfigurationCodec();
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
        GroupMembership result = baseline;
        for (long position = Math.max(log.firstRetainedIndex(), baselineIndex + 1);
                position <= index; position++) {
            LogEntry entry = log.entry(position).orElseThrow(
                    () -> new IllegalStateException("missing configuration scan entry"));
            if (entry.kind() == LogEntryKind.CONFIGURATION) {
                MembershipConfiguration next = codec.decode(entry.payload());
                validateTransition(result.configuration(), next);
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
