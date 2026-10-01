# 04.09 hyperraft-client

## Responsibility

Owns the application-facing and control-facing HyperRaft Client SDK.

## Package Layout

```text
io.hyperraft.client
├── HyperRaftClient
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
