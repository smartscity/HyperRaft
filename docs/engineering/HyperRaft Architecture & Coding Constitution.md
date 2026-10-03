# HyperRaft Architecture & Coding Constitution

从现在开始，HyperRaft 的首要目标之一是：

> 保持代码具有长期可演进的架构质量，而不是为了快速完成功能不断向现有类堆字段、分支和方法。

任何新功能实现和重构都必须遵守下面规则。

---

# 1. Design Before Code

禁止拿到需求后直接开始修改代码。

开始实现前必须先输出：

```text
1. 本次变化涉及哪些领域对象
2. 每个对象的唯一职责
3. 哪些对象拥有状态
4. 哪些对象只负责 orchestration
5. 哪些地方是稳定接口
6. 哪些地方是真正的扩展点
7. 对现有类的字段数量和职责是否会继续增加
8. 是否应该新增对象而不是继续修改已有大类
```

先确定对象模型，再写代码。

---

# 2. State Belongs to Objects

禁止把相关状态散落在 Runtime / Coordinator 中。

错误：

```java
long currentTerm;
NodeId votedFor;
VotePhase phase;
long electionRound;
long proposedTerm;
Set<NodeId> granted;
Map<Long, PendingVote> pendingVotes;
long electionDeadlineNanos;
```

然后由一个巨大 `ReplicaRuntime` 操作所有字段。

应该优先收敛为具有明确语义的对象，例如：

```text
ElectionContext
ElectionRound
LeaderState
ReplicationSession
ReadIndexSession
ReplicaLifecycle
```

对象应拥有自己的 invariant 和状态转换。

例如：

```java
election.beginPreVote(...)
election.beginElection(...)
election.grant(...)
election.stepDown(...)
```

而不是外层：

```java
phase = ...
currentTerm = ...
granted.clear()
pendingVotes.clear()
leaderId = null
...
```

到处修改字段。

原则：

> Data and behavior that change together should live together.

---

# 3. Runtime Is an Orchestrator

`ReplicaRuntime`、`HyperRaftServer` 等 Runtime 类只能负责：

```text
receive event
delegate
coordinate components
publish result
lifecycle orchestration
```

它们不应该自己实现：

```text
Election algorithm
Replication progress algorithm
ReadIndex state machine
Storage state machine
Query scheduling
Metrics aggregation
Protocol encoding
```

目标结构：

```text
ReplicaRuntime
    |
    +-- ElectionController
    +-- ReplicationController
    +-- ReadController
    +-- ReplicaLifecycle
    +-- ReplicaState
```

Runtime 本身应该非常容易阅读。

理想状态：

```java
onVote(...)
onReplication(...)
onTimeout(...)
append(...)
```

每个方法主要是：

```text
validate
delegate
coordinate
```

而不是几十行状态操作。

---

# 4. Composition Root Must Be Separate

`HyperRaftServer` 不应该同时负责：

```text
创建 Transport
创建 Storage
创建 Replica
创建 ApplyCoordinator
组装 StateMachine
组装 Codec
处理 Client Request
管理 Metrics
提供 Diagnostics
管理 Lifecycle
```

建立明确的 Composition Root，例如：

```text
ServerAssembler
ReplicaFactory
StorageFactory
TransportFactory
TypedRuntimeFactory
```

最终：

```java
HyperRaftServer server =
        ServerAssembler.assemble(config, application);
```

`HyperRaftServer` 本身只管理已经组装好的组件生命周期。

---

# 5. Prefer Rich Domain Objects

不要让实体只是：

```java
record Xxx(...)
```

然后所有行为放到 Service / Runtime 中。

如果行为天然属于该对象，应放回对象。

例如：

```text
ReplicationProgress
```

应该自己支持：

```java
advance(...)
rewind(...)
nextIndex()
matchIndex()
```

而不是外面不停：

```java
progressMap.get(node).set...
```

例如：

```text
ElectionRound
```

应该自己判断：

```text
accepts(response)
hasQuorum()
grant(node)
isExpired()
```

不要让 `ReplicaRuntime` 负责解释所有字段。

---

# 6. Collections Should Have Domain Meaning

禁止大量：

```java
Map<NodeId, Xxx>
Map<Long, Xxx>
Set<NodeId>
ArrayBlockingQueue<Object>
```

直接长期存在于业务核心类。

如果一个 Collection 有业务规则，应包装成领域对象。

例如：

```text
PendingVotes
ReplicationPeers
PendingWrites
PendingReads
ReplicaSet
```

而不是：

```java
Map<Long, PendingVote>
Map<NodeId, PendingReplication>
Set<NodeId> granted
```

然后由外围代码手工维护 invariant。

---

# 7. Avoid Primitive Obsession

不要让：

```text
long requestId
long deadlineNanos
long round
int stripe
String status
```

在大量方法之间漂移。

如果多个值共同表达一个概念，应封装。

例如：

```text
ReadDeadline
ReadRound
RequestId
ExecutionStripe
ReplicaFailure
```

不是要求所有 primitive 都包装。

原则：

> Primitive becomes a value object when it carries domain rules or repeatedly travels with related values.

---

# 8. Use Design Patterns Only for Real Variation

鼓励：

### Strategy

不同策略：

```text
ElectionPolicy
CommitPolicy
PlacementPolicy
RetryPolicy
```

### Factory

复杂对象创建：

```text
ReplicaFactory
TransportFactory
StorageFactory
```

### State

真正存在生命周期状态机时：

```text
ElectionState
ReplicaLifecycle
RebalanceState
```

### Adapter

隔离技术实现：

```text
AeronPeerTransport
FileLogStorage
TypedStateMachineApplier
```

### Template Method / Pipeline

固定流程、部分步骤变化时使用。

### Builder

配置复杂、可选项较多的 API。

禁止为了“用了设计模式”而制造：

```text
Manager
Processor
Handler
Helper
Utils
Service
Coordinator
Engine
```

没有明确领域职责的空泛类。

---

# 9. No Generic Dumping Ground Classes

以下名称出现时必须特别审查：

```text
Manager
Utils
Helper
Processor
Handler
Context
Coordinator
Runtime
Service
```

这些名称不是禁止。

但必须回答：

> 这个类具体拥有什么领域职责？

如果回答只是：

```text
“负责处理各种 XXX”
```

说明职责可能过宽。

---

# 10. Constructor Dependency Gate

一个类 constructor 依赖不断增加，通常意味着职责正在扩大。

软限制：

```text
<= 5 important collaborators
```

超过时必须重新检查职责。

不要用：

```text
Dependencies
Context
Environment
EverythingHolder
```

这种对象把 15 个依赖包装起来绕过限制。

---

# 11. Field Count Gate

一个核心类如果拥有大量 mutable fields，需要架构审查。

特别关注：

```text
> 10 mutable state fields
```

这通常意味着：

```text
多个状态机
多个生命周期
多个领域职责
```

被塞到了一个对象中。

不是机械按行数拆类。

应该按照：

```text
state ownership
invariant
lifecycle
change reason
```

拆分。

---

# 12. Method Size Gate

核心业务方法原则上：

```text
<= 30~40 lines
```

超过后检查：

- 是否混合多个阶段
- 是否混合 validation / mutation / persistence / network
- 是否应该形成领域方法
- 是否应该拆出 Strategy / State transition

不要为了行数机械提取：

```java
private void part1()
private void part2()
private void part3()
```

这种没有语义的函数。

拆出来的方法必须有明确领域名称。

---

# 13. One Reason to Change

一个类应该有清晰的 change reason。

例如：

```text
ElectionController

变化原因：
Raft election protocol changes
```

而不是同时因为：

```text
Election 改了
Storage 改了
Aeron 改了
ReadIndex 改了
Metrics 改了
```

都需要修改同一个类。

---

# 14. Separate Policy From Mechanism

例如：

```text
ElectionPolicy
```

决定：

```text
是否应该 grant vote
```

Runtime 决定：

```text
何时接收到 Vote
如何发送 response
```

Transport 决定：

```text
bytes 如何送过去
```

Storage 决定：

```text
如何持久化
```

不要混在同一层。

---

# 15. Separate Domain From Infrastructure

禁止：

```text
Consensus
    import Aeron
```

禁止：

```text
Domain
    import FileChannel
```

禁止：

```text
StateMachine
    import transport objects
```

技术实现只能向领域抽象适配。

---

# 16. Avoid Boolean-driven Behavior Explosion

出现：

```java
if (leader)
if (preVote)
if (sync)
if (local)
if (typed)
if (retry)
```

大量交叉组合时，停止继续加条件。

优先考虑：

```text
Strategy
State
polymorphism
separate command object
```

特别避免：

```java
method(..., boolean a, boolean b, boolean c)
```

---

# 17. Lifecycle Must Be Explicit

有：

```text
start
running
stop
failed
recovering
```

的组件，应明确生命周期对象或状态。

不要用多个：

```java
boolean running;
boolean closed;
boolean started;
String failure;
```

互相组合表达生命周期。

优先：

```text
LifecycleState
```

例如：

```text
NEW
STARTING
RUNNING
FAILED
STOPPING
STOPPED
```

---

# 18. Error Must Have Type

禁止核心代码大量：

```java
throw new IllegalStateException("NOT_LEADER");
throw new IllegalStateException("TIMEOUT");
throw new IllegalStateException("BACKPRESSURE");
```

领域错误应逐步收敛到明确类型：

```text
NotLeaderException
BackpressureException
ReadTimeoutException
ApplyFailedException
RecoveryRequiredException
```

或者统一：

```text
HyperRaftException(ErrorCode)
```

错误码和错误语义属于模型。

不要通过解析字符串判断错误。

---

# 19. Metrics Must Not Pollute Domain State

禁止一个核心协议类不断增加：

```java
AtomicLong xxxCount
AtomicLong yyyCount
AtomicLong zzzCount
```

如果 metrics 数量增长，应提供：

```text
ReplicaMetrics
TransportMetrics
ApplyMetrics
```

领域代码只：

```java
metrics.replicationSent(...)
```

不要让几十个 AtomicLong 淹没核心状态。

---

# 20. Diagnostics Must Be Separate From Mutation

不要为了诊断在核心类增加几十个：

```java
public long xxxCount()
public int pendingXxx()
public XxxView xxxView()
```

优先建立只读：

```text
ReplicaDiagnostics
ApplyDiagnostics
TransportDiagnostics
```

或 Snapshot/View 对象。

---

# 21. Queues Must Have Ownership

禁止：

```java
ArrayBlockingQueue<Object>
```

然后：

```java
if (work instanceof QueryWork)
else cast ApplyGroup
```

这种弱类型事件队列持续扩张。

应该有清晰的：

```text
StateWork
    ApplyWork
    QueryWork
```

或者将不同调度职责拆开。

队列容量、backpressure、消费者 ownership 必须明确。

---

# 22. Protocol Handlers Must Be Dispatchable

禁止一个类长期维护：

```java
switch(message.type()) {
    VOTE
    VOTE_RESULT
    REPLICATION
    REPLICATION_RESULT
    ...
}
```

随着协议增长继续无限扩展。

达到明显复杂度后，应形成：

```text
PeerMessageDispatcher
VoteHandler
ReplicationHandler
```

或者清晰的协议 handler registry。

不要过早做反射式 Registry。

保持类型安全、静态清晰。

---

# 23. No Feature Flags Inside Core Architecture

如果一个类因为阶段演进出现：

```text
if typedGroups
if queryEnabled
if snapshotEnabled
if recoveryEnabled
```

不要继续堆。

把可选 subsystem 在 assembly 阶段组合。

Core 对象收到的应该是已经组装好的 collaborator。

---

# 24. Architecture First Refactoring Rule

重构不是：

```text
把一个 800 行类拆成 8 个 100 行类
```

真正目标是：

```text
每个状态有唯一 owner
每个 invariant 有唯一维护者
每个流程有清晰协作者
每个扩展点有稳定 contract
```

---

# 25. Tests Must Follow Architecture

重构期间：

```text
现有 Integration Tests
```

全部继续作为行为门禁。

禁止为了让测试通过保留错误架构。

也禁止为了重构大量修改测试语义。

允许：

```text
测试 API 因合理内部重构做最小调整
```

但功能行为必须保持。

---

# 26. No New Features During Architecture Refactoring

本轮 Architecture Refactoring：

禁止新增：

```text
Snapshot
Recovery
Membership
Placement
Rebalance
新 Read 模式
新的 Performance Optimization
```

只允许：

```text
architecture
responsibility
naming
state ownership
dependency direction
clean implementation
```

---

# 27. Repository-wide Audit

在修改代码前扫描所有 production Java 文件。

按以下类别输出问题：

```text
A. Responsibility overload
B. State ownership violation
C. Primitive obsession
D. Collection-as-domain-model
E. Boolean / switch explosion
F. Cross-layer dependency
G. Lifecycle ambiguity
H. Error-string programming
I. Metrics pollution
J. Diagnostic pollution
K. Queue ownership problems
L. Construction / assembly pollution
M. Duplicate protocol logic
N. Wrong abstraction
O. Missing abstraction
P. Unnecessary abstraction
```

每项：

```text
P0
P1
P2
```

排序。

先输出审计报告。

不要立即修改。

---

# 28. Refactoring Plan

审计完成后建立 refactoring batches。

推荐：

```text
Batch 1
ReplicaRuntime domain decomposition

Batch 2
Server assembly / lifecycle

Batch 3
Apply / Query state execution

Batch 4
Transport internals

Batch 5
Error model / diagnostics / metrics

Batch 6
remaining repository cleanup
```

每个 Batch：

```text
1. 修改前说明目标对象模型
2. 实施重构
3. ./gradlew clean build
4. 全部 Integration Tests PASS
5. 输出前后职责变化
6. 停止，等待下一 Batch
```

禁止一次重写全仓。

---

# 29. Hard Rule

以后任何新增功能，如果需要：

```text
向一个已有核心类新增超过 3 个 mutable fields
```

或者：

```text
新增超过 3 个独立职责方法
```

必须先暂停编码并重新设计对象边界。

不要继续往类里堆。

---

# 30. Final Quality Goal

HyperRaft 的代码应该达到：

```text
打开一个类
能够在 30 秒内回答：

这个类负责什么？
它拥有哪个状态？
它维护哪个 invariant？
它依赖谁？
谁依赖它？
它为什么会发生变化？
```

如果回答不了：

继续重构。

目标不是“代码能跑”。

目标是：

> 代码结构本身能够解释系统设计。