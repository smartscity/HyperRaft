package io.hyperraft.server;

import io.hyperraft.core.governance.*;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.leadership.LeadershipConfirmation;
import io.hyperraft.runtime.governance.GovernedStepSlot;
import io.hyperraft.runtime.governance.GovernedStepWindow;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.storage.file.FileReplicaHostingCatalog;
import java.util.UUID;

/**
 * Serial Node owner of prepared hosting steps and their bounded retirement window.
 *
 * <p>The existing Admin worker calls these synchronized methods. Start holds this
 * lifecycle boundary through forced publication, attachment or drain/cleanup.
 * Close waits for an entered action before revoking queued admission; it never
 * cancels accepted I/O or releases the storage lease itself.
 */
public final class GovernedHostingStep implements AutoCloseable {
    private static final System.Logger LOG = System.getLogger(GovernedHostingStep.class.getName());
    private enum Phase { NEW, RUNNING, FAILED, CLOSED }
    private final ServerConfig config;
    private final FileReplicaHostingCatalog catalog;
    private final HostedReplicas hosted;
    private final ServerReplicaLifecycle lifecycle;
    private final UUID incarnation = UUID.randomUUID();
    private final GovernedStepWindow window;
    private Phase phase = Phase.NEW;

    GovernedHostingStep(ServerConfig config, FileReplicaHostingCatalog catalog,
                       HostedReplicas hosted, ServerReplicaLifecycle lifecycle) {
        this.config = config;
        this.catalog = catalog;
        this.hosted = hosted;
        this.lifecycle = lifecycle;
        window = config.governance() == null ? null : new GovernedStepWindow(
                config.governance().authorityId(), config.clusterId(), config.node().nodeId(), incarnation, 1024);
    }

    synchronized void open() {
        if (phase != Phase.NEW) {
            throw new IllegalStateException("Node governance lifetime cannot restart");
        }
        phase = Phase.RUNNING;
    }

    /**
     * Reserves immutable input only; neither storage nor Replica state changes here.
     */
    public synchronized AdminStepTicket prepare(AdminStepIntent intent, long remainingBudget) {
        ready();
        if (intent.action() == AdminStepAction.MEMBERSHIP) {
            throw failure(AdminStepFailure.Reason.INVALID_TICKET);
        }
        window.validateIdentity(AdminStepTicket.issued(intent, 1));
        var retained = window.matching(intent);
        if (retained != null) {
            retained.expire(System.nanoTime());
            return retained.ticket();
        }
        lifecycle.validateGoverned(intent);
        return window.prepare(intent, System.nanoTime(), remainingBudget).ticket();
    }

    /**
     * Consumes once before publication; duplicate starts only return retained evidence.
     */
    public synchronized AdminStepObservation start(AdminStepTicket ticket, UUID nonce, long remainingBudget) {
        ready();
        if (remainingBudget <= 0) {
            throw failure(AdminStepFailure.Reason.DEADLINE_EXCEEDED);
        }
        var slot = window.require(ticket);
        long now = System.nanoTime();
        slot.expire(now);
        if (slot.prepared()) {
            lifecycle.validateGoverned(slot.intent());
        }
        if (slot.claim(now)) {
            try {
                switch (ticket.action()) {
                    case ENSURE_REPLICA -> lifecycle.ensureGoverned(slot.intent(), ticket);
                    case DESTROY_REPLICA -> lifecycle.destroyGoverned(slot.intent(), ticket);
                    case MEMBERSHIP -> throw failure(AdminStepFailure.Reason.INVALID_TICKET);
                }
                slot.complete(effect(catalog.observe(ticket.groupId()), ticket));
            } catch (RuntimeException failed) {
                slot.failedAfterAcceptance();
                phase = Phase.FAILED;
                LOG.log(System.Logger.Level.ERROR,
                        "Accepted hosting step failed; evidence must be recovered: step=" + ticket.stepId(), failed);
                throw failed;
            }
        }
        return inspect(ticket, nonce);
    }

    /**
     * Reads retained or recovered attribution without delegating any lifecycle action.
     */
    public synchronized AdminStepObservation inspect(AdminStepTicket ticket, UUID nonce) {
        ready();
        scope(ticket);
        var actual = catalog.observe(ticket.groupId());
        var versions = new AdminStepVersions.Hosting(actual.version(), actual.state());
        if (ticket.issuerIncarnation().equals(incarnation)) {
            if (ticket.issuerSequence() > window.retiredThrough()) {
                var slot = window.require(ticket);
                slot.expire(System.nanoTime());
                return slot.observe(nonce, window.retiredThrough(), versions, null);
            }
            return new AdminStepObservation(ticket, nonce, incarnation, window.retiredThrough(),
                    AdminStepObservation.EffectState.UNKNOWN, true, true, null, versions, null);
        }
        // New incarnation evidence is available only after enrollment, exclusive
        // storage ownership and ordinary recovery/attachment completed at startup.
        boolean settled = !window.blocked(ticket.groupId()) && !actual.cleanupPending()
                && (actual.state() != HostingState.HOSTED || hosted.find(ticket.groupId()) != null);
        AdminStepEffect.Hosting completed = actual.lastMutation() != null
                && actual.lastMutation().matches(ticket) && settled ? effect(actual, ticket) : null;
        return new AdminStepObservation(ticket, nonce, incarnation, 0,
                completed == null ? AdminStepObservation.EffectState.UNKNOWN
                        : AdminStepObservation.EffectState.COMPLETED,
                true, settled, completed, versions, null);
    }

    /**
     * Closes an unconsumed Start; an action already inside this monitor finishes first.
     */
    public synchronized AdminStepRetirement retire(AdminStepTicket ticket, UUID recoveryId, UUID nonce) {
        ready();
        scope(ticket);
        if (ticket.issuerIncarnation().equals(incarnation)
                && ticket.issuerSequence() > window.retiredThrough()) {
            window.require(ticket).retire();
        }
        return new AdminStepRetirement(recoveryId, inspect(ticket, nonce));
    }

    /**
     * Captures Node hosting facts; optional quorum must match the current local Replica.
     */
    public synchronized GovernanceObservation observe(
            GroupId group, UUID nonce, LeadershipConfirmation confirmation) {
        ready();
        window.expire(System.nanoTime());
        var actual = catalog.observe(group);
        var replica = hosted.find(group);
        return new GovernanceObservation(config.governance().authorityId(), nonce, config.clusterId(),
                group, config.node().nodeId(), incarnation,
                new AdminStepVersions.Hosting(actual.version(), actual.state()), actual.lastMutation(),
                actual.cleanupPending(), window.blocked(group),
                replica == null ? null : new io.hyperraft.core.leadership.ReplicaIncarnation(
                        replica.stateSample().incarnation()),
                replica == null ? null : replica.queryMembership(), confirmation,
                replica == null ? null : catalog.genesis(group));
    }

    private AdminStepEffect.Hosting effect(FileReplicaHostingCatalog.HostingView actual, AdminStepTicket ticket) {
        if (actual.lastMutation() == null || !actual.lastMutation().matches(ticket)
                || actual.cleanupPending() || actual.state() == HostingState.TOMBSTONED
                || actual.state() == HostingState.HOSTED && hosted.find(ticket.groupId()) == null) {
            throw failure(AdminStepFailure.Reason.EVIDENCE_UNAVAILABLE);
        }
        return new AdminStepEffect.Hosting(new HostingVersion(actual.version().catalogEpoch(),
                actual.lastMutation().publishedRevision()), actual.state(), actual.lastMutation());
    }

    private void scope(AdminStepTicket ticket) {
        if (!ticket.authorityId().equals(config.governance().authorityId())) {
            throw failure(AdminStepFailure.Reason.AUTHORITY_MISMATCH);
        }
        if (!ticket.clusterId().equals(config.clusterId())
                || !ticket.issuerNodeId().equals(config.node().nodeId())
                || ticket.action() == AdminStepAction.MEMBERSHIP) {
            throw failure(AdminStepFailure.Reason.INVALID_TICKET);
        }
    }

    private void ready() {
        if (window == null) {
            throw failure(AdminStepFailure.Reason.CAPABILITY_NOT_AVAILABLE);
        }
        if (phase != Phase.RUNNING) {
            throw failure(phase == Phase.FAILED ? AdminStepFailure.Reason.STORAGE_UNAVAILABLE
                    : AdminStepFailure.Reason.CONTROL_STOPPED);
        }
    }

    @Override
    public synchronized void close() {
        phase = Phase.CLOSED;
    }

    private static AdminStepFailure failure(AdminStepFailure.Reason reason) {
        return new AdminStepFailure(reason);
    }
}
