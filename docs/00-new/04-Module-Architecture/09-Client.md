# 04.09 hyperraft-client

## Responsibility

Owns the application-facing and control-facing HyperRaft Client SDK.

## Package Layout

```text
io.hyperraft.client
├── HyperRaftClient
├── ClientConfig
│
├── discovery
│   ├── NodeDiscovery
│   └── ConfigNodeDiscovery
│
├── routing
│   ├── GroupRouter
│   └── LeaderRouter
│
├── retry
│   └── RetryPolicy
│
├── session
│   └── ClientSession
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

`NodeDiscovery` answers where Nodes are by returning Core `Node(NodeId, Endpoint)` values. `ConfigNodeDiscovery` reads locally configured Nodes; future registry-backed implementations may be named `NacosNodeDiscovery`, `EtcdNodeDiscovery`, or `ConsulNodeDiscovery` within this package. Discovery configuration stays here and never enters TransportConfig.

`ClientConfig` contains `ClusterId`, `NodeDiscovery`, and `TransportConfig`. `HyperRaftClient.create(ClientConfig)` uses discovery to supply Nodes to `GroupRouter`, then uses the single installed compatible `TransportProvider` to create a `TransportClient`. The routed address is always the shared Core Endpoint. No Aeron stream/MTU settings belong in Node.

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

## Dependencies

```text
hyperraft-client
├── hyperraft-core
├── hyperraft-transport
└── hyperraft-tools
```
