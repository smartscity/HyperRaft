# hyperraft-spring-boot-starter

## Responsibility

The optional `io.hyperraft.spring.boot` adapter binds stable Spring properties, resolves `ClusterId`, local `Node`, and configured logical GroupIds, assembles Discovery and Storage, injects the application `StateMachineFactory` Bean, creates `HyperRaftServer`, manages its lifecycle, and binds internal metrics to Spring's `MeterRegistry`. Control Plane `GroupManagement` computes desired Placement; the Starter does not pass it into Core or `ServerConfig`. Its [configuration contract](../03-Configuration/09-Spring-Boot-Starter.md) is the source of truth.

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
