# Spring Boot Starter

Current Typed Write MVP auto-configuration accepts one `StateMachine` Bean for a single Group, or a `StateMachineFactory` Bean for multiple Groups. A `CommandCodec` Bean is optional; otherwise `DefaultCommandCodec` is used. The broader payload registration, Query, and recovered StateMachine assembly below remain later-phase design.

The optional `io.hyperraft.spring.boot` module owns property binding, `HyperRaftAutoConfiguration`, lifecycle integration, and `HyperRaftMeterBinder`. The application supplies one `StateMachineFactory` Bean and `PayloadCodec<?>` Beans for its concrete Command/Query/query-result types. Auto-configuration resolves a local `ClusterId` and `Node`, `HyperRaftDiscovery` with Registry topology, fixed `StorageConfig`, default Aeron `TransportConfig`, and the Server's other stable configuration, then calls `HyperRaftServer.create(ServerConfig, StateMachineFactory, Collection<PayloadCodec<?>>)` once. Desired Placement remains with Control Plane `GroupManagement`.

`HyperRaftProperties` binds only the stable YAML inputs. `HyperRaftLifecycle` starts the Server after assembly and closes it when the Spring context stops. Auto-configuration fails if the required factory Bean, local identity, Discovery, or supplied codec registrations are inconsistent or colliding. An unregistered concrete business payload fails its affected RPC. Payload codecs are Beans, not YAML properties. Configured GroupIds alone cannot bootstrap empty local storage; first creation requires explicit authorization and complete deterministic inputs.

For local one-Cluster development, configured GroupIds and the five configured Nodes are inputs to authorized initial Group creation. For multiple Clusters, `GroupManagement` needs the complete topology from the Control Plane, registry, or topology configuration; the Starter never computes or publishes a competing placement algorithm. It starts and stops the Server with the Spring context, binds internal HyperRaft metrics to Spring's `MeterRegistry`, and delegates HTTP export to Actuator.

The [ordinary property contract](../../03-Configuration/09-Spring-Boot-Starter.md) and [Server API](../10-Server/01-Server.md) own the exact user input and creation signatures. No Spring type crosses into Core, Runtime, Consensus, Transport, or Storage.

The current `ServerConfigurationMapper` is the configuration assembly entry.
`DiscoveryPropertiesMapper`, `GroupPropertiesMapper`, and `AeronPropertiesMapper`
own peer conversion, explicit/legacy membership conversion, and transport defaults
respectively. These package-private adapters perform validation without starting
resources; all existing external property names remain unchanged.
