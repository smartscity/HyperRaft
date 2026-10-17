package io.hyperraft.observability;

import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.observability.diagnostic.DiagnosticContributor;
import io.hyperraft.observability.diagnostic.DiagnosticRegistry;
import io.hyperraft.observability.diagnostic.NodeDiagnosticSnapshot;
import io.hyperraft.observability.export.PrometheusHttpServer;
import io.hyperraft.observability.metric.DisabledObservationRegistry;
import io.hyperraft.observability.metric.GroupObservation;
import io.hyperraft.observability.metric.ObservationRegistry;
import io.hyperraft.observability.metric.PrometheusObservationRegistry;
import io.hyperraft.observability.metric.AeronCounterPublisher;
import io.hyperraft.observability.metric.AeronCounterSource;
import io.hyperraft.observability.metric.RaftObservation;
import io.hyperraft.observability.metric.ReadIndexObservation;
import io.hyperraft.observability.metric.NodeQueueObservation;
import io.hyperraft.observability.metric.QueueSlot;
import io.hyperraft.observability.metric.ReplicaQueueObservation;
import io.hyperraft.observability.metric.RecoveryObservation;
import io.hyperraft.observability.metric.SnapshotObservation;
import io.hyperraft.observability.metric.ReplicationObservation;
import io.hyperraft.observability.metric.MembershipObservation;
import io.hyperraft.observability.metric.StateObservation;
import io.hyperraft.observability.metric.StateQueryObservation;
import io.hyperraft.observability.metric.ClientObservation;
import io.hyperraft.observability.metric.ReplicaObservation;
import io.hyperraft.observability.metric.AgentObservation;
import io.hyperraft.observability.metric.ExecutorQueueObservation;
import io.hyperraft.observability.metric.ExecutorQueueSource;
import io.hyperraft.observability.metric.TransportObservation;
import io.hyperraft.observability.metric.StorageIoObservation;
import io.hyperraft.observability.metric.StorageSegmentObservation;
import io.hyperraft.tools.concurrent.BoundedExecutorFactory;
import io.hyperraft.tools.concurrent.ExecutorSpec;
import io.hyperraft.tools.concurrent.ManagedExecutor;
import io.hyperraft.tools.concurrent.ShutdownPolicy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Server-local composition and lifecycle owner for observation infrastructure.
 *
 * <p>Exporter failure is logged and isolated from Raft startup or protocol
 * outcomes. The metrics endpoint never owns a Replica or protocol worker.
 */
public final class ServerObservability implements AutoCloseable {
    private static final Logger LOG = Logger.getLogger(ServerObservability.class.getName());

    private final ObservationRegistry registry;
    private final ObservationSettings settings;
    private final DiagnosticRegistry diagnostics;
    private final RaftObservation raft;
    private final ReadIndexObservation reads;
    private final NodeQueueObservation queues;
    private final RecoveryObservation recovery;
    private final SnapshotObservation snapshots;
    private final ReplicationObservation replication;
    private final MembershipObservation membership;
    private final StateObservation state;
    private final StateQueryObservation stateQueries;
    private final AgentObservation agent;
    private final ExecutorQueueObservation executorQueues;
    private final ClientObservation clients;
    private final TransportObservation transport;
    private final StorageIoObservation storageIo;
    private final StorageSegmentObservation storageSegments;
    private final AeronCounterPublisher aeronPublisher;
    private AeronCounterSource aeronSource;
    private ExecutorQueueSource executorQueueSource;
    private ManagedExecutor sampler;
    private volatile boolean sampling;
    private PrometheusHttpServer exporter;

    public ServerObservability(
            ClusterId clusterId, NodeId nodeId, ObservationSettings settings) {
        Objects.requireNonNull(clusterId, "clusterId");
        Objects.requireNonNull(nodeId, "nodeId");
        this.settings = Objects.requireNonNull(settings, "settings");
        diagnostics = new DiagnosticRegistry(clusterId.value(), nodeId.value());
        registry = settings.enabled()
                ? new PrometheusObservationRegistry(
                        clusterId.value(), nodeId.value(), settings.jvmMetrics())
                : DisabledObservationRegistry.INSTANCE;
        raft = settings.enabled() ? RaftObservation.bind(registry) : RaftObservation.disabled();
        reads = settings.enabled()
                ? ReadIndexObservation.bind(registry) : ReadIndexObservation.disabled();
        queues = settings.enabled() ? NodeQueueObservation.bind(registry) : null;
        recovery = settings.enabled()
                ? RecoveryObservation.bind(registry) : RecoveryObservation.disabled();
        snapshots = settings.enabled()
                ? SnapshotObservation.bind(registry) : SnapshotObservation.disabled();
        replication = settings.enabled()
                ? ReplicationObservation.bind(registry) : ReplicationObservation.disabled();
        membership = settings.enabled()
                ? MembershipObservation.bind(registry) : MembershipObservation.disabled();
        state = settings.enabled()
                ? StateObservation.bind(registry) : StateObservation.disabled();
        stateQueries = settings.enabled()
                ? StateQueryObservation.bind(registry) : StateQueryObservation.disabled();
        agent = settings.enabled()
                ? AgentObservation.bind(registry) : AgentObservation.disabled();
        executorQueues = settings.enabled()
                ? ExecutorQueueObservation.bind(registry) : null;
        clients = settings.enabled()
                ? ClientObservation.bind(registry) : ClientObservation.disabled();
        transport = settings.enabled()
                ? TransportObservation.bind(registry) : TransportObservation.disabled();
        storageIo = settings.enabled()
                ? StorageIoObservation.bind(registry) : StorageIoObservation.disabled();
        storageSegments = settings.enabled()
                ? StorageSegmentObservation.bind(registry) : StorageSegmentObservation.disabled();
        aeronPublisher = settings.enabled() ? new AeronCounterPublisher(registry) : null;
    }

    /**
     * Returns the prebinding port for subsystem observation handles.
     */
    public ObservationRegistry registry() {
        return registry;
    }

    public boolean enabled() {
        return settings.enabled();
    }

    /**
     * Registers the bounded Group values for a newly hosted Replica.
     */
    public ReplicaObservation replica(GroupId id, int readIngressCapacity) {
        return new ReplicaObservation(
                registry.group(Objects.requireNonNull(id, "id").value()), raft, reads,
                queues == null ? ReplicaQueueObservation.disabled()
                        : queues.replica(readIngressCapacity),
                recovery, replication,
                membership,
                storageIo,
                snapshots, agent);
    }

    public SnapshotObservation snapshots() {
        return snapshots;
    }

    public StateObservation state() {
        return state;
    }

    public StateQueryObservation stateQueries() {
        return stateQueries;
    }

    /**
     * Supplies the shared ReadIndex semantic observation facet.
     */
    public ReadIndexObservation reads() {
        return reads;
    }

    public ClientObservation clients() {
        return clients;
    }

    public TransportObservation transport() {
        return transport;
    }

    public StorageIoObservation storageIo() {
        return storageIo;
    }

    public StorageSegmentObservation storageSegments() {
        return storageSegments;
    }

    /**
     * Supplies the cohesive Server RPC observation boundary at assembly time.
     */
    public ClientRpcObservation clientRpc() {
        return new ClientRpcObservation(clients, stateQueries, reads, transport, queues);
    }

    /**
     * Registers the peer transport's bounded outbound queue.
     */
    public QueueSlot transportOutbound(int capacity) {
        return queues == null ? QueueSlot.DISABLED : queues.transportOutbound(capacity);
    }

    /**
     * Registers a published-view contributor with one hosted Group.
     */
    public void register(GroupId id, DiagnosticContributor contributor) {
        diagnostics.register(id.value(), contributor);
    }

    public void unregister(GroupId id) {
        diagnostics.unregister(id.value());
        storageSegments.unregister(id);
    }

    /**
     * Returns on-demand, bounded diagnostics even when metrics are disabled.
     */
    public NodeDiagnosticSnapshot diagnostics() {
        return diagnostics.snapshot();
    }

    /**
     * Supplies the transport-owned native counter adapter before startup.
     */
    public synchronized void attachAeronSource(AeronCounterSource source) {
        if (exporter != null || sampler != null) {
            throw new IllegalStateException("Aeron source attached after startup");
        }
        aeronSource = Objects.requireNonNull(source, "source");
    }

    /**
     * Supplies Server-owned executor queue snapshots before the listener starts.
     */
    public synchronized void attachExecutorQueueSource(ExecutorQueueSource source) {
        if (exporter != null || sampler != null) {
            throw new IllegalStateException("Executor queues attached after startup");
        }
        executorQueueSource = Objects.requireNonNull(source, "source");
    }

    /**
     * Starts the optional scrape listener after the Server has been assembled.
     *
     * <p>Failure is isolated and leaves the Server runnable without a scrape
     * endpoint. Operators can detect the missing endpoint externally.
     */
    public synchronized void start() {
        if (!settings.enabled() || exporter != null) {
            return;
        }
        try {
            exporter = new PrometheusHttpServer(settings.listen(), registry, diagnostics);
            exporter.start();
            if (aeronSource != null || executorQueueSource != null) {
                sampler = BoundedExecutorFactory.INSTANCE.create(new ExecutorSpec(
                        "hyperraft-aeron-metrics", 1, 1,
                        ShutdownPolicy.INTERRUPT_AFTER_TIMEOUT));
                sampling = true;
                sampler.executor().execute(this::sampleInfrastructure);
            }
        } catch (IOException | RuntimeException failure) {
            LOG.log(Level.WARNING, "Metrics listener unavailable", failure);
            sampling = false;
            if (sampler != null) {
                sampler.close();
                sampler = null;
            }
            if (exporter != null) {
                exporter.close();
                exporter = null;
            }
        }
    }

    private void sampleInfrastructure() {
        while (sampling && !Thread.currentThread().isInterrupted()) {
            if (aeronSource != null) {
                aeronPublisher.poll(aeronSource);
            }
            if (executorQueueSource != null) {
                try {
                    executorQueueSource.sample(executorQueues::publish);
                } catch (RuntimeException ignored) {
                    // A diagnostic source never stops the Server or sampler.
                }
            }
            try {
                Thread.sleep(1000);
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    public synchronized InetSocketAddress address() {
        return exporter == null ? null : exporter.address();
    }

    @Override
    public synchronized void close() {
        sampling = false;
        if (sampler != null) {
            sampler.close();
            sampler = null;
        }
        if (exporter != null) {
            exporter.close();
            exporter = null;
        }
        registry.close();
    }
}
