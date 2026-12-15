package io.hyperraft.integration;

import io.aeron.driver.MediaDriver;
import io.aeron.driver.ThreadingMode;
import io.hyperraft.core.cluster.Node;
import io.hyperraft.core.endpoint.Endpoint;
import io.hyperraft.core.identity.ClusterId;
import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.membership.model.GroupMembershipConfig;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.discovery.HyperRaftDiscovery;
import io.hyperraft.discovery.Registry;
import io.hyperraft.observability.ObservationSettings;
import io.hyperraft.runtime.config.ElectionConfig;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.replica.ReplicaView;
import io.hyperraft.runtime.state.CommittedEntryApplier;
import io.hyperraft.server.HyperRaftServer;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.server.config.TypedWriteSettings;
import io.hyperraft.storage.config.StorageConfig;
import io.hyperraft.transport.aeron.config.AeronTransportConfig;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import io.hyperraft.transport.codec.QueryCodec;
import io.hyperraft.transport.peer.TransportConfig;

import java.nio.file.Path;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.locks.LockSupport;
import java.util.function.BiFunction;
import java.util.function.BiPredicate;
import java.util.function.BooleanSupplier;

final class ClusterHarness implements AutoCloseable {
    static final ClusterId CLUSTER = new ClusterId("integration-cluster");
    static final GroupId GROUP = new GroupId("election-group");
    private final MediaDriver driver;
    private final String aeronDirectory;
    private final Path storageRoot;
    private final ElectionConfig election;
    private final Map<NodeId, Node> nodes = new HashMap<>();
    private final Map<NodeId, TransportConfig> transportConfigs = new HashMap<>();
    private final ReservedEndpoints reservedEndpoints = new ReservedEndpoints();
    private final HyperRaftServer[] servers;
    private final Map<GroupId, GroupMembership> groups;
    private final HyperRaftDiscovery discovery;
    private final HarnessServerFactory serverFactory;
    private final BiPredicate<NodeId, GroupId> hostsGroup;
    private final int initialVoters;

    ClusterHarness(Path temporary, int size, ElectionConfig election) {
        this(temporary, size, election, List.of(GROUP));
    }

    /**
     * Enables a separate ephemeral metrics listener on every real Aeron node.
     */
    static ClusterHarness observed(Path temporary, int size, ElectionConfig election) {
        return new ClusterHarness(temporary, size, election, List.of(GROUP),
                (config, node) -> HyperRaftServer.create(new ServerConfig(
                        config.clusterId(), config.node(), config.groups(),
                        config.discovery(), config.election(), config.transport(),
                        config.storage(), ObservationSettings.enabled(
                                new InetSocketAddress("127.0.0.1", 0)))),
                (node, group) -> true);
    }

    /**
     * Adds a fresh Snapshot-capable business model on each observed restart.
     */
    static ClusterHarness observedTyped(Path temporary, int size, ElectionConfig election) {
        return new ClusterHarness(temporary, size, election, List.of(GROUP),
                (config, node) -> HyperRaftServer.createTyped(new ServerConfig(
                        config.clusterId(), config.node(), config.groups(),
                        config.discovery(), config.election(), config.transport(),
                        config.storage(), ObservationSettings.enabled(
                                new InetSocketAddress("127.0.0.1", 0))),
                        Map.of(GROUP, new CounterStateMachine())),
                (node, group) -> true);
    }

    ClusterHarness(Path temporary, int size, ElectionConfig election, List<GroupId> groupIds) {
        this(temporary, size, election, groupIds, (nodeId, groupId) -> entry -> {}, 2);
    }

    ClusterHarness(
            Path temporary,
            int size,
            ElectionConfig election,
            List<GroupId> groupIds,
            BiFunction<NodeId, GroupId, CommittedEntryApplier> applierFactory,
            int stateStripes) {
        this(
                temporary,
                size,
                election,
                groupIds,
                HarnessServerFactory.untyped(applierFactory, stateStripes),
                (nodeId, groupId) -> true);
    }

    static ClusterHarness typed(
            Path temporary,
            int size,
            ElectionConfig election,
            List<GroupId> groupIds,
            BiFunction<NodeId, GroupId, StateMachine> factory,
            CommandCodec codec,
            TypedWriteSettings settings) {
        return typed(
                temporary,
                size,
                election,
                groupIds,
                factory,
                codec,
                settings,
                (nodeId, groupId) -> true);
    }

    static ClusterHarness typed(
            Path temporary,
            int size,
            ElectionConfig election,
            List<GroupId> groupIds,
            BiFunction<NodeId, GroupId, StateMachine> factory,
            CommandCodec codec,
            TypedWriteSettings settings,
            BiPredicate<NodeId, GroupId> hostsGroup) {
        return new ClusterHarness(
                temporary,
                size,
                election,
                groupIds,
                HarnessServerFactory.typed(factory, codec, null, settings, null),
                hostsGroup);
    }

    static ClusterHarness typedWithReads(
            Path temporary,
            int size,
            ElectionConfig election,
            List<GroupId> groupIds,
            BiFunction<NodeId, GroupId, StateMachine> factory,
            CommandCodec commandCodec,
            QueryCodec queryCodec,
            TypedWriteSettings writeSettings,
            ReadSettings readSettings) {
        return new ClusterHarness(
                temporary,
                size,
                election,
                groupIds,
                HarnessServerFactory.typed(
                        factory, commandCodec, queryCodec, writeSettings, readSettings),
                (nodeId, groupId) -> true);
    }

    /**
     * Exercises public startup configuration and fresh SPI assembly on each restart.
     */
    static ClusterHarness configuredCodec(
            Path temporary,
            int size,
            ElectionConfig election,
            List<GroupId> groupIds,
            BiFunction<NodeId, GroupId, StateMachine> factory,
            io.hyperraft.transport.codec.CodecFormat codec) {
        return new ClusterHarness(temporary, size, election, groupIds,
                (config, node) -> HyperRaftServer.createTyped(
                        config.withCodec(codec), group -> factory.apply(node, group)),
                (node, group) -> true);
    }

    /**
     * Enrolls actual Servers in one authority while retaining their real disks and transports.
     */
    static ClusterHarness governed(Path temporary, int nodes, int voters, ElectionConfig election,
                                   List<GroupId> groupIds, java.util.UUID authority,
                                   BiFunction<NodeId, GroupId, StateMachine> factory,
                                   BiPredicate<NodeId, GroupId> hostsGroup,
                                   BiFunction<NodeId, AeronTransportConfig, TransportConfig> transports) {
        return new ClusterHarness(temporary, nodes, election, groupIds,
                (config, node) -> HyperRaftServer.createTyped(config.withGovernance(
                        new io.hyperraft.server.config.GovernanceSettings(authority, true)),
                        group -> factory.apply(node, group)), hostsGroup, transports, voters);
    }

    static ClusterHarness typedWithLearnersAndReads(
            Path temporary,
            int nodes,
            int voters,
            ElectionConfig election,
            List<GroupId> groupIds,
            BiFunction<NodeId, GroupId, StateMachine> factory,
            CommandCodec commandCodec,
            QueryCodec queryCodec,
            TypedWriteSettings writeSettings,
            ReadSettings readSettings) {
        return new ClusterHarness(temporary, nodes, election, groupIds,
                HarnessServerFactory.typed(factory, commandCodec, queryCodec,
                        writeSettings, readSettings), (node, group) -> true,
                (node, aeron) -> aeron, voters);
    }

    static ClusterHarness typedWithReadsAndTransport(
            Path temporary,
            int size,
            ElectionConfig election,
            List<GroupId> groupIds,
            BiFunction<NodeId, GroupId, StateMachine> factory,
            CommandCodec commandCodec,
            QueryCodec queryCodec,
            TypedWriteSettings writeSettings,
            ReadSettings readSettings,
            BiFunction<NodeId, AeronTransportConfig, TransportConfig> transportFactory) {
        return new ClusterHarness(
                temporary,
                size,
                election,
                groupIds,
                HarnessServerFactory.typed(factory, commandCodec, queryCodec,
                        writeSettings, readSettings),
                (node, group) -> true,
                transportFactory);
    }

    static ClusterHarness typedWithLearnersAndReadsAndTransport(
            Path temporary,
            int nodes,
            int voters,
            ElectionConfig election,
            List<GroupId> groupIds,
            BiFunction<NodeId, GroupId, StateMachine> factory,
            CommandCodec commandCodec,
            QueryCodec queryCodec,
            TypedWriteSettings writeSettings,
            ReadSettings readSettings,
            BiFunction<NodeId, AeronTransportConfig, TransportConfig> transportFactory) {
        return new ClusterHarness(temporary, nodes, election, groupIds,
                HarnessServerFactory.typed(factory, commandCodec, queryCodec,
                        writeSettings, readSettings), (node, group) -> true,
                transportFactory, voters);
    }

    static ClusterHarness typedWithLearnersAndHosting(
            Path temporary,
            int nodes,
            int voters,
            ElectionConfig election,
            List<GroupId> groupIds,
            BiFunction<NodeId, GroupId, StateMachine> factory,
            BiPredicate<NodeId, GroupId> hostsGroup) {
        return new ClusterHarness(temporary, nodes, election, groupIds,
                HarnessServerFactory.typed(factory, new DefaultCommandCodec(), null,
                        TypedWriteSettings.defaults(), null),
                hostsGroup, (node, aeron) -> aeron, voters);
    }

    static ClusterHarness typedWithLearnersAndHostingAndTransport(
            Path temporary, int nodes, int voters, ElectionConfig election,
            List<GroupId> groupIds,
            BiFunction<NodeId, GroupId, StateMachine> factory,
            BiPredicate<NodeId, GroupId> hostsGroup,
            BiFunction<NodeId, AeronTransportConfig, TransportConfig> transportFactory) {
        return new ClusterHarness(temporary, nodes, election, groupIds,
                HarnessServerFactory.typed(factory, new DefaultCommandCodec(), null,
                        TypedWriteSettings.defaults(), null),
                hostsGroup, transportFactory, voters);
    }

    /**
     * Combines dynamic hosting with ephemeral node-local exporters for operations acceptance.
     */
    static ClusterHarness observedTypedWithLearnersAndHosting(
            Path temporary, int nodes, int voters, ElectionConfig election,
            List<GroupId> groupIds, BiFunction<NodeId, GroupId, StateMachine> factory,
            BiPredicate<NodeId, GroupId> hostsGroup) {
        HarnessServerFactory typed = HarnessServerFactory.typed(factory,
                new DefaultCommandCodec(), null, TypedWriteSettings.defaults(), null);
        return new ClusterHarness(temporary, nodes, election, groupIds,
                (config, node) -> typed.create(new ServerConfig(config.clusterId(),
                        config.node(), config.groups(), config.discovery(), config.election(),
                        config.transport(), config.storage(), ObservationSettings.enabled(
                                new InetSocketAddress("127.0.0.1", 0)), config.codec()), node),
                hostsGroup, (node, aeron) -> aeron, voters);
    }

    /**
     * Runs the governed operation contract with actual node-local observation endpoints.
     */
    static ClusterHarness observedGoverned(Path temporary, int nodes, int voters, ElectionConfig election,
                                           List<GroupId> groups, java.util.UUID authority,
                                           BiFunction<NodeId, GroupId, StateMachine> factory,
                                           BiPredicate<NodeId, GroupId> hosts) {
        return new ClusterHarness(temporary, nodes, election, groups,
                (config, node) -> HyperRaftServer.createTyped(new ServerConfig(config.clusterId(),
                        config.node(), config.groups(), config.discovery(), config.election(), config.transport(),
                        config.storage(), ObservationSettings.enabled(new InetSocketAddress("127.0.0.1", 0)),
                        config.codec()).withGovernance(new io.hyperraft.server.config.GovernanceSettings(authority, true)),
                        group -> factory.apply(node, group)), hosts, (node, aeron) -> aeron, voters);
    }

    private ClusterHarness(
            Path temporary,
            int size,
            ElectionConfig election,
            List<GroupId> groupIds,
            HarnessServerFactory serverFactory,
            BiPredicate<NodeId, GroupId> hostsGroup) {
        this(temporary, size, election, groupIds, serverFactory, hostsGroup,
                (node, aeron) -> aeron);
    }

    static ClusterHarness untypedWithTransport(
            Path temporary,
            int size,
            ElectionConfig election,
            List<GroupId> groupIds,
            BiFunction<NodeId, GroupId, CommittedEntryApplier> applierFactory,
            int stateStripes,
            BiFunction<NodeId, AeronTransportConfig, TransportConfig> transportFactory) {
        return new ClusterHarness(
                temporary,
                size,
                election,
                groupIds,
                HarnessServerFactory.untyped(applierFactory, stateStripes),
                (node, group) -> true,
                transportFactory);
    }

    static ClusterHarness untypedWithLearnersAndTransport(
            Path temporary,
            int nodes,
            int voters,
            ElectionConfig election,
            List<GroupId> groupIds,
            BiFunction<NodeId, GroupId, CommittedEntryApplier> applierFactory,
            int stateStripes,
            BiFunction<NodeId, AeronTransportConfig, TransportConfig> transportFactory) {
        return new ClusterHarness(temporary, nodes, election, groupIds,
                HarnessServerFactory.untyped(applierFactory, stateStripes),
                (node, group) -> true, transportFactory, voters);
    }

    static ClusterHarness typedWithTransport(
            Path temporary,
            int size,
            ElectionConfig election,
            List<GroupId> groupIds,
            BiFunction<NodeId, GroupId, StateMachine> factory,
            BiFunction<NodeId, AeronTransportConfig, TransportConfig> transportFactory) {
        return new ClusterHarness(
                temporary,
                size,
                election,
                groupIds,
                HarnessServerFactory.typed(factory, new DefaultCommandCodec(),
                        null, TypedWriteSettings.defaults(), null),
                (node, group) -> true,
                transportFactory);
    }

    private ClusterHarness(
            Path temporary,
            int size,
            ElectionConfig election,
            List<GroupId> groupIds,
            HarnessServerFactory serverFactory,
            BiPredicate<NodeId, GroupId> hostsGroup,
            BiFunction<NodeId, AeronTransportConfig, TransportConfig> transportFactory) {
        this(temporary, size, election, groupIds, serverFactory, hostsGroup,
                transportFactory, size);
    }

    private ClusterHarness(
            Path temporary,
            int size,
            ElectionConfig election,
            List<GroupId> groupIds,
            HarnessServerFactory serverFactory,
            BiPredicate<NodeId, GroupId> hostsGroup,
            BiFunction<NodeId, AeronTransportConfig, TransportConfig> transportFactory,
            int initialVoters) {
        if (initialVoters < 1 || initialVoters > size) {
            throw new IllegalArgumentException("invalid initial voter count");
        }
        this.election = election;
        this.initialVoters = initialVoters;
        this.serverFactory = serverFactory;
        this.hostsGroup = hostsGroup;
        this.storageRoot = temporary.resolve("storage");
        this.aeronDirectory = temporary.resolve("aeron").toString();
        driver =
                MediaDriver.launchEmbedded(
                        new MediaDriver.Context()
                                .aeronDirectoryName(aeronDirectory)
                                .threadingMode(ThreadingMode.SHARED)
                                .dirDeleteOnShutdown(true));
        servers = new HyperRaftServer[size];
        Set<NodeId> members = new HashSet<>();
        Map<NodeId, String> providers = new HashMap<>();
        AeronTransportConfig aeron =
                new AeronTransportConfig(aeronDirectory, 2001, 2048, 2000, false);
        for (int index = 0; index < size; index++) {
            NodeId id = new NodeId("node-" + (index + 1));
            nodes.put(id, new Node(id, new Endpoint("127.0.0.1", reservedEndpoints.reserve(id))));
            TransportConfig transport =
                    Objects.requireNonNull(transportFactory.apply(id, aeron), "transport");
            transportConfigs.put(id, transport);
            providers.put(id, transport.provider());
            if (index < initialVoters) {
                members.add(id);
            }
        }
        Map<GroupId, GroupMembership> configured = new HashMap<>();
        for (GroupId groupId : groupIds) {
            if (configured.putIfAbsent(groupId, GroupMembership.bootstrap(GroupMembershipConfig.voters(members))) != null) {
                throw new IllegalArgumentException("duplicate Group: " + groupId);
            }
        }
        groups = Map.copyOf(configured);
        Registry registry =
                new Registry(Map.of(CLUSTER, Set.copyOf(nodes.keySet())), nodes, providers);
        discovery = () -> registry;
    }

    /** Transfers a reserved listener to either a Server or a directly constructed test Peer. */
    Endpoint bindEndpoint(int index) {
        reservedEndpoints.release(id(index));
        return endpoint(index);
    }

    void startAll() {
        for (int index = 0; index < servers.length; index++) {
            start(index);
        }
    }

    void start(int index) {
        if (servers[index] != null) {
            throw new IllegalStateException("already started");
        }
        NodeId id = id(index);
        Map<GroupId, GroupMembership> hosted = new HashMap<>();
        for (var group : groups.entrySet()) {
            if (hostsGroup.test(id, group.getKey())) {
                if (index < initialVoters) {
                    hosted.put(group.getKey(), group.getValue());
                } else {
                    Set<NodeId> learners = new HashSet<>(group.getValue().configuration().learners());
                    learners.add(id);
                    hosted.put(group.getKey(), GroupMembership.bootstrap(new GroupMembershipConfig(
                            group.getValue().configuration().voters(), learners)));
                }
            }
        }
        ServerConfig config =
                new ServerConfig(
                        CLUSTER,
                        nodes.get(id),
                        hosted,
                        discovery,
                        election,
                        transportConfigs.get(id),
                        new StorageConfig(storageRoot));
        servers[index] = serverFactory.create(config, id);
        bindEndpoint(index);
        servers[index].start();
    }

    void stop(int index) {
        if (servers[index] != null) {
            servers[index].close();
            servers[index] = null;
        }
    }

    HyperRaftServer server(int index) {
        return servers[index];
    }

    NodeId id(int index) {
        return new NodeId("node-" + (index + 1));
    }

    Endpoint endpoint(int index) {
        return nodes.get(id(index)).endpoint();
    }

    int size() {
        return servers.length;
    }

    String aeronDirectory() {
        return aeronDirectory;
    }

    HyperRaftDiscovery discovery() {
        return discovery;
    }

    List<ReplicaView> activeViews() {
        return activeViews(GROUP);
    }

    List<ReplicaView> activeViews(GroupId groupId) {
        List<ReplicaView> views = new ArrayList<>();
        for (HyperRaftServer server : servers) {
            if (server != null && server.running() && server.replicas().containsKey(groupId)) {
                views.add(server.view(groupId));
            }
        }
        return views;
    }

    int leaderIndex() {
        return leaderIndex(GROUP);
    }

    /**
     * Waits for a quiescent test cluster to establish its current-term
     * barrier before the first administrative confirmation or client write.
     *
     * <p>A role sample alone can precede the initial durable publication.
     * Capture the node that actually satisfied the check. A subsequent loss
     * of leadership still fails the operation without any retry.
     */
    int awaitCommittedLeader(GroupId group, Duration timeout) {
        var selected = new java.util.concurrent.atomic.AtomicInteger(-1);
        await(() -> {
            int node = leaderIndex(group);
            if (node < 0) {
                return false;
            }
            var view = server(node).view(group);
            if (view.role() != io.hyperraft.consensus.leadership.ReplicaRole.LEADER
                    || view.commitIndex() == 0 || view.commitIndex() != view.lastLogIndex()
                    || view.lastLogTerm() != view.currentTerm()) {
                return false;
            }
            for (var peer : activeViews(group)) {
                if (peer.currentTerm() != view.currentTerm() || !view.nodeId().equals(peer.leaderId())) {
                    return false;
                }
            }
            selected.set(node);
            return true;
        }, timeout);
        return selected.get();
    }

    int leaderIndex(GroupId groupId) {
        int leader = -1;
        for (int index = 0; index < servers.length; index++) {
            if (servers[index] != null
                    && servers[index].running()
                    && servers[index].replicas().containsKey(groupId)
                    && servers[index].view(groupId).role()
                            == io.hyperraft.consensus.leadership.ReplicaRole.LEADER) {
                if (leader >= 0) {
                    return -1;
                }
                leader = index;
            }
        }
        return leader;
    }

    void await(BooleanSupplier condition, Duration timeout) {
        long deadline = System.nanoTime() + timeout.toNanos();
        while (System.nanoTime() < deadline) {
            Map<Long, NodeId> leadersByTerm = new HashMap<>();
            for (GroupId groupId : groups.keySet()) {
                leadersByTerm.clear();
                for (ReplicaView view : activeViews(groupId)) {
                    if (view.failure() != null) {
                        throw new AssertionError("replica failed: " + activeViews(groupId));
                    }
                    if (view.role() == io.hyperraft.consensus.leadership.ReplicaRole.LEADER) {
                        NodeId previous =
                                leadersByTerm.putIfAbsent(view.currentTerm(), view.nodeId());
                        if (previous != null && !previous.equals(view.nodeId())) {
                            throw new AssertionError(
                                    "two leaders in term "
                                            + view.currentTerm()
                                            + ": "
                                            + activeViews(groupId));
                        }
                    }
                }
            }
            if (condition.getAsBoolean()) {
                return;
            }
            LockSupport.parkNanos(Duration.ofMillis(10).toNanos());
        }
        throw new AssertionError("condition timed out; views=" + activeViews());
    }

    @Override
    public void close() {
        for (int index = 0; index < servers.length; index++) {
            stop(index);
        }
        reservedEndpoints.close();
        driver.close();
    }
}
