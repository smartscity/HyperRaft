# 04.09 hyperraft-client

## Responsibility

Owns the application-facing and control-facing HyperRaft Client SDK.

## Package Layout

```text
io.hyperraft.client
├── HyperRaftClient
├── ClientConfig
│
├── routing
│   └── GroupRouter
│
├── retry
│   └── RetryPolicy
│
└── control
    └── ControlClient
```

## Boundary

Does not contain:

```text
Business StateMachine logic
Consensus implementation
Server Runtime logic
Transport-specific implementation
Request / Response definitions
```

`HyperRaftClient` is the primary application-facing entry point.

`io.hyperraft.discovery.NodeDiscovery` answers where Nodes are by returning Core `Node(NodeId, Endpoint)` values. `ConfigNodeDiscovery` reads locally configured Nodes; future registry-backed implementations belong to independent Discovery adapter modules. Discovery configuration belongs to those implementations and never enters TransportConfig.

`ClientConfig` contains `ClusterId`, shared `NodeDiscovery`, and `TransportConfig`. `HyperRaftClient.create(ClientConfig)` uses Discovery to supply Nodes to `GroupRouter`, then selects the single active `TransportProvider<C extends TransportConfig>` whose `name()` matches `TransportConfig.provider()` before creating a `TransportClient` with the provider's concrete config type. Discovery does not map `GroupId` to a Leader; that remains `GroupRouter`'s responsibility. The routed address is always the shared Core Endpoint. No Aeron stream/MTU settings belong in Node.

Outbound operations use the shared protocol envelope:

```text
Request<Command>
Request<Query<?>>
Request<MembershipChange>
```

Responses use:

```text
Response<T>
```

`ControlClient` provides management operations used by the Control Plane.

Its `MembershipChange` request type is `io.hyperraft.core.membership.command.MembershipChange`.

## Dependencies

```text
hyperraft-client
├── hyperraft-core
├── hyperraft-discovery
├── hyperraft-transport
└── hyperraft-tools
```
