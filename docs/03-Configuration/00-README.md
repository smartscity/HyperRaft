# HyperRaft configuration

## Current implemented entry points

ServerConfig holds ClusterId, local Node, a nonempty bootstrap Group/Membership
map, Discovery, Election, Transport, Storage, ObservationSettings and CodecFormat. Durable
effective membership controls recovered Groups; topology is not membership
authority. A future bootstrap-free ServerConfig is not the current API.

Use [Cluster/Node](02-Cluster-And-Node.md), [Transport](07-Transport.md),
[StateMachine](08-StateMachine.md), [application Codec](12-Application-Codec.md)
and [Spring properties](09-Spring-Boot-Starter.md)
for current bindings. The [Server contract](../05-Code-Level-Design/10-Server/01-Server.md)
owns Java signatures. [Control Plane](10-Control-Plane.md) and [MGT](11-MGT.md)
have separate deployment inputs. Desired placement remains distinct from Raft
membership and Leader election.

[Topology and protection](13-Topology-And-Protection.md) describes the optional
Control `governance.multiCenter` inventory and per-Group three-zone policies.
Independent-Cluster DR and Region-loss protection remain design proposals.

## Retained earlier design text

The material below is preserved for traceability. Where it differs from the
current implementation described above, it is historical or proposed design,
not the current API or evidence of implementation approval. This alignment
does not approve a future design or Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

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
        StateMachineFactory stateMachineFactory,
        Collection<PayloadCodec<?>> applicationPayloadCodecs);
```

The application supplies codecs for its concrete Command/Query/query-result payloads; [Transport RPC](../05-Code-Level-Design/06-Transport/03-Message-Codec-Handler.md) owns their contract. Spring Boot is only an assembly adapter.

</details>
