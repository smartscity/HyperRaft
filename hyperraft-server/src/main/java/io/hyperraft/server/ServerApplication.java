package io.hyperraft.server;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.state.SnapshotStateMachine;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.core.state.StateMachineFactory;
import io.hyperraft.observability.ServerObservability;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.replica.ReplicaRuntime;
import io.hyperraft.runtime.state.ApplyCoordinator;
import io.hyperraft.runtime.state.CommittedEntryApplier;
import io.hyperraft.runtime.state.TypedStateMachineApplier;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.server.config.TypedWriteSettings;
import io.hyperraft.server.rpc.ClientService;
import io.hyperraft.server.rpc.ClientServiceFactory;
import io.hyperraft.transport.codec.ApplicationCodecs;
import io.hyperraft.transport.codec.DefaultQueryCodec;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.AccessLevel;
import lombok.Getter;
import lombok.RequiredArgsConstructor;
import lombok.experimental.Accessors;

/**
 * Binds business code to the local hosting snapshot before recovery.
 *
 * <p>Only active typed Groups participate in queries and Snapshot capture.
 * A supplied map can describe removed Groups, but only a factory can supply
 * fresh machines when a typed Server admits new Replicas later.
 */
@RequiredArgsConstructor(access = AccessLevel.PRIVATE)
@Getter(AccessLevel.PACKAGE)
@Accessors(fluent = true)
final class ServerApplication {
    private final TypedWriteSettings writes;
    private final ReadSettings reads;
    private final ApplicationCodecs codecs;
    private final StateMachineFactory factory;
    private final Map<GroupId, StateMachine> machines;
    private final Map<GroupId, CommittedEntryApplier> appliers;

    /**
     * Binds internal apply callbacks without enabling typed request admission.
     */
    static ServerApplication untyped(Map<GroupId, CommittedEntryApplier> appliers,
                                     TypedWriteSettings writes) {
        return new ServerApplication(writes, ReadSettings.defaults(), null, null,
                Map.of(), Map.copyOf(appliers));
    }

    /**
     * Validates every supplied instance, including a configured but removed Group.
     */
    static ServerApplication fixed(Set<GroupId> hosted, Map<GroupId, StateMachine> supplied,
                                   ApplicationCodecs codecs, TypedWriteSettings writes, ReadSettings reads) {
        var machines = bind(hosted, supplied.keySet(), supplied::get);
        return typed(hosted, machines, null, codecs, writes, reads);
    }

    /**
     * Creates machines only for Groups marked typed in the durable catalog.
     */
    static ServerApplication dynamic(HostingPlan hosting, StateMachineFactory factory,
                                     ApplicationCodecs codecs, TypedWriteSettings writes, ReadSettings reads) {
        var typed = hosting.groups().stream().filter(hosting.catalog()::typed).toList();
        var machines = bind(hosting.groups(), typed, factory);
        return typed(hosting.groups(), machines, factory, codecs, writes, reads);
    }

    private static Map<GroupId, StateMachine> bind(Set<GroupId> hosted, Iterable<GroupId> typed,
                                                    StateMachineFactory source) {
        var identities = new IdentityHashMap<StateMachine, GroupId>();
        var active = new LinkedHashMap<GroupId, StateMachine>();
        for (GroupId group : typed) {
            StateMachine machine = Objects.requireNonNull(source.create(group), "StateMachine");
            if (identities.put(machine, group) != null) {
                throw new IllegalArgumentException("StateMachine instance shared by Groups");
            }
            if (hosted.contains(group)) {
                active.put(group, machine);
            }
        }
        return Map.copyOf(active);
    }

    private static ServerApplication typed(Set<GroupId> hosted, Map<GroupId, StateMachine> machines,
                                           StateMachineFactory factory, ApplicationCodecs codecs,
                                           TypedWriteSettings writes, ReadSettings reads) {
        Map<GroupId, CommittedEntryApplier> appliers = new LinkedHashMap<>();
        for (GroupId group : hosted) {
            StateMachine machine = machines.get(group);
            appliers.put(group, machine == null ? entry -> {}
                    : new TypedStateMachineApplier(machine, codecs.commands()));
        }
        return new ServerApplication(writes, reads, codecs, factory, machines, Map.copyOf(appliers));
    }

    /**
     * Keeps fixed typed admission closed even when every supplied Group was removed.
     */
    boolean allowsDynamic() {
        return codecs == null || factory != null;
    }

    Map<GroupId, SnapshotStateMachine> snapshotMachines() {
        var capable = new LinkedHashMap<GroupId, SnapshotStateMachine>();
        machines.forEach((group, machine) -> {
            if (machine instanceof SnapshotStateMachine snapshot) {
                capable.put(group, snapshot);
            }
        });
        return capable;
    }

    /**
     * Uses the same active machine set for request routing and query dispatch.
     */
    ClientService clients(ServerConfig config, Map<GroupId, ReplicaRuntime> replicas,
                          ApplyCoordinator apply, ServerObservability observability) {
        return ClientServiceFactory.create(config, machines.keySet(), replicas, machines, apply,
                writes, codecs == null ? new DefaultQueryCodec() : codecs.queries(),
                reads, factory != null, observability);
    }
}
