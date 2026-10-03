package io.hyperraft.integration;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.identity.NodeId;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.runtime.state.CommittedEntryApplier;
import io.hyperraft.server.HyperRaftServer;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.server.config.TypedWriteSettings;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.codec.DefaultCommandCodec;
import io.hyperraft.transport.codec.DefaultQueryCodec;
import io.hyperraft.transport.codec.QueryCodec;

import java.util.HashMap;
import java.util.Map;
import java.util.function.BiFunction;

/** Fixture creation strategy; the harness owns topology and lifecycle only. */
interface HarnessServerFactory {
    HyperRaftServer create(ServerConfig config, NodeId node);

    static HarnessServerFactory untyped(
            BiFunction<NodeId, GroupId, CommittedEntryApplier> factory, int stripes) {
        return (config, node) -> {
            Map<GroupId, CommittedEntryApplier> appliers = new HashMap<>();
            config.groups()
                    .keySet()
                    .forEach(group -> appliers.put(group, factory.apply(node, group)));
            return HyperRaftServer.create(config, appliers, stripes);
        };
    }

    static HarnessServerFactory typed(
            BiFunction<NodeId, GroupId, StateMachine> factory,
            CommandCodec commands,
            QueryCodec queries,
            TypedWriteSettings writes,
            ReadSettings reads) {
        return (config, node) -> {
            Map<GroupId, StateMachine> machines = new HashMap<>();
            config.groups()
                    .keySet()
                    .forEach(group -> machines.put(group, factory.apply(node, group)));
            return HyperRaftServer.createTyped(
                    config,
                    machines,
                    commands == null ? new DefaultCommandCodec() : commands,
                    queries == null ? new DefaultQueryCodec() : queries,
                    writes == null ? TypedWriteSettings.defaults() : writes,
                    reads == null ? ReadSettings.defaults() : reads);
        };
    }
}
