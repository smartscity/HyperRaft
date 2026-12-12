# 04.09 hyperraft-client

Owns the application Client facade, request admission/completion, bootstrap
routing, bounded Leader hints, retry policy and the current Aeron RPC channel.
`ClientOperations` and its exchanges own credits, deadlines and terminal
futures. `ClientSession` owns the channel, RPC poller and result delivery
lifecycle. The separate ControlClient owns bounded Admin RPC. Both clients
use the internal request sequence and bounded delivery adapter, with separate
workers and credits per Client. Discovery supplies topology, not live
Raft membership or authoritative Group moves.

The [Client class design](../05-Code-Level-Design/09-Client/01-Client.md) owns
the builder, typed execute/query and timeout contracts. Client currently has
a direct Transport-Aeron dependency; the [Package Map](13-Package-Map.md)
lists all direct project edges. A generic TransportClient connection cache is
a retained proposal. The four test-hook/forwarding methods were removed under
the [explicit approval](../engineering/v1.0-DESIGN_CHANGE_REQUIRED-Client-Test-Hooks.md);
fault injection belongs to integration-test callbacks.

## Retained earlier design text

The material below is preserved for traceability. Where it differs from the
current implementation described above, it is historical or proposed design,
not the current API or evidence of implementation approval. This alignment
does not approve a future design or Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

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

`ClientRouter` owns dynamic Group-to-Cluster and Group-local Leader/Follower/Learner routing state. It selects a target Node for each request type and `ReadConsistency`, using Registry only to validate topology; it does not establish connections or send messages. `ConnectionManager` owns the cache, reuse, reconnect decisions, and lifecycle for active Node connections and their associated `RpcClient` instances. `TransportClient.connect(Endpoint)` only creates a connection; `RpcClient` encodes and sends requests over that connection and matches responses. When a Group moves, Router updates the Group's current Cluster and Replica selection atomically; Registry topology and existing connections need not be rebuilt if the destination Nodes already exist. A missing current Group assignment, eligible Replica, or active connection fails closed.

`HyperRaftClient.create(HyperRaftDiscovery, TransportConfig, Collection<PayloadCodec<?>>)` receives application codecs directly and selects the single active `TransportProvider<C extends TransportConfig>` whose `name()` matches `TransportConfig.provider()`. It builds one `ProtocolCodec`, which includes framework Core payload codecs; duplicate type IDs or Java types fail creation. `start()` establishes registered Node connections through `ConnectionManager` before traffic; requests reuse them. The public API has no extra Client configuration or route DTO. Aeron stream/MTU settings remain local Transport configuration, not Node or Registry fields.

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

</details>
