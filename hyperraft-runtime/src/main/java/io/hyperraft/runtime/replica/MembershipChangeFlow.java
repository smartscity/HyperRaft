package io.hyperraft.runtime.replica;

import io.hyperraft.consensus.leadership.ReplicaRole;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.log.LogEntry;
import io.hyperraft.core.log.LogEntryKind;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.JointMembership;
import io.hyperraft.core.membership.model.MembershipConfiguration;
import io.hyperraft.core.membership.model.StableMembership;
import io.hyperraft.runtime.failure.RuntimeFailure;
import io.hyperraft.runtime.failure.RuntimeFailure.Reason;
import io.hyperraft.runtime.membership.MembershipLog;
import io.hyperraft.runtime.membership.MembershipView;
import io.hyperraft.runtime.replica.election.ReplicaElection;
import io.hyperraft.storage.log.ConfigurationCodec;
import io.hyperraft.observability.metric.MembershipObservation;
import java.util.HashSet;
import java.util.Set;

/**
 * Advances one Leader-owned membership operation through durable Raft entries.
 *
 * <p>This owner keeps only transient operation progress. The effective rule is
 * always read from {@link MembershipLog}. A new Leader can reconcile an
 * unfinished Joint entry without recovering this object's former state.
 */
final class MembershipChangeFlow {
    private final ReplicaElection election;
    private final ReplicaStorage storage;
    private final ReplicaTopology topology;
    private final MembershipLog membership;
    private final LeaderReplicationFlow replication;
    private final LeaderReplicationSession session;
    private final RoleTransitionFlow transitions;
    private final ConfigurationCodec codec = new ConfigurationCodec();
    private final MembershipObservation observation;
    private volatile MembershipChangeOperation active;
    private MembershipObservation.JointTimer jointTimer;

    MembershipChangeFlow(ReplicaElection election, ReplicaStorage storage,
                         ReplicaTopology topology, MembershipLog membership,
                         LeaderReplicationFlow replication, LeaderReplicationSession session,
                         RoleTransitionFlow transitions) {
        this(election, storage, topology, membership, replication, session,
                transitions, MembershipObservation.disabled());
    }

    MembershipChangeFlow(ReplicaElection election, ReplicaStorage storage,
                         ReplicaTopology topology, MembershipLog membership,
                         LeaderReplicationFlow replication, LeaderReplicationSession session,
                         RoleTransitionFlow transitions,
                         MembershipObservation observation) {
        this.election = election;
        this.storage = storage;
        this.topology = topology;
        this.membership = membership;
        this.replication = replication;
        this.session = session;
        this.transitions = transitions;
        this.observation = observation;
    }

    enum Submission { REJECTED, NO_CHANGE, ACCEPTED }

    Submission change(ReplicaInbox.Change request) {
        if (election.role() != ReplicaRole.LEADER
                || !membership.current().isVoter(topology.nodeId())) {
            reject(request, Reason.NOT_LEADER);
            return Submission.REJECTED;
        }
        if (active != null) {
            if (active.sameRequest(request)) {
                active.result().whenComplete((result, failure) -> {
                    if (failure == null) {
                        request.result().complete(result);
                    } else {
                        request.result().completeExceptionally(failure);
                    }
                });
                return Submission.ACCEPTED;
            } else {
                reject(request, Reason.MEMBERSHIP_CHANGE_IN_PROGRESS);
            }
            return Submission.REJECTED;
        }
        if (membership.current().configurationLogIndex() > storage.log().commitIndex()) {
            reject(request, Reason.MEMBERSHIP_CHANGE_IN_PROGRESS);
            return Submission.REJECTED;
        }
        if (!(membership.current().configuration() instanceof StableMembership stable)) {
            reject(request, Reason.MEMBERSHIP_CHANGE_IN_PROGRESS);
            return Submission.REJECTED;
        }
        GroupMembershipConfig desired;
        try {
            desired = desired(stable.members(), request);
        } catch (RuntimeFailure failure) {
            observation.changeFailed();
            request.result().completeExceptionally(failure);
            return Submission.REJECTED;
        }
        if (desired.equals(stable.members())) {
            request.result().complete(membership.current());
            return Submission.NO_CHANGE;
        }
        active = new MembershipChangeOperation(request, desired);
        if ((request.action() == ReplicaInbox.MembershipAction.ADD_VOTER
                || request.action() == ReplicaInbox.MembershipAction.REPLACE_VOTER)
                && !stable.members().learners().contains(request.target())) {
            Set<NodeId> learners = new HashSet<>(stable.members().learners());
            learners.add(request.target());
            append(new StableMembership(new GroupMembershipConfig(stable.members().voters(),
                    learners)), active::awaitLearner);
        } else if (stable.members().voters().equals(desired.voters())) {
            append(new StableMembership(desired), active::awaitStable);
        } else if (request.action() == ReplicaInbox.MembershipAction.PROMOTE_LEARNER
                || request.action() == ReplicaInbox.MembershipAction.ADD_VOTER
                || request.action() == ReplicaInbox.MembershipAction.REPLACE_VOTER) {
            active.catchUp(storage.log().lastIndex());
            replication.sendAll();
        } else {
            appendJoint(active);
        }
        return Submission.ACCEPTED;
    }

    /**
     * Moves an operation only when its preceding entry is committed or the
     * fixed catch-up barrier is replicated to the candidate voter.
     *
     * <p>An inherited Joint first requires a committed entry from this Leader's
     * term under the Joint rule before its final Stable entry can be appended.
     */
    boolean tick() {
        if (election.role() != ReplicaRole.LEADER) {
            if (active != null) {
                observation.changeFailed();
                active.result().completeExceptionally(
                        new RuntimeFailure(Reason.LEADERSHIP_CHANGED));
                active = null;
                jointTimer = null;
            }
            return false;
        }
        if (storage.busy()) {
            return false;
        }
        if (active == null && membership.current().configuration()
                instanceof JointMembership joint) {
            if (storage.log().term(storage.log().commitIndex()) != election.currentTerm()) {
                return false;
            }
            active = MembershipChangeOperation.reconcile(joint.next(),
                    membership.current().configurationLogIndex());
            jointTimer = observation.jointStarted();
        }
        if (active == null) {
            return false;
        }
        return active.advance(this);
    }

    long committedIndex() {
        return storage.log().commitIndex();
    }

    /**
     * Returns whether Leadership Transfer can begin outside a configuration change.
     */
    boolean canTransferLeadership() {
        GroupMembership actual = membership.current();
        return active == null && actual.configuration() instanceof StableMembership
                && actual.configurationLogIndex() <= storage.log().commitIndex();
    }

    /**
     * Publishes an immutable observation without mutating protocol state.
     */
    MembershipView view() {
        MembershipChangeOperation observed = active;
        if (observed == null) {
            return new MembershipView(membership.current(), null);
        }
        var progress = observed.target() == null ? null : session.progress(observed.target());
        long matchIndex = progress == null ? -1 : progress.matchIndex();
        return new MembershipView(membership.current(), observed.view(matchIndex));
    }

    long lastIndex() {
        return storage.log().lastIndex();
    }

    boolean caughtUp(NodeId target, long barrier) {
        var progress = session.progress(target);
        return progress != null && progress.matchIndex() >= barrier;
    }

    void replicate() {
        replication.sendAll();
    }

    void appendJoint(MembershipChangeOperation operation) {
        var stable = (StableMembership) membership.current().configuration();
        jointTimer = observation.jointStarted();
        append(new JointMembership(stable.members(), operation.desired()),
                operation::awaitJoint);
    }

    void appendStable(MembershipChangeOperation operation) {
        append(new StableMembership(operation.desired()), operation::awaitStable);
    }

    void complete(MembershipChangeOperation operation) {
        GroupMembership result = membership.current();
        active = null;
        observation.changeSucceeded();
        if (jointTimer != null) {
            jointTimer.completed();
            jointTimer = null;
        }
        if (!result.isVoter(topology.nodeId())) {
            transitions.follow(null);
        }
        operation.result().complete(result);
    }

    void stop(Throwable cause) {
        if (active != null) {
            observation.changeFailed();
            active.result().completeExceptionally(cause);
            active = null;
            jointTimer = null;
        }
    }

    private long append(MembershipConfiguration configuration,
                        java.util.function.LongConsumer stage) {
        var log = storage.log();
        byte[] payload;
        try {
            payload = codec.encode(configuration);
        } catch (IllegalArgumentException failure) {
            stop(new RuntimeFailure(Reason.INVALID_MEMBERSHIP));
            return -1;
        }
        LogEntry entry = new LogEntry(log.lastIndex() + 1, election.currentTerm(),
                LogEntryKind.CONFIGURATION, payload);
        stage.accept(entry.index());
        storage.submit(() -> {
                    log.append(entry);
                    membership.refresh();
                }, () -> {
                    replication.sendAll();
                    replication.advanceCommit();
                }, failure -> {
                    if (active != null) {
                        observation.changeFailed();
                        active.result().completeExceptionally(failure);
                        active = null;
                        jointTimer = null;
                    }
                });
        return entry.index();
    }

    private GroupMembershipConfig desired(GroupMembershipConfig current,
                                          ReplicaInbox.Change request) {
        Set<NodeId> voters = new HashSet<>(current.voters());
        Set<NodeId> learners = new HashSet<>(current.learners());
        NodeId target = request.target();
        switch (request.action()) {
            case ADD_LEARNER -> {
                if (voters.contains(target)) {
                    throw new RuntimeFailure(Reason.INVALID_MEMBERSHIP);
                }
                requireEndpoint(target);
                learners.add(target);
            }
            case REMOVE_LEARNER -> {
                if (voters.contains(target)) {
                    throw new RuntimeFailure(Reason.NOT_LEARNER);
                }
                learners.remove(target);
            }
            case PROMOTE_LEARNER -> {
                if (voters.contains(target)) {
                    return current;
                }
                if (!learners.remove(target)) {
                    throw new RuntimeFailure(Reason.NOT_LEARNER);
                }
                requireEndpoint(target);
                voters.add(target);
            }
            case ADD_VOTER -> {
                if (voters.contains(target)) {
                    return current;
                }
                requireEndpoint(target);
                learners.remove(target);
                voters.add(target);
            }
            case REMOVE_VOTER -> {
                if (!voters.contains(target)) {
                    return current;
                }
                if (voters.size() == 1) {
                    throw new RuntimeFailure(Reason.INSUFFICIENT_VOTERS);
                }
                voters.remove(target);
            }
            case REPLACE_VOTER -> {
                NodeId source = request.source();
                if (source.equals(target)) {
                    throw new RuntimeFailure(Reason.INVALID_MEMBERSHIP);
                }
                if (!voters.contains(source)) {
                    if (voters.contains(target)) {
                        return current;
                    }
                    throw new RuntimeFailure(Reason.NOT_VOTER);
                }
                if (source.equals(topology.nodeId())) {
                    throw new RuntimeFailure(Reason.LEADERSHIP_TRANSFER_REQUIRED);
                }
                if (voters.contains(target)) {
                    throw new RuntimeFailure(Reason.INVALID_MEMBERSHIP);
                }
                requireEndpoint(target);
                voters.remove(source);
                voters.add(target);
                learners.remove(target);
                if (request.retainSourceAsLearner()) {
                    learners.add(source);
                }
            }
        }
        return new GroupMembershipConfig(voters, learners);
    }

    private void requireEndpoint(NodeId target) {
        if (!topology.endpoints().containsKey(target)) {
            throw new RuntimeFailure(Reason.INVALID_MEMBERSHIP);
        }
    }

    private void reject(ReplicaInbox.Change request, Reason reason) {
        observation.changeFailed();
        request.result().completeExceptionally(new RuntimeFailure(reason));
    }
}
