# HyperRaft Design Pattern First Policy

从现在开始，HyperRaft 的实现遵循：

> **Pattern First, not Conditional First.**

遇到新的需求或现有复杂代码时，不允许默认选择：

```text
加字段
加 boolean
加 if/else
加 switch
加 Map
加 Queue
加一个 private method
```

然后继续堆到原有类中。

必须首先判断：

> 当前问题是否已经对应一个成熟设计模式？

---

# 1. Default Rule

对于任何非简单修改，编码前必须输出：

```text
Pattern Candidates
```

至少检查：

```text
State
Strategy
Factory
Abstract Factory
Builder
Adapter
Facade
Command
Template Method
Chain of Responsibility
Decorator
Composite
Observer
Specification
Policy Object
Value Object
```

不是要求强行使用所有模式。

但是：

> **只要问题已经明显匹配某个模式，默认采用该模式。**

如果 Codex 决定不用，必须说明：

```text
Why pattern was rejected
```

不能因为：

```text
“直接写 if 比较快”
“少一个类”
“当前能跑”
```

而拒绝。

---

# 2. State Pattern Trigger

出现以下任一情况：

```text
3 个以上状态
状态之间存在合法转换
不同状态处理同一事件方式不同
大量 role/status/phase if/switch
```

默认考虑：

```text
State Pattern
```

例如：

```text
Follower
PreCandidate
Candidate
Leader
```

不要默认：

```java
if (role == FOLLOWER) {
    ...
} else if (role == LEADER) {
    ...
}
```

散布在几十个方法中。

优先考虑：

```text
ReplicaState
    ├── FollowerState
    ├── CandidateState
    └── LeaderState
```

或者：

```text
ElectionStateMachine
```

如果最终不采用经典 State Pattern，也必须保证：

> 状态转换规则集中在唯一对象中。

---

# 3. Strategy Pattern Trigger

出现：

```text
根据配置选择不同算法
根据 Policy 决定行为
未来明确存在多种实现
```

默认：

```text
Strategy
```

例如：

```text
ElectionPolicy
CommitPolicy
RetryPolicy
PlacementPolicy
ReadPolicy
StorageSyncPolicy
```

禁止长期写成：

```java
if (mode == A) {
} else if (mode == B) {
}
```

---

# 4. Factory Trigger

当创建一个核心对象需要：

```text
>= 4 个 collaborator
或者
需要根据配置创建不同实现
或者
创建过程包含 validation / lookup / assembly
```

默认抽出：

```text
Factory / Assembler
```

例如：

```text
ReplicaFactory
ServerAssembler
TransportFactory
StorageFactory
StateMachineFactory
```

禁止让 `HyperRaftServer` constructor 自己完成整个对象图创建。

---

# 5. Builder Trigger

当一个公共 API：

```text
参数 >= 5
存在大量 optional configuration
constructor overload >= 3
```

优先：

```text
Builder
```

不要继续：

```java
new Xxx(a, b, c, d, e, f, g, h)
```

也不要通过不断 constructor chaining 掩盖复杂度。

---

# 6. Adapter Trigger

当 HyperRaft 接入具体技术：

```text
Aeron
File system
S3
Prometheus
Spring
Codec implementation
```

默认：

```text
Adapter
```

领域层只认识：

```text
PeerTransport
LogStorage
SnapshotStore
MetricsSink
```

具体技术：

```text
AeronPeerTransport
FileLogStorage
```

必须停留在 infrastructure 层。

---

# 7. Command Pattern Trigger

当系统内部越来越多：

```text
事件
任务
操作请求
队列 Work Item
```

并且出现：

```text
ArrayBlockingQueue<Object>
instanceof
switch type
```

默认考虑：

```text
Command / Work abstraction
```

例如不要：

```text
Object work
if (work instanceof QueryWork)
else if (work instanceof ApplyGroup)
```

优先：

```java
interface StateWork {
    void execute(StateExecutionContext context);
}
```

或者 sealed hierarchy：

```text
StateWork
    ├── ApplyWork
    └── QueryWork
```

让行为跟类型走。

---

# 8. Chain of Responsibility Trigger

当协议处理逐渐形成：

```text
validate cluster
validate group
validate membership
validate term
validate role
validate request
handle
```

或者：

```text
MessageType -> many handlers
```

默认评估：

```text
Chain of Responsibility
```

但不要为了几个简单判断创建十层 handler。

当 validation / dispatch 已成为独立变化轴时才使用。

---

# 9. Template Method / Pipeline Trigger

当多个流程具有相同骨架：

```text
validate
persist
replicate
commit
apply
respond
```

但局部行为不同：

优先考虑：

```text
Pipeline
Template Method
```

而不是复制：

```text
try
validate
persist
callback
error
```

到多个类。

---

# 10. Facade Trigger

当调用方为了完成一个动作，需要了解：

```text
5 个以上内部 subsystem
```

优先提供：

```text
Facade
```

例如业务应该面对：

```text
HyperRaftClient
HyperRaftServer
```

而不是：

```text
ReplicaRuntime
Replication
ApplyCoordinator
Transport
Tracker
```

---

# 11. Decorator Trigger

出现横切能力：

```text
metrics
timing
tracing
logging
retry
rate limit
```

不要持续污染核心实现。

优先评估：

```text
Decorator
Interceptor
Aspect
```

例如：

```text
PeerTransport
    ↓
MetricsPeerTransport
    ↓
AeronPeerTransport
```

而不是给 `AeronPeerTransport` 再增加 20 个 AtomicLong。

---

# 12. Composite Trigger

如果：

```text
Server
 -> many Groups
 -> many Replicas
```

需要统一生命周期操作：

```text
start
stop
diagnostics
```

优先评估：

```text
Composite
```

而不是到处：

```java
for (...) {
    x.start();
}
```

并重复生命周期控制。

---

# 13. Value Object Trigger

当多个 primitive：

```text
总是一起出现
具有自己的合法性约束
表达一个明确概念
```

必须优先封装。

例如：

```text
ElectionDeadline
ReplicationWindow
ReadBarrier
RequestContext
LogPosition
```

不要把：

```text
long index
long term
long deadline
long requestId
```

在十几个方法之间裸传。

---

# 14. Policy Object Trigger

如果一个算法出现：

```text
一堆阈值
权重
条件
决策规则
```

不要把这些规则散落到 Runtime。

建立：

```text
XxxPolicy
```

例如：

```text
CommitPolicy
ElectionPolicy
PlacementPolicy
BackpressurePolicy
```

---

# 15. Pattern Opportunity Gate

每次新增功能，在写代码前强制输出：

```markdown
## Pattern Opportunities

| Problem | Candidate Pattern | Adopt? | Reason |
|---|---|---|---|
| Leader/Follower behavior | State | YES | behavior depends strongly on role |
| Transport implementation | Adapter | YES | isolate Aeron |
| Replica creation | Factory | YES | complex assembly |
| Retry decision | Strategy | YES | independent policy |
```

禁止跳过这一步。

---

# 16. Refactoring Pattern Gate

修改任何核心类之前必须回答：

```text
这个需求为什么应该修改这个类？
```

如果答案是：

```text
“因为相关逻辑目前就在这里”
```

不算合理理由。

必须判断：

```text
应该继续属于这里
还是
只是历史上被塞在这里
```

---

# 17. Three-Field Rule

如果实现一个新功能需要向某个核心类新增：

```text
>= 3 个 mutable fields
```

默认：

```text
STOP
```

先寻找一个新领域对象。

例如：

```text
round
phase
granted
pendingVotes
proposedTerm
```

明显应该优先考虑：

```text
ElectionRound
```

而不是继续全放进 Runtime。

---

# 18. Three-Branch Rule

如果同一领域概念开始出现：

```text
>= 3 个同类 if/switch branches
```

必须检查：

```text
State
Strategy
polymorphism
```

是否更合适。

---

# 19. Pattern Reuse

仓库已经有某种设计模式时：

优先保持统一。

例如已经有：

```text
PeerTransport -> AeronPeerTransport
```

以后新基础设施实现继续采用：

```text
Port / Adapter
```

不要另起完全不同风格。

---

# 20. No Pattern Stinginess

禁止因为下面理由拒绝设计模式：

```text
“现在只有一个实现”
“现在代码还不多”
“直接放 Runtime 里更简单”
“多建两个类感觉复杂”
“后面再重构”
```

对于基础设施框架，这些理由默认无效。

HyperRaft 是长期演进的 framework，不是一次性业务项目。

如果领域变化方向已经清晰：

> 提前建立正确扩展点是允许的。

---

# 21. But No Pattern Theater

同时禁止：

```text
一个方法一个接口
一个类一个 Factory
三行代码创建 Strategy
没有变化轴也做 AbstractFactory
为了模式而模式
```

设计模式必须解决至少一个问题：

```text
封装变化
封装状态
隔离技术
集中 invariant
降低 coupling
保护稳定 API
```

如果一个模式一个都没有解决：

不要使用。

---

# 22. Mandatory Architecture Review

每个 Codex Task 完成后，必须再次输出：

```markdown
## Design Pattern Review

- Which design patterns were introduced?
- Which existing patterns were reused?
- Which pattern opportunities were deliberately rejected?
- Why?
- Did any existing class gain new responsibilities?
- Did any core class gain >= 3 mutable fields?
- Did any large switch/if structure grow?
- Could polymorphism remove it?
- Could a domain object own this state instead?
```

如果发现明显 Pattern Opportunity：

直接重构。

不要等待用户指出。

---

# 23. Primary Decision Rule

以后遇到：

```text
方案 A：
在现有类增加 5 个字段 + 6 个 if

方案 B：
增加一个有明确职责的领域对象/模式
```

默认选择：

```text
方案 B
```

即使：

```text
方案 B 多 2~4 个类
```

也没关系。

我们优化的是：

```text
architecture complexity
```

而不是：

```text
file count
```

---

# 24. Final Standard

Codex 不应该问：

> 最少写几个类可以实现？

而应该问：

> 哪些对象天然存在于这个领域？

然后把代码写成这些对象之间的协作。

HyperRaft 的目标不是：

```text
少类
```

而是：

```text
高内聚
低耦合
明确状态 owner
清晰扩展点
模式统一
长期可演进
```
