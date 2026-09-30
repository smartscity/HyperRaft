# HyperRaft PRD

## 定位

HyperRaft 是面向 Java 低延迟系统的多 Group Raft SDK。

目标：Raft/JRaft 的成熟一致性能力 + Aeron 的性能工程纪律。

## 核心目标

- Raft majority consistency
- 单节点多 Group
- 低延迟、低 GC
- Snapshot + Log Recovery
- Membership / Learner / Joint Consensus
- Linearizable Read
- 简洁 StateMachine API
- 可验证、可故障注入

## 用户模型

```java
HyperRaft raft = HyperRaft.open(config);
Group group = raft.group(groupId);

group.submit(request, callback);
group.query(request, callback);
```

StateMachine：

```java
interface StateMachine {
    void apply(CommittedCommand command);
    Response query(Query query);
    Snapshot capture();
    void restore(Snapshot snapshot);
}
```

## Idempotency

Request 可携带可选 `IdempotencyKey`。

- 无 key：不承诺请求级 Exactly-Once；
- same key + same Command：不得重复执行，返回原 Response；
- same key + different Command：拒绝；
- Leader Change / Retry / Recovery 后保持语义；
- 幂等状态必须进入 Snapshot / Recovery。

## 非目标

首版不实现：

- 跨 Group 事务
- SQL / Managed State
- 业务 Command 类型体系
- Deterministic Time / Random
- 业务 Timer capability
- Control Plane production implementation
- Snapshot/Log GC production implementation

术语定义见 `03-Ubiquitous-Language.md`。

### StateMachine Semantics

```text
apply()    CommittedCommand → State
query()    Query            → Response
capture()  State            → Snapshot
restore()  Snapshot         → State
```

`apply()` does not return `Response`.

A committed write and an API write-response are separate concerns. HyperRaft Runtime may acknowledge commit/apply status independently; application-specific command results, if required, must be designed as a separate mechanism rather than forcing every StateMachine write to return a Response.

`CommandContext`, `QueryContext`, and `ResponseSink` are not part of the base StateMachine contract.
