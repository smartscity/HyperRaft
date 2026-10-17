# 创建新 Group：预留、准备与安全启动

Status: **NEEDS_REVIEW — design only**。目录、代际、资源和重启规则由
[权威目录契约](08-Group-Catalog.md)拥有；本文只定义初次创建。

## 输入与不可变决策

调用者提供 GroupId、应用 StateMachine 类型/版本、允许或排除的 Node 约束和幂等 key。
首版不支持覆盖已有 Group、不支持强制启动、不允许请求直接指定任意初始 Leader。
应用代码由部署方预先安装，创建不发布服务、不上传可执行程序。

规划读取同一目录 revision 的完整逻辑 Group 集合（包括此次待创建 ID，但不包括已中止
tombstone），结合完整 Cluster 拓扑，沿用[当前初始分配规则](../../03-Configuration/04-Group-Placement.md)。
这里的完整集合限定为该受管部署域；首版要求域内无未纳入目录的 Legacy Group，
不能把一个现有混合部署中的部分 Group 当作完整清单。Legacy 部署可保持独立运行；
接管或合并部署域需另行审阅，不能绕过 LC-07。
分页期间固定 revision；被 compact 或 inventory revision 改变则完整重算并重新预览，
不能混用多次读取的集合。已创建 Group 的归属不因新 ID 插入而变化。
在所选 Cluster 内复用 PlacementPlanner，得到三 Voter、两 Learner，五个不同 ACTIVE Node。
选择结果在 ReserveCreate 中固化，之后恢复不得重跑 planner 改初始成员。

`BootstrapManifest` 包含：

```text
schemaVersion, authorityId, groupId, generation=1, operationId
targetClusterId, topologyDigest, inventoryRevision, placementPolicyDigest
initialVoters[3], initialLearners[2]
applicationType, applicationSchemaVersion, commandCodecVersion
snapshotFormatVersion/capability (optional for creation)
genesisKind=EMPTY, requiredProtocolCapabilities
manifestDigest
```

digest 使用明确定义的规范编码：按现有 String.compareTo 排序身份集合，UTF-8
长度前缀、字段固定顺序和 schema version；不能直接散列顺序不稳定的 JSON Map。
选举超时等本地运行参数不成为第二份 Membership；Topology digest 固定 Node 所属 Cluster
和身份，endpoint 的受信更新不能把 Node 重新归属到其他 Cluster。

## 状态转换与成功条件

```mermaid
stateDiagram-v2
    [*] --> RESERVED: catalog atomic reservation
    RESERVED --> PREPARING: persist identical manifest on five Nodes
    RESERVED --> ABORTED: cancellation wins CAS
    PREPARING --> ABORTED: cancellation wins CAS
    PREPARING --> STARTING: all prepared and capability checks pass
    STARTING --> VERIFYING: same-manifest replicas start
    VERIFYING --> RUNNING: Raft proof and route publication
    ABORTED --> [*]: permanent ID tombstone
```

超时/网络异常不是回退边。目录保留当前阶段和失败证据，诊断操作显示
`INDETERMINATE` 或“等待恢复”；恢复继续同一 manifest。不能把本地 Operation 的终态
直接当作目录生命周期终态。只有明确未进入不可逆点的取消才成为 ABORTED。

| 阶段 | 持久化与动作 | 允许的外部行为 |
| --- | --- | --- |
| RESERVED | 目录原子预留 ID、generation、manifest、幂等索引与全部五个宿主授权 | 无 Replica、无路由 |
| PREPARING | 每个 Node 验证 authority、成员、应用能力、无冲突存储；force PREPARED fence；可准备隔离资源但不注册运行实例 | 无投票、peer 复制和业务写读 |
| STARTING | 仅在全部 PREPARED 证据一致后 CAS 授权；各 Node force START_AUTHORIZED，再由现有 ReplicaFactory 装配同一 bootstrap seed | 可以在该 Cluster 内选举和复制；业务 admission 仍关闭 |
| VERIFYING | 真实 Leader 的当前任期提交证明、初始配置及全部副本状态一致；确认首个当前任期条目已提交应用 | 只开放受限诊断与启动验证，不对应用开放 |
| RUNNING | CAS 发布唯一 owner/route；Node 新鲜校验目录后持久 SERVING，开放请求 | 正常 Raft 写读；操作成功仍需核对真实可用性 |
| ABORTED | 保留目录 ID tombstone；准备过的 Node 持久 ABORTED 后清理准备区 | 永不投票、永不复用 ID；清理失败可重试 |

创建成功必须同时满足：目录为 RUNNING 且 owner/generation/digest 正确；
五个 Node 对应的实际实例均已启动，三 Voter/两 Learner 一致且 Learner 不投票；
存在经 Raft 当前任期提交及 ReadIndex 证明的 Leader；其 apply 达到验证边界；
全部节点完成服务许可的恢复检查。`202`、目录记录存在或 UI 健康卡片均不是成功证明。
操作成功不能通过写入应用测试命令实现；真正业务写读只在隔离验收 fixture 中执行。

## Node 所有权和落盘顺序

`NodeBootstrap` 是 Server 层专门的生命周期 owner，复用工厂与 hosting catalog；
不能在 `ServerReplicaLifecycle.ensure` 添加一个 `initialVoter=true` 来绕过现有语义。
`EnsureReplica` 继续表示已有 Group 的 Learner 接入。

1. 在全局 bounded 生命周期 worker 上读目录并验证完整 manifest；为一次准备预留资源。
2. Storage force authority/generation/manifest 与 PREPARED 记录，然后才创建隔离目录。
   任何旧活跃、tombstoned、未知目录或不同 manifest 都是冲突，禁止覆盖/自动清空。
3. 所有目标的 PREPARED ACK 必须表示 durable prepare，而非请求入队；ACK 丢失可查询同一记录。
4. 目录 STARTING 授权确认后，force START_AUTHORIZED，装配既有 Raft 对象；
   每个 Node 采用同一初始配置，term/vote 按选举协议持久化，不人工指定 Leader。
5. 新建代际的空 genesis 为 index/term 0/0；首次 Raft 选举和当前任期提交走正常协议。
   manifest 是仅此一次的初始配置授权，运行后以持久化 Raft 状态为准。
6. RUNNING 发布后开启本地服务门；所有 client、Admin mutation 和 peer 入口绑定当前代际。
   关闭/重启时先恢复 fence，再执行 Raft recovery，最后注册入口。

不把未确认的 Node 健康摘要作为准备证据；不因一台 Node 没有本地文件就认定 Group 全局不存在。
部署预置的静态 Legacy Group 与受管命名空间不得重叠。把既有 Group 改成受管 Group 不是本流程。

## 取消、故障与恢复

| 情况 | 契约 |
| --- | --- |
| 同 ID、不同 manifest 或不同 key 并发创建 | 只有首次预留成功；其他返回 GROUP_ID_RESERVED，不建立另一套初始 voters |
| Reserve 响应丢失 | 相同 key 查询权威记录，返回同一 operationId；不能分配另一个 ID |
| 某 Node 准备失败或磁盘满 | 停留 PREPARING，其他 Node 不能开始投票；允许修复后重试或取消 |
| 取消与 STARTING 并发 | CAS 只有一方成功；取消先赢则所有启动请求因目录/本地 ABORTED 被拒绝；启动先赢则 CANNOT_CANCEL |
| 迟到 PREPARE 落在取消之后 | 最多留下不能运行的准备区；目录状态阻止 START；清理保留 tombstone |
| STARTING 后不足多数派 | 不回收 ID、不换 manifest；修复原成员后继续；不以缩小 voters 获得“成功” |
| 部分已启动、Control 崩溃 | 同 operation 恢复并检查 Node fence/Raft 状态；绝不重建已有日志或改变 seed |
| RUNNING CAS 成功但响应/本地记录丢失 | 查询权威 owner 与实际服务状态完成 reconciliation，不再次 bootstrap |
| 启动授权后想放弃 | 首版不提供销毁/复用；保持不可服务状态并人工处理，不伪装为安全取消 |

不同阶段有固定单次调用超时与操作尝试预算；到期停止本次推进并释放瞬时资源，
目录阶段/占用不消失。下一次恢复使用同一 operation；不后台无限快速重试。

## 拟议 API 与界面

这些路径尚不存在，批准后再加入 OpenAPI：

- `POST /api/v1/groups`：`GROUP_CREATE` 权限和 Idempotency-Key；body 包含 GroupId、
  应用标识、放置约束及预览的 expected inventory revision/plan digest。
  返回 `202`、operationId、预留身份及当前阶段。
- `POST /api/v1/groups/bootstrap-preview`：只读规划权限；返回带 revision/digest 的候选，
  预览不预留 ID。实际创建校验输入，过期预览返回 PLAN_STALE，不静默换目标。
- 现有 operation 查询/事件/取消入口展示 typed lifecycle phase；不改已有操作状态含义。
- `GET /api/v1/group-directory/{groupId}`：受权读取持久生命周期和 owner，
  不能与采样 `/inventory` 健康混为一谈。

MGT 保留 Apple 风格，创建表单先显示 Cluster、三 Voter/两 Learner、应用能力、
ID 永不复用及启动后不能取消，再确认创建。失败提供阶段与安全恢复动作，不显示“强制成功”。
CLI 使用同一 Admin API，不能直接写 etcd。

## 验收契约（全部 NOT RUN）

| ID | 必须覆盖的事实 |
| --- | --- |
| B-01 | 五个真实 Node 初次创建、仅一个合法 Leader、三 Voter/两 Learner、写读及全量重启 |
| B-02 | 多个请求同 ID/同 key/不同 manifest；只能建立一套合法初始成员 |
| B-03 | 每个持久化点前后崩溃、ACK/HTTP 响应丢失、Control 重启，ID 与 manifest 不变 |
| B-04 | PREPARING 取消与 STARTING 竞争，迟到 prepare/start/reply 不能复活已中止身份 |
| B-05 | 磁盘满、腐败文件、残留目录、应用版本不符、旧 binary 全部失败关闭 |
| B-06 | 一台/两台 Voter 不可用时区分等待与无多数派；不得缩小配置或伪造成功 |
| B-07 | 资源满、shutdown、deadline 到期，已接受工作可查询且没有遗失的 Future/无界重试 |
| B-08 | 浏览器/CLI 创建与恢复、权限拒绝、过期预览、既有 Legacy API 回归 |
