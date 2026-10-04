# 03 Configuration

## Goal

Define the stable external configuration boundary of HyperRaft before reading module architecture, code-level design, and runtime flows.

The configuration model must reflect the final Multi-Raft-Group topology:

```text
Configured GroupIds
        ↓
Control Plane desired Group Placement
        ↓
authorized initial Membership / MembershipChange
        ↓
effective Membership
        ↓
Group Replica Nodes
        ↓
Raft Election
        ↓
Group-local Leader
```

Configuration describes stable deployment inputs.

It must not encode runtime Raft state such as Leader, term, Membership transition state, commitIndex, or appliedIndex.

## Directory

```text
03-Configuration
├── 00-README.md
├── 01-Configuration-Principles.md
├── 02-Cluster-And-Node.md
├── 03-Logical-Groups.md
├── 04-Group-Placement.md
├── 05-Discovery.md
├── 06-Storage.md
├── 07-Transport.md
├── 08-StateMachine.md
├── 09-Spring-Boot-Starter.md
├── 10-Control-Plane.md
└── 11-MGT.md
```

## Stable Configuration Boundary

The ordinary user-facing configuration should contain only stable inputs:

```text
Cluster identity
Node identity
Node Endpoint
Configured GroupIds
Discovery / topology source
Storage root
```

Implementation-sensitive tuning remains internal or advanced:

```text
Election timing
Heartbeat interval
ReadIndex batching
ReadIndex backpressure
Aeron stream IDs
Aeron MTU
thread counts
RingBuffer sizes
internal queues
```

Runtime state is never configuration:

```text
Leader
Follower
Learner role
term
votedFor
Membership
commitIndex
appliedIndex
```

## Core Server Entry

Core remains framework-neutral:

```java
HyperRaftServer.create(
        ServerConfig config,
        StateMachineFactory stateMachineFactory);
```

Spring Boot is only an assembly adapter.
