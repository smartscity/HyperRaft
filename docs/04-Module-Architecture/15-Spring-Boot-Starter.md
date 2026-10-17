# hyperraft-spring-boot-starter

## Responsibility

The optional `io.hyperraft.spring.boot` adapter binds current Spring
properties, maps Node/Group/peer topology to `ServerConfig`, selects the
existing `HyperRaftServer.create` or `createTyped` overload, and starts/closes
the Server with the Spring context. It does not own Placement, Raft rules,
Aeron channels, Storage formats, or a separate metrics exporter.

`HyperRaftAutoConfiguration` accepts either one `StateMachine` Bean for a
single Group or one Core `StateMachineFactory` Bean for any configured Groups;
not both. Without either Bean it assembles a Raft-only Server. The mappers
`DiscoveryPropertiesMapper`, `GroupPropertiesMapper`,
`AeronPropertiesMapper`, and `ServerConfigurationMapper` translate properties
before runtime resource creation. `HyperRaftLifecycle` owns Spring lifecycle
integration. There is no current `HyperRaftMeterBinder` type.

## Dependencies

The direct Gradle project dependencies are Discovery, Server, and
Transport-Aeron. No lower-level module depends on Spring. The
[Package Map](13-Package-Map.md) owns the dependency direction and the
[configuration document](../03-Configuration/09-Spring-Boot-Starter.md)
owns the external property schema.


## Retained earlier design text

The material below is retained for traceability. Current implementation facts
above take precedence; retaining a sketch does not approve or implement it,
and this alignment does not declare Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

# hyperraft-spring-boot-starter

## Responsibility

The optional `io.hyperraft.spring.boot` adapter binds stable Spring properties, resolves `ClusterId`, local `Node`, and configured logical GroupIds, assembles Discovery and Storage, injects the application `StateMachineFactory` Bean and its `PayloadCodec<?>` Beans, creates `HyperRaftServer`, manages its lifecycle, and binds internal metrics to Spring's `MeterRegistry`. Control Plane `GroupManagement` computes desired Placement; the Starter does not pass it into Core or `ServerConfig`. Its [configuration contract](../03-Configuration/09-Spring-Boot-Starter.md) is the source of truth.

```text
io.hyperraft.spring.boot
├── HyperRaftProperties
├── HyperRaftAutoConfiguration
├── HyperRaftLifecycle
└── HyperRaftMeterBinder
```

It does not implement Placement, Raft election, membership changes, leader balancing, ReadIndex, Aeron internals, or a metrics exporter. Spring Boot Actuator owns exporter configuration. Core, Runtime, and Server do not depend on Spring.

## Dependencies

See [Package Map](13-Package-Map.md). This module depends outward on Server and its shared configuration contracts; no lower-level module depends on the Starter.

</details>
