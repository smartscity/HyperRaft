package io.hyperraft.core.governance;

import io.hyperraft.core.leadership.ReplicaIncarnation;
import java.util.Objects;

/**
 * Exact owner versions checked at both preparation and final action admission.
 *
 * <p>Term belongs to a membership step, while catalog epoch/revision belongs to
 * a Node hosting step. A higher Raft term cannot substitute for a hosting version.
 */
public sealed interface AdminStepVersions {
    /**
     * Fixes one committed Stable configuration and a newly prepared receiver lifetime.
     *
     * <p>The receiver incarnation is required for additions or promotions, and
     * absent for removal of a possibly unavailable member.
     */
    record Membership(long term, long configurationLogIndex, String membershipDigest,
                      ReplicaIncarnation targetIncarnation) implements AdminStepVersions {
        public Membership {
            if (term < 1 || configurationLogIndex < 0) {
                throw new IllegalArgumentException("invalid membership version");
            }
            CanonicalGovernanceEncoding.requireDigest(membershipDigest);
        }
    }

    /**
     * Fixes the whole Node catalog and this Group's local hosting state.
     */
    record Hosting(HostingVersion version, HostingState state) implements AdminStepVersions {
        public Hosting {
            Objects.requireNonNull(version, "version");
            Objects.requireNonNull(state, "state");
        }
    }
}
