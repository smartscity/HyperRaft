# Snapshot Install And Catchup Flow

## 接收副本建立与数据恢复是两种顺序

当前 Rebalance 先由 Lifecycle 准备已有 Group 的本地接收 Replica，再由成员 owner 添加 Learner。
准备身份、接收器、存储目录和非投票约束不等于已经有业务数据，也不代表成为 Voter。
因此“先建立 Learner”描述权限/生命周期；需要全量基线时，数据恢复仍是“先快照，再后续日志”。
不允许先把一份无来源、无边界的 snapshot 拷进目录，再让它自行选举加入 Group。

1. 校验 Group/Cluster/实例与现有有效 Membership；准备接收副本，业务服务关闭，不允许凭空创建另一套 Group。
2. 通过现行成员协议登记 Learner；Leader 开始跟踪其 nextIndex（下一次尝试发送）和 matchIndex（已确认匹配位置）。
3. 发送带 prevLogIndex/prevLogTerm 的有界 AppendEntries；目标检查共同前缀。不匹配就返回冲突位置，Leader 回退 nextIndex 重试。
4. 需要的历史仍保留：直接发送缺失日志；若 nextIndex 已落在压缩边界内：走下面的快照安装流程。
5. 目标完成配置要求的日志存储和元数据更新后 ACK；Leader 按匹配的请求更新 matchIndex，不能把 offer 成功当存储完成。只有满足磁盘同步的存储契约时，ACK 才能作为断电持久证据；当前 sync=false 不能这样解释。
6. 目标只应用已提交前缀，分别显示 match、commit、applied 进度，并标明存储持久性是否可核验；普通追加日志不会自动授予投票权。
7. 晋升前成员 owner 固定并重检 catch-up barrier，再按 Joint→Stable 变更。资格何时生效遵循 Membership owner，不能由 UI 的“追平”修改。

例：Leader 已提交 1..1000，目标已有 1..800，且 801 以后仍在，直接补 801..1000；
若历史已压缩到 900，安装包含位置 900 的合法快照，再补 901 以后。恢复过程中源仍可写 1001、1002，目标继续追增量。
跨 Cluster 的 B 是另一套本地 Raft，不能走 A 的 addLearner/InstallSnapshot；见[主备协议](../05-Code-Level-Design/12-Control-Plane/10-Cross-Cluster-Migration.md)。

## Goal

Recover a follower whose next required log entry is at or before the Leader's
compacted boundary, then resume incremental replication.

```mermaid
sequenceDiagram
    participant LR as LeaderReplicationSession
    participant LT as LeaderSnapshotFlow / transfer session
    participant PS as Peer transport
    participant FI as FollowerSnapshotFlow / install session
    participant IO as Shared storage worker
    participant SS as SnapshotStorage
    participant LS as LogStorage
    participant AS as ApplyCoordinator / State stripe

    LR->>LT: nextIndex <= log boundary
    LT->>IO: pin latest validated Snapshot reader
    loop one bounded chunk in flight
        IO-->>LT: sequential chunk read
        LT->>PS: InstallSnapshot(chunk, offset, identity)
        PS->>FI: deliver ordered chunk
        FI->>IO: append temporary bytes at expected offset
        IO-->>FI: verified next offset
        FI-->>LT: CONTINUE or RETRY
    end
    IO->>SS: validate complete payload and publish Snapshot
    FI->>AS: freeze apply and reject local queries
    FI->>IO: reconcile log boundary and prepare business image
    IO->>LS: retain matching suffix or discard conflicting uncommitted suffix
    FI->>AS: restore StateMachine and appliedIndex
    AS-->>FI: complete
    FI-->>LT: INSTALLED after durable activation
    LT->>LR: advance follower progress to Snapshot boundary
    LR->>PS: resume AppendEntries from boundary + 1
```

The Leader keeps one chunk in flight per follower and retries on timeout or
transport failure without advancing its offset on an unacknowledged send.
Duplicate chunks must match already staged bytes. A stale term or older
Snapshot cannot roll back the follower. Temporary bytes have no recovery
authority; a published Snapshot is restored during startup if installation was
interrupted before the success ACK. A Leader step-down discards its transfer
session and cannot advance replication progress from an old ACK.


## R3 / S1 治理可观察性与追赶保护（提案，未实现）

视图把 SNAPSHOT_INSTALLING、LOG_CATCHING_UP、CAUGHT_UP 与角色分开，附基线、目标 barrier、连续确认/应用位置及采样时间；没有阶段证据时为 UNKNOWN。
SNAPSHOT_INSTALLING 来自真实安装会话，不能仅靠 matchIndex 小推断；LOG_CATCHING_UP 来自当前复制会话；CAUGHT_UP 绑定本次固定 barrier。
Leader term 或成员配置版本改变后，旧 barrier 只保留为历史证据，重新观察才能报告当前追赶状态。UI 不自行用两次混合版本采样计算“追平”。
快照 S 必须来自已应用的一致性状态；捕获后的字节不可变。传输期间保留 S 之后可追赶的日志，源继续服务。
快照 reader、日志保留区与目标暂存区由各自 Storage owner 持有有界 pin，不能无限抑制压缩或占满磁盘。
若保留窗口丢失则明确重新种备/换更新快照；在执行预算内处理，不能不停重拍大快照掩盖无法追上。

catch-up 以确定 barrier 的持久进度为协议条件；切主/业务接管另检查 apply 与健康，不能把“已收到”“已落盘”“已应用”合为一个百分比。
持续写入速度高于目标传输/应用能力时延后晋升或结束治理尝试；不要通过直接增加 Voter 把 lag 带进 quorum。
超时与重试上限由[执行预算](../05-Code-Level-Design/12-Control-Plane/12-Operation-Budgets.md)拥有；运行中 Raft 的正常恢复不因一次控制操作超时而被关闭。
