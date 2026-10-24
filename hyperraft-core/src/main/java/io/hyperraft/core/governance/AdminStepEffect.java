package io.hyperraft.core.governance;

import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.MembershipDigest;
import io.hyperraft.core.membership.model.StableMembership;
import java.util.Objects;

/**
 * Retained completion attribution, separate from current state or future invalidation.
 */
public sealed interface AdminStepEffect {
    /**
     * Exact Stable configuration completed by the associated membership step.
     */
    record Membership(GroupMembershipConfig members, long configurationLogIndex,
                      String membershipDigest) implements AdminStepEffect {
        public Membership {
            Objects.requireNonNull(members, "members");
            CanonicalGovernanceEncoding.requireDigest(membershipDigest);
            if (members.participants().size() > 256
                    || !MembershipDigest.of(new GroupMembership(new StableMembership(members),
                    configurationLogIndex)).equals(membershipDigest)) {
                throw new IllegalArgumentException("invalid completed membership effect");
            }
            members.participants().forEach(node -> CanonicalGovernanceEncoding.identity(node.value()));
        }

        public static Membership of(GroupMembership membership) {
            if (!(membership.configuration() instanceof StableMembership stable)) {
                throw new IllegalArgumentException("completed membership must be Stable");
            }
            return new Membership(stable.members(), membership.configurationLogIndex(), MembershipDigest.of(membership));
        }
    }

    /**
     * Durable hosting attribution after normal recovery or completed cleanup.
     */
    record Hosting(HostingVersion version, HostingState state, HostingMutation mutation)
            implements AdminStepEffect {
        public Hosting {
            Objects.requireNonNull(version, "version");
            Objects.requireNonNull(state, "state");
            Objects.requireNonNull(mutation, "mutation");
            if (mutation.publishedRevision() != version.catalogRevision()
                    || mutation.effect() == HostingMutation.Effect.TOMBSTONED
                    || state != (mutation.effect() == HostingMutation.Effect.HOSTED
                    ? HostingState.HOSTED : HostingState.CLEANED)) {
                throw new IllegalArgumentException("hosting effect has not completed");
            }
        }
    }
}
