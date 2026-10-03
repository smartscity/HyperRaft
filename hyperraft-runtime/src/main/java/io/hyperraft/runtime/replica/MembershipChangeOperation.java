package io.hyperraft.runtime.replica;

import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.runtime.membership.MembershipView;
import java.util.concurrent.CompletableFuture;

/**
 * One transient Leader operation; the effective membership remains in the Raft log.
 *
 * <p>The operation records a fixed catch-up barrier and the durable entry whose
 * commit is awaited at each stage. Losing this object on failover cannot alter
 * the configuration reconstructed from log and Snapshot.
 */
final class MembershipChangeOperation {
    private sealed interface Stage permits Validating, LearnerCommit, CatchingUp,
            JointCommit, StableCommit {
        boolean advance(MembershipChangeOperation operation, MembershipChangeFlow flow);

        MembershipView.Phase phase();

        long requiredIndex();
    }

    private record Validating() implements Stage {
        @Override
        public MembershipView.Phase phase() {
            return MembershipView.Phase.VALIDATING;
        }

        @Override
        public long requiredIndex() {
            return 0;
        }

        @Override
        public boolean advance(MembershipChangeOperation operation, MembershipChangeFlow flow) {
            return false;
        }
    }

    private record LearnerCommit(long index) implements Stage {
        @Override
        public MembershipView.Phase phase() {
            return MembershipView.Phase.LEARNER_COMMIT;
        }

        @Override
        public long requiredIndex() {
            return index;
        }

        @Override
        public boolean advance(MembershipChangeOperation operation, MembershipChangeFlow flow) {
            if (flow.committedIndex() < index) {
                return false;
            }
            operation.catchUp(flow.lastIndex());
            flow.replicate();
            return true;
        }
    }

    private record CatchingUp(long barrier) implements Stage {
        @Override
        public MembershipView.Phase phase() {
            return MembershipView.Phase.CATCHING_UP;
        }

        @Override
        public long requiredIndex() {
            return barrier;
        }

        @Override
        public boolean advance(MembershipChangeOperation operation, MembershipChangeFlow flow) {
            if (!flow.caughtUp(operation.target, barrier)) {
                return false;
            }
            flow.appendJoint(operation);
            return true;
        }
    }

    private record JointCommit(long index) implements Stage {
        @Override
        public MembershipView.Phase phase() {
            return MembershipView.Phase.JOINT_COMMIT;
        }

        @Override
        public long requiredIndex() {
            return index;
        }

        @Override
        public boolean advance(MembershipChangeOperation operation, MembershipChangeFlow flow) {
            if (flow.committedIndex() < index) {
                return false;
            }
            flow.appendStable(operation);
            return true;
        }
    }

    private record StableCommit(long index) implements Stage {
        @Override
        public MembershipView.Phase phase() {
            return MembershipView.Phase.STABLE_COMMIT;
        }

        @Override
        public long requiredIndex() {
            return index;
        }

        @Override
        public boolean advance(MembershipChangeOperation operation, MembershipChangeFlow flow) {
            if (flow.committedIndex() < index) {
                return false;
            }
            flow.complete(operation);
            return true;
        }
    }

    private final ReplicaInbox.MembershipAction action;
    private final NodeId target;
    private final NodeId source;
    private final boolean retainSourceAsLearner;
    private final GroupMembershipConfig desired;
    private final CompletableFuture<GroupMembership> result;
    private volatile Stage stage;

    MembershipChangeOperation(ReplicaInbox.Change request, GroupMembershipConfig desired) {
        this.action = request.action();
        this.target = request.target();
        this.source = request.source();
        this.retainSourceAsLearner = request.retainSourceAsLearner();
        this.desired = desired;
        this.result = request.result();
        this.stage = new Validating();
    }

    private MembershipChangeOperation(GroupMembershipConfig desired) {
        this.action = null;
        this.target = null;
        this.source = null;
        this.retainSourceAsLearner = false;
        this.desired = desired;
        this.result = new CompletableFuture<>();
        this.stage = new Validating();
    }

    static MembershipChangeOperation reconcile(GroupMembershipConfig desired, long jointIndex) {
        MembershipChangeOperation operation = new MembershipChangeOperation(desired);
        operation.awaitJoint(jointIndex);
        return operation;
    }

    boolean sameRequest(ReplicaInbox.Change request) {
        return action != null && action == request.action() && target.equals(request.target())
                && java.util.Objects.equals(source, request.source())
                && retainSourceAsLearner == request.retainSourceAsLearner();
    }

    CompletableFuture<GroupMembership> result() {
        return result;
    }

    MembershipView.Operation view(long matchIndex) {
        Stage observed = stage;
        return new MembershipView.Operation(observed.phase(), target,
                observed.requiredIndex(), matchIndex);
    }

    NodeId target() {
        return target;
    }

    GroupMembershipConfig desired() {
        return desired;
    }

    boolean advance(MembershipChangeFlow flow) {
        return stage.advance(this, flow);
    }

    void awaitLearner(long index) {
        stage = new LearnerCommit(index);
    }

    void catchUp(long barrierIndex) {
        stage = new CatchingUp(barrierIndex);
    }

    void awaitJoint(long index) {
        stage = new JointCommit(index);
    }

    void awaitStable(long index) {
        stage = new StableCommit(index);
    }
}
