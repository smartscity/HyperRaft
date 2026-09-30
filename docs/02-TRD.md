# HyperRaft TRD

## 设计目标

HyperRaft 学习：

**Raft/JRaft**
- Election / Vote
- Replication
- Commit
- Membership
- Snapshot
- Recovery
- Linearizable Read

**Aeron**
- Single Writer
- Agent
- Bounded Queue
- Preallocation
- Flyweight
- Low Allocation
- Batch
- Sequential IO
- Explicit Backpressure

## Core

Core 是纯 Raft 领域与算法层。

```text
Input
  ↓
Consensus
  ↓
Election / Replication / Commit / Read
  ↓
  ↓
ReplicaAgent dispatch
```

Core 只回答：

> 根据当前 Raft 状态和输入，下一步应该做什么？

Core 不执行 IO/线程/Transport/Storage/Snapshot 文件操作。

## Runtime

Runtime 通过 Agent 执行 Core 产生的 Plan。

```text
Ingress
  ↓
ReplicaAgent
  ↓
Consensus
  ↓
  ↓
ReplicaAgent
  ├→ Storage
  ├→ Transport
  ├→ State
  └→ Snapshot
```

## Codec

Core != Codec。

```text
Core  = semantic domain + protocol algorithms
Codec = semantic model ↔ physical bytes
```

Core 不依赖 Codec。

详细定义：

- 术语：`03-Ubiquitous-Language.md`
- Domain：`04-Domain-Model.md`
- Package：`05-Package-Architecture.md`
- Class：`06-Class-Design.md`
- Thread：`07-Thread-Model.md`
- Performance：`08-Performance.md`
- Correctness：`09-Correctness.md`
