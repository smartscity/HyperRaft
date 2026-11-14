package io.hyperraft.runtime.replica;

import io.hyperraft.core.governance.*;
import io.hyperraft.core.leadership.LeadershipConfirmation;
import io.hyperraft.core.leadership.ReplicaIdentity;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.MembershipDigest;
import io.hyperraft.runtime.governance.GovernedStepSlot;
import io.hyperraft.runtime.governance.GovernedStepWindow;
import io.hyperraft.runtime.membership.MembershipLog;
import io.hyperraft.runtime.replica.transfer.TransferFailure;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/**
 * Delegates one consumed membership step to the existing Raft configuration owner.
 *
 * <p>All methods run on the Replica dispatcher, including polling configuration
 * completion and ReadIndex continuation. This owner never cancels accepted disk
 * work or recreates transient operation history after a Leader change.
 */
final class GovernedMembershipStep {
    private final UUID authority;
    private final ReplicaIdentity identity;
    private final ReplicaGovernance requests;
    private final GovernedStepWindow window;
    private final TransferPreconditions preconditions;
    private final TransferQuorumProbe quorum;
    private final MembershipChangeFlow changes;
    private final MembershipLog membership;
    private final BooleanSupplier transferBlocked;
    private Accepted accepted;
    private final Runnable ready;

    GovernedMembershipStep(UUID authority, ReplicaIdentity identity,
                          TransferPreconditions preconditions, TransferQuorumProbe quorum,
                          MembershipChangeFlow changes, MembershipLog membership,
                          BooleanSupplier transferBlocked) {
        this(authority, identity, preconditions, quorum, changes, membership, transferBlocked, () -> {});
    }

    GovernedMembershipStep(UUID authority, ReplicaIdentity identity,
                          TransferPreconditions preconditions, TransferQuorumProbe quorum,
                          MembershipChangeFlow changes, MembershipLog membership,
                          BooleanSupplier transferBlocked, Runnable ready) {
        this.ready = ready;
        this.authority = authority;
        this.identity = identity;
        this.requests = new ReplicaGovernance(authority, ready);
        this.window = authority == null ? null : new GovernedStepWindow(authority, identity.clusterId(),
                identity.nodeId(), identity.incarnation().value(), 1);
        this.preconditions = preconditions;
        this.quorum = quorum;
        this.changes = changes;
        this.membership = membership;
        this.transferBlocked = transferBlocked;
    }

    ReplicaGovernance requests() {
        return requests;
    }

    void open() {
        requests.open();
    }

    boolean blocked() {
        return window != null && window.blocked(identity.groupId());
    }

    long nextDeadlineNanos() {
        return window == null ? Long.MAX_VALUE : window.nextDeadlineNanos();
    }

    boolean tick(long now) {
        if (window == null) {
            return false;
        }
        window.expire(now);
        boolean worked = complete();
        var previous = window.blocking(identity.groupId());
        if (previous != null && previous.unknownUnsettled()
                && preconditions.term() > ((AdminStepVersions.Membership) previous.intent().expectedVersions()).term()
                && changes.canTransferLeadership()) {
            // Tick runs only after ReplicaStorage completion. A follower may
            // settle its own old work; this does not manufacture quorum proof
            // or authorize Control to discard the historical unknown result.
            previous.settleLocalMembership(preconditions.term());
            worked = true;
        }
        var command = requests.poll();
        if (command == null) {
            return worked;
        }
        try {
            if (command.deadline() - now <= 0) {
                throw failure(AdminStepFailure.Reason.DEADLINE_EXCEEDED);
            }
            switch (command) {
                case ReplicaGovernance.Prepare prepare -> prepare(prepare, now);
                case ReplicaGovernance.Start start -> start(start, now);
                case ReplicaGovernance.Inspect inspect -> observe(inspect.ticket(), inspect.nonce(),
                        inspect.deadline(), inspect.result(), inspect.result()::complete);
                case ReplicaGovernance.Retire retire -> {
                    requireScope(retire.ticket());
                    if (localTicket(retire.ticket()) && retire.ticket().issuerSequence() > window.retiredThrough()) {
                        window.require(retire.ticket()).retire();
                    }
                    observe(retire.ticket(), retire.nonce(), retire.deadline(), retire.result(),
                            proof -> retire.result().complete(new AdminStepRetirement(retire.recoveryId(), proof)));
                }
            }
        } catch (RuntimeException failed) {
            command.result().completeExceptionally(failed);
            if (!(failed instanceof AdminStepFailure) && !(failed instanceof TransferFailure)
                    && !(failed instanceof IllegalArgumentException)) {
                throw failed;
            }
        }
        return true;
    }

    private void prepare(ReplicaGovernance.Prepare command, long now) {
        var intent = command.intent();
        requireScope(AdminStepTicket.issued(intent, 1));
        window.validateIdentity(AdminStepTicket.issued(intent, 1));
        var retained = window.matching(intent);
        if (retained != null && !retained.prepared()) {
            command.result().complete(retained.ticket());
            return;
        }
        actual(intent);
        if (quorum.active()) {
            throw failure(AdminStepFailure.Reason.STEP_BUSY);
        }
        var previous = window.blocking(identity.groupId());
        if (previous != null && previous != retained
                && (!previous.unknownUnsettled() || preconditions.term()
                <= ((AdminStepVersions.Membership) previous.intent().expectedVersions()).term())) {
            throw failure(AdminStepFailure.Reason.STEP_BUSY);
        }
        // The shared probe excludes competing preparation/transfer admission.
        // A slot is issued only after the fresh quorum result is validated.
        quorum.begin(UUID.randomUUID(), command.deadline(), command.result(), proof -> {
            actual(intent);
            if (previous != null && previous != retained) {
                previous.fenceMembership(proof);
            }
            long completedAt = System.nanoTime();
            var slot = window.prepare(intent, completedAt, command.deadline() - completedAt);
            if (!slot.prepared()) {
                throw failure(AdminStepFailure.Reason.STEP_RETIRED);
            }
            command.result().complete(slot.ticket());
        });
    }

    private void start(ReplicaGovernance.Start command, long now) {
        requireScope(command.ticket());
        var slot = window.require(command.ticket());
        slot.expire(now);
        if (slot.prepared()) {
            actual(slot.intent());
        }
        if (slot.claim(now)) {
            var input = (AdminStepInput.Membership) slot.intent().actionInput();
            var result = new CompletableFuture<GroupMembership>();
            var request = new ReplicaInbox.Change(ReplicaInbox.MembershipAction.valueOf(input.change().name()),
                    input.target(), input.source(), input.retainSourceAsLearner(), result);
            // No other command can interleave the version check, consumption
            // and entry into MembershipChangeFlow on this dispatcher.
            var submission = changes.change(request);
            if (submission == MembershipChangeFlow.Submission.REJECTED) {
                slot.rejectBeforeEffect();
            } else {
                accepted = new Accepted(slot, result);
                result.whenComplete((ignored, failure) -> ready.run());
                complete();
            }
        }
        command.result().complete(localObservation(command.ticket(), command.nonce(), null));
    }

    private boolean complete() {
        Accepted current = accepted;
        if (current == null || !current.result().isDone()) {
            return false;
        }
        accepted = null;
        try {
            current.slot().complete(AdminStepEffect.Membership.of(current.result().join()));
        } catch (RuntimeException failed) {
            current.slot().failedAfterAcceptance();
        }
        return true;
    }

    private void actual(AdminStepIntent intent) {
        var actual = preconditions.leader();
        var expected = (AdminStepVersions.Membership) intent.expectedVersions();
        if (preconditions.term() != expected.term()
                || actual.configurationLogIndex() != expected.configurationLogIndex()
                || !MembershipDigest.of(actual).equals(expected.membershipDigest())
                || transferBlocked.getAsBoolean()) {
            throw failure(AdminStepFailure.Reason.PRECONDITION_CHANGED);
        }
    }

    private void observe(AdminStepTicket ticket, UUID nonce, long deadline,
                         CompletableFuture<?> result, Consumer<AdminStepObservation> completion) {
        requireScope(ticket);
        if (accepted != null || !changes.canTransferLeadership()) {
            if (!localTicket(ticket)) {
                throw failure(AdminStepFailure.Reason.ACCEPTED_PENDING);
            }
            completion.accept(localObservation(ticket, nonce, null));
            return;
        }
        if (localTicket(ticket)) {
            // An original owner can close a never-started step even after
            // stepping down. Stable completion verification is a separate read.
            var local = localObservation(ticket, nonce, null);
            try {
                preconditions.leader();
            } catch (TransferFailure notLeader) {
                completion.accept(local);
                return;
            }
        }
        quorum.begin(nonce, deadline, result, proof -> {
            if (localTicket(ticket)) {
                if (ticket.issuerSequence() > window.retiredThrough()) {
                    var slot = window.require(ticket);
                    if (slot.observe(nonce, window.retiredThrough(), versions(), null).effectState()
                            == AdminStepObservation.EffectState.UNKNOWN
                            && proof.term() > ((AdminStepVersions.Membership) ticket.expectedVersions()).term()) {
                        slot.fenceMembership(proof);
                    }
                }
                completion.accept(localObservation(ticket, nonce, proof));
            } else {
                // A new incarnation or Leader cannot attribute old completion.
                // Its fresh higher-term Stable quorum can only close old future
                // admission and show that configuration effects have settled.
                boolean fenced = proof.term() > ((AdminStepVersions.Membership) ticket.expectedVersions()).term();
                if (!fenced) {
                    throw failure(AdminStepFailure.Reason.EVIDENCE_UNAVAILABLE);
                }
                completion.accept(new AdminStepObservation(ticket, nonce, identity.incarnation().value(),
                        0, AdminStepObservation.EffectState.UNKNOWN, true, true, null, versions(), proof));
            }
        });
    }

    private AdminStepObservation localObservation(
            AdminStepTicket ticket, UUID nonce, LeadershipConfirmation confirmation) {
        window.validateIdentity(ticket);
        if (ticket.issuerSequence() <= window.retiredThrough()) {
            return new AdminStepObservation(ticket, nonce, identity.incarnation().value(),
                    window.retiredThrough(), AdminStepObservation.EffectState.UNKNOWN,
                    true, true, null, versions(), confirmation);
        }
        return window.require(ticket).observe(nonce, window.retiredThrough(), versions(), confirmation);
    }

    private AdminStepVersions.Membership versions() {
        var actual = membership.current();
        return new AdminStepVersions.Membership(preconditions.term(), actual.configurationLogIndex(),
                MembershipDigest.of(actual), null);
    }

    private boolean localTicket(AdminStepTicket ticket) {
        return ticket.issuerNodeId().equals(identity.nodeId())
                && ticket.issuerIncarnation().equals(identity.incarnation().value());
    }

    private void requireScope(AdminStepTicket ticket) {
        if (!ticket.authorityId().equals(authority)) {
            throw failure(AdminStepFailure.Reason.AUTHORITY_MISMATCH);
        }
        if (ticket.action() != AdminStepAction.MEMBERSHIP
                || !ticket.clusterId().equals(identity.clusterId())
                || !ticket.groupId().equals(identity.groupId())) {
            throw failure(AdminStepFailure.Reason.INVALID_TICKET);
        }
    }

    void stop(Throwable cause) {
        requests.close(cause);
        if (accepted != null) {
            accepted.slot().failedAfterAcceptance();
            accepted = null;
        }
    }

    private static AdminStepFailure failure(AdminStepFailure.Reason reason) {
        return new AdminStepFailure(reason);
    }

    private record Accepted(GovernedStepSlot slot, CompletableFuture<GroupMembership> result) {}
}
