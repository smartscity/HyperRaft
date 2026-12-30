package io.hyperraft.runtime.replica;

import static io.hyperraft.runtime.replica.PeerMessageDispatcher.bind;

import io.hyperraft.replication.leader.LeaderReplication;
import io.hyperraft.observability.metric.ReplicaObservation;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.peer.RaftPeerCodec;
import io.hyperraft.runtime.peer.SnapshotPeerCodec;
import io.hyperraft.runtime.recovery.ReplicaRecovery;
import io.hyperraft.runtime.recovery.RecoveryFailure;
import io.hyperraft.runtime.membership.MembershipLog;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.runtime.replica.election.ReplicaElection;
import io.hyperraft.runtime.replica.readindex.ReadIndexCoordinator;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.runtime.state.ApplyStatus;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.storage.election.ElectionMetadataStorage;
import io.hyperraft.storage.log.LogStorage;
import io.hyperraft.storage.snapshot.SnapshotStorage;
import io.hyperraft.transport.peer.MessageType;
import io.hyperraft.transport.peer.PeerTransport;

import java.util.Map;
import java.util.Objects;

/**
 * Composition root for one replica, with no retained state and no runtime event
 * handling.
 */
final class ReplicaAssembler {
    private ReplicaAssembler() {}

    static ReplicaAgent assemble(
            ReplicaTopology topology,
            ElectionConfig config,
            ElectionMetadataStorage metadata,
            LogStorage log,
            PeerTransport transport,
            ApplyCoordinator apply,
            ReadSettings settings,
            SnapshotStorage snapshots,
            SnapshotStateMachine snapshotMachine,
            ReplicaObservation observation,
            java.util.UUID governanceAuthority, long admissionAfterConfigurationIndex) {
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(settings, "readSettings");
        Objects.requireNonNull(log, "log");
        Objects.requireNonNull(apply, "applyCoordinator");
        var recovered =
                ReplicaRecovery.recover(metadata, log, apply.recoveryApplier(topology.groupId()),
                        snapshots, snapshotMachine, observation.recovery());
        apply.restore(topology.groupId(), recovered.appliedIndex());
        GroupMembership bootstrap = topology.membership();
        MembershipLog membership;
        try {
            membership = MembershipLog.recover(log, snapshots, bootstrap);
        } catch (RuntimeException failure) {
            throw new RecoveryFailure(RecoveryFailure.Reason.MEMBERSHIP_CORRUPTION,
                    log.lastIndex(), failure);
        }
        var lifecycle = new ReplicaLifecycle();
        var identity = new io.hyperraft.core.leadership.ReplicaIdentity(topology.clusterId(),
                topology.groupId(), topology.nodeId(),
                io.hyperraft.core.leadership.ReplicaIncarnation.fresh());
        var admission = new ReplicaAdmission(topology.nodeId(), admissionAfterConfigurationIndex, membership, log);
        var election = new ReplicaElection(topology.nodeId(), membership::current, config, admission::admitted);
        var session = new LeaderReplicationSession(
                new LeaderReplication(topology.nodeId(), membership::current, log), config);
        var diagnostics = new ReplicaDiagnostics(topology, election, log, lifecycle,
                () -> apply.view(topology.groupId()).appliedIndex(),
                () -> session.maxLag(log.lastIndex()), observation.group());
        var storage = new ReplicaStorage(metadata, log, diagnostics,
                recovered.election(), observation.storageIo());
        var peers = new ReplicaPeerChannel(topology, transport, membership, lifecycle);
        var index =
                new ReadIndexCoordinator(
                        topology.nodeId(),
                        membership::current,
                        settings,
                        peers::nextRequestId,
                        peers::confirmRead,
                        observation.reads(), observation.queues().readBatch());
        var reads =
                new ReplicaReads(index, settings.maxPendingReadsPerGroup(), diagnostics,
                        lifecycle, observation.reads(), observation.queues().readIngress());
        Runnable committed = () -> apply.request(topology.groupId());
        var transfer = new LeaderSnapshotFlow(election, storage, peers, snapshots, config);
        var timeline = new ReplicaWriteTimeline(topology.nodeId().value(), topology.groupId().value());
        var credit = PublicationCredit.select(config.heartbeatInterval(),
                storage.pipeline() && WriteTuning.adaptiveAck(), topology.nodeId(), membership::current);
        var leader = new LeaderReplicationFlow(
                election, storage, peers, session, transfer, committed,
                observation.replication(), observation.queues().peerOutbound(), timeline, credit);
        var transitions = new RoleTransitionFlow(election, storage, leader, reads,
                diagnostics, observation.raft());
        var votes = new ElectionFlow(election, storage, peers, transitions, diagnostics,
                observation.raft(), lifecycle);
        var install = new FollowerSnapshotFlow(topology.groupId(), election, storage,
                peers, transitions, apply, snapshots, snapshotMachine, membership,
                observation.snapshots());
        var inbox = new ReplicaInbox(topology, membership, observation.queues().inbox());
        var followerApply = new FollowerApplyHandoff(storage.coordinated(), committed);
        var follower = new FollowerAppendFlow(
                election, storage, peers, transitions, followerApply, install::installing,
                membership, observation.replication(), timeline, observation.queues().inbox().bytes(), inbox);
        var changes = new MembershipChangeFlow(election, storage, topology, membership,
                leader, session, transitions, observation.membership());
        var preconditions = new TransferPreconditions(identity, election, membership,
                log, changes, lifecycle);
        var sourceTransfers = new io.hyperraft.runtime.replica.transfer.SourceTransferSlot(identity);
        var quorum = new TransferQuorumProbe(reads, preconditions);
        var governed = new GovernedMembershipStep(governanceAuthority, identity, preconditions, quorum,
                changes, membership, sourceTransfers::blocked);
        var transfers = new ReplicaTransferFlow(new ReplicaTransfers(), sourceTransfers,
                new io.hyperraft.runtime.replica.transfer.TargetTransferGate(identity),
                preconditions, quorum, leader, peers, votes, election, governed::blocked);
        var leadership = new LeadershipProtocol(votes, transfers);
        var writes = new LeaderWriteAdmission(election, lifecycle,
                () -> apply.view(topology.groupId()).status() == ApplyStatus.APPLY_FAILED);
        var priorApply = new PriorApplyTurn(storage.pipeline() && WriteTuning.coordinated(),
                config.heartbeatInterval(), () -> apply.view(topology.groupId()));
        var opportunity = new LeaderAppendOpportunity(inbox, leadership, governed, changes, install,
                WriteTuning.carrier(storage));
        var schedule = new PublicationSchedule(credit, priorApply,
                WriteTuning.pairWindow(storage, config.heartbeatInterval()));
        var reservations = new LeaderReservations(observation.queues().inbox().bytes(), timeline,
                WriteTuning.reservations(storage));
        var appends = new LeaderAppendFlow(writes, storage, leader, timeline,
                reservations, opportunity, schedule);
        java.util.function.LongPredicate afterCommit = appends::combineOnAcknowledgement;
        var responses = new ReplicationResponseHandler(election, transitions, reads, leader, log,
                storage.pipeline() && (WriteTuning.commitCarry() || WriteTuning.coordinated())
                        ? new CommitCarry(appends, inbox, session, timeline, election) : afterCommit,
                afterCommit);
        var dispatcher =
                new PeerMessageDispatcher(
                        Map.of(
                                MessageType.VOTE, bind(RaftPeerCodec::vote, votes::onVote),
                                MessageType.VOTE_RESULT,
                                        bind(RaftPeerCodec::voteResult, votes::onResult),
                                MessageType.REPLICATION,
                                        message -> peers.receive(message, follower::onReplication),
                                MessageType.REPLICATION_RESULT,
                                        bind(
                                                RaftPeerCodec::replicationResult,
                                                responses::onResult),
                                MessageType.INSTALL_SNAPSHOT,
                                        bind(SnapshotPeerCodec::chunk, install::onChunk),
                                MessageType.INSTALL_SNAPSHOT_RESULT,
                                        bind(SnapshotPeerCodec::result,
                                                responses::onSnapshotResult),
                                MessageType.TIMEOUT_NOW,
                                        bind(io.hyperraft.runtime.peer.TransferPeerCodec::decode,
                                                leadership::onTimeoutNow)));
        var protocol = new ReplicaProtocol(leadership, leader, install, appends, dispatcher,
                changes, membership, governed, followerApply);
        return new ReplicaAgent(
                lifecycle,
                inbox,
                storage,
                protocol,
                new ReplicaReadFlow(reads, election, log),
                diagnostics,
                new ReplicaStateSampler(topology, election, protocol, lifecycle, log, apply,
                        diagnostics, identity.incarnation()),
                observation.agent(),
                InboxPolling.select(inbox, protocol));
    }
}
