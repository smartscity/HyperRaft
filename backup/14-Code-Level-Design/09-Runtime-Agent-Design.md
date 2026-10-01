# Runtime Agent：实例、方法与所有权

**依据：**[Runtime Classes](../06-Class-Design/03-Runtime-Agents.md)、[线程表](../08-thread-model/00-README.md)。模块 `hyperraft-runtime`；RealTime/AsyncSinkAgent 类本身保持在 `hyperraft-sink`，由 Runtime 装配。

## 1. 节点与 Group 绑定

```java
public final class HyperRaftNode implements AutoCloseable {
    public static HyperRaftNode open(NodeConfig configuration);
    public CompletionStage<NodeReadiness> readiness();
    public CompletionStage<ShutdownResult> shutdown(ShutdownOptions options);
    @Override public void close();
}
```

`NodeRuntime` 是装配后的节点资源所有者，不塞进所有协议算法。`GroupRuntime` 是一个 Group 的绑定及生命周期观察对象；`ReplicaBinding` 在 ReplicaAgent 内持有 Core engine、peer routes、pending I/O；`StateBinding` 在 StateAgent 内持有唯一 StateMachine 引用与 finalized appliedIndex，不构成第二套生命周期管理器。StateAgent 负责创建、initialize、restore/replay、close。引用关系不意味着允许跨 owner 读写。

| 类型 | 实例数量 | 可变状态 owner |
|---|---|---|
| ReplicaAgent / StateAgent | 按节点配置 | 各自线程 |
| StorageAgent | 按物理存储分片配置 | 各自线程；同一 WAL 单写者 |
| ConsensusEngine / ReplicaBinding | 每本地 Replica 一份 | 指派的 ReplicaAgent |
| StateBinding / ReadBatcher | 每 Group 逻辑一份 | StateAgent / ReplicaAgent |
| SnapshotJob | 每个有界在途 job | SnapshotAgent；capture release 回 StateAgent |

## 2. Agent 入口

```java
public int doWork();
public void onStart();
public void onClose();
```

采用项目选定的 Agent runner 接口；这里的 `doWork` 返回处理工作数量，0 才进入配置的 idle strategy。不为实现这些方法新造第二个 Agent 框架。

ReplicaAgent 一轮按有限预算处理：durability/completion → 协议时钟 → peer ingress → client ingress → read batch flush → commit/apply dispatch → outbound retries。顺序是调度策略，不是必须等待上一阶段所有工作完毕。

StateAgent 一轮处理：安装/恢复 fencing → 对应 Group 的完成通知 → 受限 committed apply batch → 已满足屏障的 query → snapshot capture 请求 → progress publication。查询不能把已提交 Apply 排到队尾无限等待。

StorageAgent 处理已排序的存储工作与有限 group-commit，完整错误结果走 reserved completion。Snapshot/Archive 与应用状态无直接共享可变访问。

## 3. 分片与迁移

**LLD 决策：**启动时确定 GroupId → owner mapping；owner count 改变不是一次普通热配置。首版不做在线自动 rebalance；必须 drain/fence 指定 Group、排空旧 owner、交接 generation、再激活新 owner。没有完成迁移协议就不允许两个 Agent 同时处理同一 Replica。

热点 Group 的公平轮转与每轮工作预算是节点级调度，不是按 Group 创建线程。所有预算复用线程设计中的配置，启动时校验总内存而非仅 Group 数量。

## 4. 异常处理

| 异常 | 隔离域 | 处理 |
|---|---|---|
| 某 Group 业务 Apply 异常 | Group | 关闭其业务准入、保留诊断、阻止其后续 Apply |
| 已绑定 WAL 的 I/O 失败 | 受影响存储分片及 Group | 返回失败、停止承诺 durability |
| owner 主循环未捕获错误 | Node/该 owner | registry 标记 FAILED；不自动起新线程继续旧状态 |
| 外部 Sink 暂不可用 | Sink | 退避/保留事件，不终止 Raft |
| 无法兑现 reserved completion | 资源协议故障 | fail closed 并告警，不 silent drop |

注入的 `NanoClock` 只供 Runtime 调度；监控的 wall clock 不参与 Raft 安全决策。所有 Agent shutdown 从 NodeLifecycle 编排，不在 `onClose` 中互相无限等待。
