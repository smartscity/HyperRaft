package io.hyperraft.spring.boot;

import io.hyperraft.core.identity.GroupId;
import io.hyperraft.core.membership.model.GroupMembership;
import io.hyperraft.core.state.StateMachine;
import io.hyperraft.core.state.StateMachineFactory;
import io.hyperraft.server.HyperRaftServer;
import io.hyperraft.server.config.ServerConfig;
import io.hyperraft.transport.codec.CommandCodec;
import io.hyperraft.transport.codec.QueryCodec;
import io.hyperraft.runtime.config.ReadSettings;
import io.hyperraft.server.config.TypedWriteSettings;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;

import java.util.LinkedHashMap;
import java.util.Map;

@AutoConfiguration
@ConditionalOnProperty(prefix = "hyperraft.cluster", name = "id")
@EnableConfigurationProperties(HyperRaftProperties.class)
public class HyperRaftAutoConfiguration {
    @Bean
    @ConditionalOnMissingBean
    public HyperRaftServer hyperRaftServer(
            HyperRaftProperties properties,
            ObjectProvider<StateMachine> stateMachine,
            ObjectProvider<StateMachineFactory> stateMachineFactory,
            ObjectProvider<CommandCodec> commandCodec,
            ObjectProvider<QueryCodec> queryCodec) {
        ServerConfig config = new ServerConfigurationMapper().map(properties);
        Map<GroupId, GroupMembership> groups = config.groups();
        StateMachine machine = stateMachine.getIfAvailable();
        StateMachineFactory factory = stateMachineFactory.getIfAvailable();
        if (machine != null && factory != null) {
            throw new IllegalArgumentException(
                    "configure StateMachine or StateMachineFactory, not both");
        }
        if (machine == null && factory == null) {
            return HyperRaftServer.create(config);
        }
        Map<GroupId, StateMachine> machines = new LinkedHashMap<>();
        if (machine != null) {
            if (groups.size() != 1) {
                throw new IllegalArgumentException("multiple Groups require StateMachineFactory");
            }
            machines.put(groups.keySet().iterator().next(), machine);
        } else {
            for (GroupId groupId : groups.keySet()) {
                machines.put(groupId, factory.create(groupId));
            }
        }
        return HyperRaftServer.createTyped(
                config,
                machines,
                commandCodec.getIfAvailable(),
                queryCodec.getIfAvailable(),
                TypedWriteSettings.defaults(),
                ReadSettings.defaults());
    }

    @Bean
    @ConditionalOnMissingBean
    public HyperRaftLifecycle hyperRaftLifecycle(HyperRaftServer server) {
        return new HyperRaftLifecycle(server);
    }
}
