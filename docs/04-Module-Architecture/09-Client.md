# 04.09 hyperraft-client

## Responsibility

Owns the application-facing and control-facing HyperRaft Client SDK.

## Package Layout

```text
io.hyperraft.client
├── HyperRaftClient
├── ClientRouter          (internal)
├── ConnectionManager     (internal)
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

`io.hyperraft.discovery.HyperRaftDiscovery` returns a Registry snapshot of Cluster/Node topology, Node Endpoints, and Transport provider names. It does not publish current Group assignments, Replica roles, or live connections. Future registry-backed implementations belong to independent Discovery adapter modules; their configuration never enters TransportConfig.

`ClientRouter` owns dynamic Group-to-Cluster and Group-local Leader/Follower/Learner routing state. It selects a target Node for each request type and `ReadConsistency`, using Registry only to validate topology; it does not establish connections or send messages. `ConnectionManager` owns the cache, reuse, reconnect decisions, and lifecycle for active Node connections. `TransportClient.connect(Endpoint)` only creates a connection; `Connection` sends over it. When a Group moves, Router updates the Group's current Cluster and Replica selection atomically; Registry topology and existing connections need not be rebuilt if the destination Nodes already exist. A missing current Group assignment, eligible Replica, or active connection fails closed.

`HyperRaftClient.create(HyperRaftDiscovery, TransportConfig)` selects the single active `TransportProvider<C extends TransportConfig>` whose `name()` matches `TransportConfig.provider()`. `start()` establishes registered Node connections through `ConnectionManager` before traffic; requests reuse them. The public API has no extra Client configuration or route DTO. Aeron stream/MTU settings remain local Transport configuration, not Node or Registry fields.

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
