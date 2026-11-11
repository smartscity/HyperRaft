package io.hyperraft.server;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.governance.AdminStepIntent;
import io.hyperraft.core.governance.AdminStepInput;
import io.hyperraft.core.governance.AdminStepTicket;
import io.hyperraft.observability.ServerObservability;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.membership.model.CommittedRemoval;
import io.hyperraft.core.membership.model.StableMembership;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.snapshot.SnapshotService;
import io.hyperraft.server.rpc.ClientService;
import io.hyperraft.storage.file.FileReplicaHostingCatalog;
import java.util.Objects;

/**
 * Owns one Server's idempotent local Replica attachment and withdrawal.
 *
 * <p>Durable hosting intent precedes publication. Durable tombstoning follows
 * stable Raft membership removal and precedes stopping a former Replica.
 * Actual Membership remains owned by Raft; this lifecycle never changes it.
 */
final class ServerReplicaLifecycle {
    private final FileReplicaHostingCatalog catalog;
    private final HostedReplicas hosted;
    private final SnapshotService snapshots;
    private final ClientService clients;
    private final ServerReplicaFactory factory;
    private final boolean allowDynamic;
    private final ServerObservability observability;

    ServerReplicaLifecycle(FileReplicaHostingCatalog catalog,
                           HostedReplicas hosted, SnapshotService snapshots,
                           ClientService clients, ServerReplicaFactory factory,
                           boolean allowDynamic,
                           ServerObservability observability) {
        this.catalog = Objects.requireNonNull(catalog, "catalog");
        this.hosted = Objects.requireNonNull(hosted, "hosted");
        this.snapshots = Objects.requireNonNull(snapshots, "snapshots");
        this.clients = Objects.requireNonNull(clients, "clients");
        this.factory = Objects.requireNonNull(factory, "factory");
        this.allowDynamic = allowDynamic;
        this.observability = Objects.requireNonNull(observability, "observability");
    }

    /**
     * Creates a local Learner before the Leader admits it to Membership.
     *
     * <p>Repeated requests return the already hosted Replica. A failed
     * assembly leaves durable intent so restart or retry can complete it.
     */
    synchronized ReplicaRuntime ensure(GroupId groupId, GroupMembershipConfig seed) {
        requireLegacy();
        ReplicaRuntime existing = hosted.find(groupId);
        if (existing != null) {
            return existing;
        }
        if (!allowDynamic) {
            throw new IllegalStateException(
                    "dynamic typed Replica requires a StateMachineFactory");
        }
        catalog.ensure(groupId, seed, factory.typed());
        return attach(groupId);
    }

    /**
     * Publishes the exact consumed ticket before constructing its receiver.
     */
    synchronized void ensureGoverned(AdminStepIntent intent, AdminStepTicket ticket) {
        validateGoverned(intent);
        catalog.ensureGoverned(intent, ticket, factory.typed());
        attach(intent.groupId());
    }

    private ReplicaRuntime attach(GroupId groupId) {
        if (catalog.typed(groupId) != factory.typed()) {
            throw new IllegalStateException("Replica StateMachine requirement changed");
        }
        var hostingSeed = catalog.hosted().get(groupId);
        var prepared = factory.prepare(groupId, hostingSeed.bootstrap(), hostingSeed.admissionAfterConfigurationIndex());
        boolean snapshotRegistered = false;
        try {
            if (prepared.machine() instanceof SnapshotStateMachine machine) {
                snapshots.register(groupId, machine, prepared.store(), prepared.log(),
                        hostingSeed.bootstrap(),
                        prepared.replica()::snapshotBaseline);
                snapshotRegistered = true;
            }
            hosted.host(groupId, prepared.replica());
            observability.register(groupId,
                    new ReplicaDiagnosticContributor(prepared.replica()));
            clients.register(groupId, prepared.replica(), prepared.machine());
            return prepared.replica();
        } catch (RuntimeException | Error failure) {
            if (hosted.find(groupId) == prepared.replica()) {
                try {
                    hosted.unhost(groupId);
                } catch (RuntimeException cleanup) {
                    failure.addSuppressed(cleanup);
                }
            }
            HostedReplicas.Retirement retirement = hosted.retire(prepared.replica());
            if (retirement.failure() != null && retirement.failure() != failure) {
                failure.addSuppressed(retirement.failure());
            }
            if (retirement.drained()) {
                try {
                    if (snapshotRegistered) {
                        snapshots.unregister(groupId);
                    }
                    observability.unregister(groupId);
                    factory.unregister(groupId);
                } catch (RuntimeException cleanup) {
                    failure.addSuppressed(cleanup);
                }
            }
            throw failure;
        }
    }

    /**
     * Withdraws one local Replica only after it has observed committed removal.
     *
     * <p>An unavailable or lagging source remains hosted and must catch up
     * before cleanup. Repeated requests finish any interrupted tombstoned
     * cleanup without treating a remote response as membership truth.
     */
    synchronized void destroy(GroupId groupId) {
        destroy(groupId, null);
    }

    /**
     * Accepts a trusted Leader ReadIndex confirmation when the former member
     * could not receive its own final Stable configuration entry.
     */
    synchronized void destroy(GroupId groupId, CommittedRemoval removal) {
        requireLegacy();
        validateRemoval(groupId, removal);
        if (hosted.find(groupId) != null) {
            beginUnhost(groupId);
            catalog.tombstone(groupId);
        }
        if (catalog.removed(groupId)) {
            detach(groupId);
        }
    }

    /**
     * Rechecks removal and drains the old lifetime before its catalog-backed cleanup.
     */
    synchronized void destroyGoverned(AdminStepIntent intent, AdminStepTicket ticket) {
        validateGoverned(intent);
        beginUnhost(intent.groupId());
        catalog.tombstoneGoverned(intent, ticket);
        detach(intent.groupId());
    }

    synchronized void validateGoverned(AdminStepIntent intent) {
        if (intent.actionInput() instanceof AdminStepInput.Ensure) {
            if (!allowDynamic || hosted.find(intent.groupId()) != null) {
                throw new io.hyperraft.core.governance.AdminStepFailure(
                        io.hyperraft.core.governance.AdminStepFailure.Reason.PRECONDITION_CHANGED);
            }
        } else if (intent.actionInput() instanceof AdminStepInput.Destroy destroy) {
            validateRemoval(intent.groupId(), destroy.removal());
        } else {
            throw new IllegalArgumentException("hosting action required");
        }
        catalog.validatePreparation(intent, factory.typed());
    }

    private void validateRemoval(GroupId groupId, CommittedRemoval removal) {
        ReplicaRuntime replica = hosted.find(groupId);
        if (replica == null) {
            return;
        }
        GroupMembership membership = replica.queryMembership();
        boolean locallyRemoved = membership.configuration() instanceof StableMembership
                && !membership.configuration().participants().contains(factory.localNode())
                && membership.configurationLogIndex() <= replica.view().commitIndex();
        if (!locallyRemoved && !confirmedRemoval(groupId, membership, removal)) {
            throw new IllegalStateException("local Replica removal is not confirmed");
        }
        if (replica.snapshotInstalling()) {
            throw new ReplicaLifecycleFailure(
                    ReplicaLifecycleFailure.Reason.SNAPSHOT_INSTALLING);
        }
    }

    private void beginUnhost(GroupId groupId) {
        if (!clients.beginUnhost(groupId)) {
            throw new ReplicaLifecycleFailure(
                    ReplicaLifecycleFailure.Reason.CLIENT_WORK_PENDING);
        }
    }

    private void detach(GroupId groupId) {
        hosted.unhost(groupId);
        observability.unregister(groupId);
        clients.unregister(groupId);
        snapshots.unregister(groupId);
        factory.unregister(groupId);
        catalog.purgeRemoved(groupId);
    }

    private void requireLegacy() {
        if (catalog.governed()) {
            throw new io.hyperraft.core.governance.AdminStepFailure(
                    io.hyperraft.core.governance.AdminStepFailure.Reason.UPGRADE_REQUIRED);
        }
    }

    private boolean confirmedRemoval(GroupId groupId, GroupMembership localMembership,
                                     CommittedRemoval removal) {
        if (removal == null || !removal.groupId().equals(groupId)
                || !removal.removedNode().equals(factory.localNode())
                || localMembership.configurationLogIndex()
                        > removal.membership().configurationLogIndex()) {
            return false;
        }
        return localMembership.configurationLogIndex()
                != removal.membership().configurationLogIndex()
                || localMembership.equals(removal.membership());
    }
}
