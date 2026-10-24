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

## 复制、提交、应用：这些数字分别表示什么

以下是解释用的例子，不是实测数据。当前 Leader 为 `node-1`，目标副本为 `node-4 / G1`；本次追赶选定日志位置 1000 为目标：

| 字段 | 示例值 | 含义与来源 |
| --- | --- | --- |
| barrierIndex | 1000 | 本次操作固定的目标位置；由发起该追赶检查的 owner 确定，不能在等待过程中随着新写入不断往后移动 |
| matchIndex | 980 | Leader 根据目标的确认，知道目标与自己的日志连续匹配到位置 980；确认可能稍有延迟，所以目标实际进度可能更靠前 |
| commitIndex | 975 | **目标副本**目前已知安全提交到位置 975；该行不拿 Leader 的 commit 冒充目标的 commit |
| appliedIndex | 970 | **目标副本**已把安全提交的日志应用到业务状态机的位置 970 |

在这组观察中，目标已应用到 970，已知 971–975 可以继续应用；976–980 虽已确认复制匹配，但目标尚未报告它们已提交；981–1000 尚未被 Leader 确认匹配。原先只展示 match=980、applied=970 的例子无法推导 commit，不能自行补成 980。
这些是日志位置，不是业务请求数量：日志可能含成员变更等条目，也可能已有前缀快照化。`1000 - 980 = 20` 只表示距离本次目标还差 20 个日志位置的确认，不表示 20 个请求、20 字节、预计 20 毫秒，或已经完成 98% 的搬迁工作。

match 不是“已发送到哪里”，它需要匹配成功的响应；applied 才说明业务状态执行到哪里。收到确认是否能证明断电后仍保留数据，取决于上文存储同步契约，不能把非同步 ACK 说成持久性保证。
match 与目标的 commit/applied 来自不同 owner 和采样时刻，不要求 UI 中永远满足 `applied <= commit <= match`：目标可能已经应用，Leader 还没收到对应 ACK。目标自身同一有效观察必须满足 applied 不超过 commit；跨来源不能为凑顺序而修改数值。缺少兼容来源时保留已知分量，整体追赶结论标 UNKNOWN。

例如这次固定目标是 1000，源端随后写到 1100：目标确认到 1000 时只表示“已追到本次目标”，不表示已追上源端所有最新写入，也不自动变成 Voter/Follower。没有活动操作提供固定目标时，界面显示“未设置本次目标”，不能用不断变化的最新日志位置伪装成固定 barrier。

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
    participant ML as MembershipLog
    participant LS as LogStorage
    participant AS as ApplyCoordinator / State stripe

    LR->>LT: nextIndex <= log boundary
    LT->>IO: pin latest validated Snapshot reader
    IO-->>LT: transfer session owns reader before completion callback
    Note over LT,IO: Shutdown drains selection and reads before reader close
    loop one bounded chunk in flight
        IO-->>LT: sequential chunk read
        LT->>PS: InstallSnapshot(chunk, offset, identity)
        PS->>FI: deliver ordered chunk
        FI->>IO: append temporary bytes at expected offset
        opt successful nonterminal chunk
            IO-->>FI: verified next offset
            FI-->>LT: CONTINUE
        end
    end
    Note over FI,IO: New term cancels old RECEIVING<br/>Cleanup runs on storage worker
    IO->>ML: validate membership at a matching local checkpoint
    Note over IO,ML: mismatch rejects staging before publication
    IO->>SS: validate complete payload and publish Snapshot
    FI->>AS: freeze apply and reject local queries
    FI->>IO: reconcile log boundary and prepare business image
    IO->>LS: retain matching suffix or discard conflicting uncommitted suffix
    IO->>ML: install baseline and reconstruct retained configurations
    IO->>SS: open verified payload
    IO-->>FI: session owns prepared image before completion callback
    FI->>AS: restore StateMachine and appliedIndex
    AS-->>FI: complete
    FI->>IO: close session receiver and image
    IO-->>FI: cleanup complete and release session
    FI-->>LT: INSTALLED after durable activation
    LT->>LR: advance follower progress to Snapshot boundary
    LR->>PS: resume AppendEntries from boundary + 1
```

The Leader keeps one chunk in flight per follower and retries on timeout or
transport failure without advancing its offset on an unacknowledged send.
If a higher term supersedes an incomplete RECEIVING session, the follower drains
its pending storage work, closes its temporary generation on the storage worker,
and releases the session before accepting ordinary replication from the new Leader.
An already published activation completes freeze/reconcile/restore instead of
abandoning the State stripe halfway through installation.
The new term does not cancel FREEZING or RESTORING work; the eventual response
carries the current term. Replacement and failed receive also wait for storage-worker
cleanup before accepting the next transfer or sending RETRY.
Duplicate chunks must match already staged bytes. A stale term or older
Snapshot cannot roll back the follower. Temporary bytes have no recovery
authority; a published Snapshot is restored during startup if installation was
interrupted before the success ACK. A Leader step-down discards its transfer
session and cannot advance replication progress from an old ACK.
Reader ownership begins on the selection worker, so shutdown before the Replica
callback cannot lose a reader that was opened by already-accepted I/O.

Shutdown stops admission and detaches the install session, then drains actual I/O
and any submitted State operation before release. It suppresses late callbacks and
ACKs. A published generation can remain unactivated in the stopped process and is
reconciled by [local recovery](02-Local-Recovery-Flow.md).
The precise resource handoff and shutdown ordering belong to the
[Runtime lifecycle](../05-Code-Level-Design/08-Runtime/04-Snapshot-Sink-Recovery.md).


## 当前 S1 观察与后续追赶保护边界

当前视图把 SNAPSHOT_INSTALLING、LOG_CATCHING_UP、CAUGHT_UP 与角色分开，附基线、目标 barrier、连续确认/应用位置及采样时间；没有阶段证据时为 UNKNOWN。
SNAPSHOT_INSTALLING 来自真实安装会话，不能仅靠 matchIndex 小推断；LOG_CATCHING_UP 来自当前复制会话；CAUGHT_UP 绑定本次固定 barrier。
Leader term 或成员配置版本改变后，旧 barrier 只保留为历史证据，重新观察才能报告当前追赶状态。UI 不自行用两次混合版本采样计算“追平”。
这里的“版本”是 Leader 任期、有效成员配置与副本启动身份，不是软件发行版本；不能用任期 42 的 match 配任期 43 的目标。各分量不是同一毫秒采集，必须标明来源与采样依据。
“日志落后”也不是一个快照安装事件：相同的落后量可能是补日志、等待网络或安装快照。只有实际安装会话报告该阶段，才能显示“正在安装快照”；来源没有提供阶段时显示“同步阶段未知”，仍可单独展示有依据的进度数字。
快照 S 必须来自已应用的一致性状态；捕获后的字节不可变。传输期间保留 S 之后可追赶的日志，源继续服务。
当前快照 reader 由传输会话持有并释放，目标临时文件由安装会话清理。面向未来 DR 的日志保留 pin/预算治理尚未交付；现有本地 Raft 在后续日志已压缩时重新发送更新快照。不得把这段设计当作已实现的磁盘容量保证。
若保留窗口丢失则明确重新种备/换更新快照；在执行预算内处理，不能不停重拍大快照掩盖无法追上。

catch-up 以确定 barrier 的持久进度为协议条件；切主/业务接管另检查 apply 与健康，不能把“已收到”“已落盘”“已应用”合为一个百分比。
持续写入速度高于目标传输/应用能力时延后晋升或结束治理尝试；不要通过直接增加 Voter 把 lag 带进 quorum。
超时与重试上限由[执行预算](../05-Code-Level-Design/12-Control-Plane/12-Operation-Budgets.md)拥有；运行中 Raft 的正常恢复不因一次控制操作超时而被关闭。
