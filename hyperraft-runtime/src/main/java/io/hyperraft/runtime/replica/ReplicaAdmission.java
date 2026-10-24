package io.hyperraft.runtime.replica;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.runtime.membership.MembershipLog;
import io.hyperraft.storage.log.LogStorage;

/**
 * Derives a joining Replica's voting eligibility from durable, committed membership.
 *
 * <p>The hosting owner persists the immutable admission floor before construction.
 * The Replica dispatcher reads this policy; no timer or volatile completion flag
 * can promote a historical Voter while its new lifetime is still catching up.
 */
final class ReplicaAdmission {
    private final NodeId local;
    private final long afterConfigurationIndex;
    private final MembershipLog membership;
    private final LogStorage log;

    ReplicaAdmission(NodeId local, long afterConfigurationIndex, MembershipLog membership, LogStorage log) {
        if (afterConfigurationIndex < -1) {
            throw new IllegalArgumentException("invalid admission floor");
        }
        this.local = local;
        this.afterConfigurationIndex = afterConfigurationIndex;
        this.membership = membership;
        this.log = log;
    }

    /**
     * Requires a committed admission newer than the configuration observed at Ensure.
     */
    boolean admitted() {
        if (afterConfigurationIndex < 0) {
            return true;
        }
        long committed = log.commitIndex();
        if (committed <= afterConfigurationIndex) {
            return false;
        }
        var current = membership.current();
        var confirmed = current.configurationLogIndex() <= committed ? current : membership.at(committed);
        return confirmed.configurationLogIndex() > afterConfigurationIndex
                && confirmed.configuration().participants().contains(local);
    }
}
