package io.hyperraft.control.group;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.StableMembership;
import io.hyperraft.transport.rpc.AdminCommand;
import java.util.Objects;

/**
 * Tests one requested Membership outcome against the effective Stable state.
 *
 * <p>This is a read-only success predicate. Joint Consensus transitions
 * remain wholly with the existing Membership subsystem.
 */
final class MembershipGoal {
    private MembershipGoal() {}

    static boolean satisfied(GroupView view,
                             AdminCommand.ChangeMembership request) {
        Objects.requireNonNull(view, "view");
        Objects.requireNonNull(request, "request");
        if (!(view.membership().configuration() instanceof StableMembership stable)
                || view.commitIndex() < view.membership().configurationLogIndex()) {
            return false;
        }
        GroupMembershipConfig members = stable.members();
        NodeId target = request.target();
        return switch (request.action()) {
            case ADD_LEARNER -> members.learners().contains(target);
            case REMOVE_LEARNER -> !members.learners().contains(target)
                    && !members.voters().contains(target);
            case PROMOTE_LEARNER, ADD_VOTER -> members.voters().contains(target)
                    && !members.learners().contains(target);
            case REMOVE_VOTER -> !members.voters().contains(target)
                    && !members.learners().contains(target);
            case REPLACE_VOTER -> members.voters().contains(target)
                    && !members.voters().contains(request.source())
                    && (request.retainSourceAsLearner()
                            ? members.learners().contains(request.source())
                            : !members.learners().contains(request.source()));
        };
    }
}
