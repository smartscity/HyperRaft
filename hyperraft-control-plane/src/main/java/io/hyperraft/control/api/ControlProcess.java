package io.hyperraft.control.api;

import io.hyperraft.control.cluster.ControlInventory;
import io.hyperraft.control.cluster.PlacementControl;
import io.hyperraft.control.cluster.RebalanceControl;
import io.hyperraft.control.group.ClientGroupAdministration;
import io.hyperraft.control.group.GroupControl;
import io.hyperraft.control.group.SnapshotControl;
import io.hyperraft.control.node.FileNodeIntentStore;
import io.hyperraft.control.node.NodeDrainControl;
import io.hyperraft.control.operation.FileOperationAdmissionStore;
import io.hyperraft.control.operation.OperationCoordinator;
import io.hyperraft.control.operation.GovernanceReservations;
import io.hyperraft.control.leadership.LeadershipControl;
import io.hyperraft.control.leadership.LeadershipTransferJournal;
import io.hyperraft.control.leadership.ClientLeadershipAdministration;
import io.hyperraft.control.rebalance.RebalanceClientAdministration;
import io.hyperraft.control.rebalance.RebalanceExecutor;
import io.hyperraft.control.security.AuthorizationPolicy;
import io.hyperraft.control.observation.ClientInventorySource;
import io.hyperraft.control.observation.ControlReadModel;
import io.hyperraft.control.observation.HttpNodeTelemetrySource;
import io.hyperraft.control.observation.NodeTelemetryCache;
import java.io.IOException;
import java.util.Objects;

/**
 * Assembles and owns one optional, single-instance Control process.
 *
 * <p>The configured Client remains externally owned. This process acquires
 * the metadata directory lock before admitting work, and releases resources
 * in reverse order. A crash leaves durable drain intent and admission receipts
 * for conservative actual-state reconciliation on restart.
 */
public final class ControlProcess implements AutoCloseable {
    private final FileNodeIntentStore intents;
    private final OperationCoordinator operations;
    private final RebalanceExecutor rebalance;
    private final ControlHttpsServer http;
    private final NodeDrainControl drains;
    private final ControlProcessConfig config;
    private final ControlReadModel reads;
    private final LeadershipControl leadership;
    private final io.hyperraft.control.rebalance.plan.RebalancePlanControl plans;
    private boolean started;

    public ControlProcess(ControlProcessConfig config) throws IOException {
        this.config = Objects.requireNonNull(config, "config");
        FileNodeIntentStore openedIntents = null;
        OperationCoordinator openedOperations = null;
        RebalanceExecutor openedRebalance = null;
        ControlReadModel openedReads = null;
        LeadershipControl openedLeadership = null;
        io.hyperraft.control.rebalance.plan.RebalancePlanControl openedPlans = null;
        try {
            openedIntents = new FileNodeIntentStore(config.metadataDirectory(),
                    config.clusterId(), config.registry().clusterNodes()
                            .get(config.clusterId()));
            AuthorizationPolicy authorization = new AuthorizationPolicy();
            var reservations = new GovernanceReservations();
            openedOperations = new OperationCoordinator(authorization,
                    config.audit(), config.operationWorkers(),
                    config.operationQueue(), config.operationHistory(),
                    new FileOperationAdmissionStore(config.metadataDirectory(),
                            config.clusterId(), config.operationHistory()), reservations);
            if (config.governance() != null) {
                var governance = config.governance();
                openedLeadership = new LeadershipControl(config.clusterId(),
                        new LeadershipTransferJournal(config.metadataDirectory(), config.clusterId(),
                                governance.storeId(), governance.initialize()),
                        reservations, openedOperations,
                        new ClientLeadershipAdministration(config.clusterId(), config.client()),
                        authorization, config.audit(), governance.maintainedAdminVersionFloor());
            }
            ClientGroupAdministration administration = new ClientGroupAdministration(
                    config.client(), config.adminTimeout());
            openedRebalance = new RebalanceExecutor(
                    new RebalanceClientAdministration(config.client(),
                            config.adminTimeout()), config.rebalancePolicy());
            ControlInventory inventory = new ControlInventory(config.clusterId(),
                    config.registry(), config.groups(), administration, openedIntents,
                    config.completeGroupInventory(), config.placementTopology());
            if (config.governance() != null && config.governance().maintainedAdminVersionFloor() >= 7) {
                var governance = config.governance();
                var store = new io.hyperraft.control.rebalance.plan.RebalancePlanStore(config.metadataDirectory(),
                        config.clusterId(), governance.storeId(), governance.initialize(), reservations,
                        System.currentTimeMillis());
                openedPlans = new io.hyperraft.control.rebalance.plan.RebalancePlanControl(inventory, store,
                        new io.hyperraft.control.rebalance.plan.ClientGovernedAdministration(config.client()),
                        openedLeadership, openedOperations, authorization, config.audit());
            }
            if (openedLeadership != null && openedPlans == null) {
                openedLeadership.validateRebalanceParents((parent, child) -> false);
            }
            GroupControl groups = new GroupControl(config.clusterId(), authorization,
                    openedOperations, administration, config.reconciliationTimeout());
            SnapshotControl snapshots = new SnapshotControl(config.clusterId(),
                    authorization, openedOperations, administration);
            PlacementControl placement = new PlacementControl(inventory, authorization);
            RebalanceControl rebalanceControl = new RebalanceControl(inventory,
                    placement, openedRebalance, openedOperations, authorization,
                    config.reconciliationTimeout());
            drains = new NodeDrainControl(inventory, administration,
                    rebalanceControl, openedOperations, authorization);
            ControlApiServices services = new ControlApiServices(inventory, groups,
                    snapshots, placement, rebalanceControl, drains,
                    openedOperations, authorization);
            openedReads = new ControlReadModel(inventory,
                    new ClientInventorySource(config.client(), config.adminTimeout()));
            HttpNodeTelemetrySource telemetrySource = new HttpNodeTelemetrySource(
                    config.clusterId(), config.telemetryOrigins());
            InventoryApi inventoryApi = new InventoryApi(openedReads, authorization,
                    config.clusterId(), new NodeTelemetryCache(telemetrySource::read));
            http = new ControlHttpsServer(config.address(), config.tls(),
                    new AdminApiHandler(services, config.authenticator(), inventoryApi,
                            new ReplicaStateApi(openedReads, authorization, config.clusterId(),
                                    openedLeadership != null, openedPlans != null), openedLeadership, openedPlans),
                    config.httpWorkers(), config.httpQueue());
            intents = openedIntents;
            operations = openedOperations;
            rebalance = openedRebalance;
            reads = openedReads;
            leadership = openedLeadership;
            plans = openedPlans;
        } catch (IOException | RuntimeException failure) {
            if (openedPlans != null) {
                openedPlans.close();
            }
            if (openedLeadership != null) {
                openedLeadership.close();
            }
            if (openedReads != null) {
                openedReads.close();
            }
            if (openedRebalance != null) {
                openedRebalance.close();
            }
            if (openedOperations != null) {
                openedOperations.close();
            }
            if (openedIntents != null) {
                openedIntents.close();
            }
            throw failure;
        }
    }

    /**
     * Starts the HTTPS listener and resubmits durable Node drain intent.
     */
    public synchronized void start() {
        if (started) {
            throw new IllegalStateException("Control process already started");
        }
        if (plans == null) {
            drains.resumePending(config.recoveryPrincipal());
        }
        http.start();
        started = true;
    }

    @Override
    public synchronized void close() {
        http.close();
        reads.close();
        if (plans != null) {
            plans.close();
        }
        if (leadership != null) {
            leadership.close();
        }
        operations.close();
        rebalance.close();
        intents.close();
    }
}
