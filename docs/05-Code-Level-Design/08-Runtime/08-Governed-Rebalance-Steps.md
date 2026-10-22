# S2 受控步骤、版本检查与失效证明

Revision **R3-S2.2 · APPROVED for S1/S2 implementation · 2026-10-21**。
批准与当前实现/验证状态统一见 [S1/S2 实施记录](../12-Control-Plane/22-S1-S2-Implementation.md)。设计批准不代表本页能力已实现或验收通过。
本页拥有成员/hosting 步骤的服务端语义；[Control 19/20](../12-Control-Plane/20-Rebalance-Plan-Persistence.md)拥有计划与持久意图，[Transport 06](../06-Transport/06-S2-Governed-Admin-Wire.md)拥有编码与升级，[Storage hosting](../05-Storage/06-Replica-Hosting-Catalog.md)拥有本地版本与结果持久格式。普通切主完整复用 [S1 ticket](07-Leadership-Transfer-Recovery.md)，不嵌套另一个选举协议。

## 1. 目标、边界和 owner

要防住的是：预检后发生变化、同一步被重复发送、旧队列/异步 completion 在取消后生效，以及只查到相同集合就冒认完成。Raft 仍拥有成员安全与正常选举；本方案不提供所有失败下可查询的 exactly-once 结果。

| 对象 | 状态与职责 |
| --- | --- |
| AdminStepTicket（Core 不可变值） | 固定 authority/storeId、operationId、stepId、inputDigest、动作、Cluster/Group、issuer Node/incarnation/sequence、expected versions；不携带 Control 计划算法 |
| GovernedMembershipStep（Runtime，State） | 在现有 Replica 串行 owner 上准备/消费/关闭 ticket；同 MembershipChangeFlow 的互斥域内校验并委托追加，记录关联完成证据 |
| GovernedHostingStep（Server，State） | 在现有 Node lifecycle 串行 owner 中准备/消费/关闭；持有本地 Group lifecycle 占用，发布 hosting 修订和结果 |
| AdminStepPreconditions（Policy） | 类型化检查身份、配置、生命周期、能力和 in-flight 条件；不修改有效 Membership |
| AdminStepObservation / RetirementEvidence（值对象） | 区分是否接受、是否完成、未来触发是否关闭、已接受效果是否收敛；附 nonce、来源/身份与版本 |

沿用现有共享 worker/mailbox。Runtime/Server 入口只分派，不建立通用 Manager、第二套成员表或 per-Group executor。一个 Group 同时只有一个受控成员步骤或 S1 transfer；S1 slot 和成员 owner 共同执行互斥，不能各自认为空闲。

部署只有一个受支持的 Control 治理权威；Server 绑定其 authorityId=Control storeId，内部 Admin 仍在受信边界。ID 不是凭证，不代替鉴权；复制 storeId 启动第二个 Control 不受支持。新旧嵌入式/HTTP/Drain mutation 必须经过该权威和受控 adapter；未适配入口拒绝，不另开裸管理通道。Raft 内部完成已接受 Joint 不需要再请求 Control。

## 2. 哪些版本固定

| 动作 | Prepare 和 Start 都检查的实际值 |
| --- | --- |
| 成员变更 | Cluster/Group；issuer 为当前 Leader；Replica incarnation、currentTerm；有效配置为已提交 Stable、无 pending config/成员操作/transfer；configurationLogIndex + 配置摘要；目标身份、合法资格和必要 catch-up |
| EnsureReplica | 目标 Node incarnation；catalogEpoch + catalogRevision；该 Group 本地 hosting 状态；无同 Group lifecycle/安装/清理冲突；接收者按可信 genesis 重放，受独立 admission floor 隔离，不凭历史 seed 授权投票 |
| DestroyReplica | 同一 Node/incarnation/hostingVersion；当前仍为允许清理的那个副本；新鲜稳定移除确认、无 Snapshot install/已接受业务工作冲突；不得清理仍属有效成员的副本 |
| 普通切主 | 完全按 S1 的 term/config/incarnation/barrier/ticket 检查，使用计划许可内固定目标 |

配置摘要采用 S1 的 membership-v1 编码；需要同时检查 effective 与 committed，不用只读缓存或“成员数组看起来一样”。先改走再改回，提交 index 不同，仍拒绝旧 ticket。hostingVersion 为 Node catalog 的持久 epoch/revision；同 Node 其他 Group 的 hosting 修改也会使该版本变化，宁可重检而不掩盖变化。正常 heartbeat、match、commit/applied 前进不是版本相等锁。
新增/晋升的接收者须确认 incarnation 和准备/追赶条件；被移除的故障成员只核对其配置身份，不要求为了移除它先让它上线。实际物理清理仍需要原 Node 的生命周期证明，可单独留下 cleanupPending。
实施中的检查归属：Control 在 Prepare/Start 前分别向目标 Node 取得本次 nonce 的真实 hosting/Replica incarnation，核对已准备 receiver；Leader 的串行 owner 严格核对自己的 incarnation、term/config 与治理互斥，成员 owner 再执行固定 barrier/Joint。目标 incarnation 是这份受信 Admin 输入的绑定值，普通复制 ACK 并未新增 incarnation 字段，不能声称 Leader 在一个本地临界区原子锁住远端进程的生命周期。目标随后正常重启仍必须恢复同一排他存储；后续观察发现身份变化则停止计划推进并核对。部署复用 Node ID 双活或回滚存储不属于正常重启，本批不增加 Peer 协议来模拟分布式生命周期锁。
term/incarnation 只锁单个已准备步骤；下一步可按原计划新鲜观察后重新准备。已有 ticket 不可换 term/issuer/target；版本不符直接 PRECONDITION_CHANGED，不跟随 Leader hint 重发 Start。

## 3. 一次准备、一次消费

1. **PrepareStep**：检查实际 owner、预期版本及能力，分配不可复用 sequence 和有界 slot，返回 ticket。只预留，不追加配置、不创建/删除 Replica、不发选举。相同 stepId/摘要在原 slot 内返回同一 ticket；不同输入冲突。Control 在准备前已登记 step 身份。准备 slot 最多存活 30 秒且不超过本次剩余预算；迟到的 Prepare 即使只产生新预留，也没有对应新 ticket 的 Start 发送许可，不能变为业务动作。
2. **StartStep**：在最终 owner 的串行事件内重新校验 ticket 和全部前提；将 slot 从 PREPARED 置为 CONSUMING 后才委托原动作。不同 step 看到忙即拒绝。相同已消费 ticket 只返回现有 observation，不再次调用动作。
3. **提交前的最后检查**：Membership 在真正调用 append 前，仍在同一串行 owner 校验 term/config/guard；检查与进入现有 membership operation 之间不得让另一治理动作插入。跨异步边界的回调核对 incarnation/step/term 和生命周期；准备时检查过不能代替这一检查。
4. **持久性与 completion**：若配置 append 或 hosting 写入已提交给存储，Retire 不能把它标成“肯定没发生”。先保持 ACCEPTED_PENDING，等待原 owner 确认 durable/commit/cleanup 或完成恢复；不可用取消 Future 来取消已经交给磁盘的写入。原 owner 仍负责复制、Joint→Stable 和安全清理。
5. **完成**：成员步骤须确认目标配置已提交、Stable 且无 pending config；返回 ticket 关联的 before/after 配置版本和新鲜 quorum 确认。hosting 步骤返回原子记录的 lastMutation、版本和本地完成状态。Control 另核对实际状态，再推进自己的计划。

source Leader 改变后不从新 Leader 偷偷恢复 transient operation：既有 Raft 根据日志恢复 Joint，当前 Control 步骤先进入核对。已进入日志的配置可能仍完成，不能因为旧 term 请求被隔离就宣称没有效果。

## 4. 撤销关闭什么

`RetireStep(ticket, recoveryAttemptId, nonce)` 在同一 owner 上关闭未来 Start/待委托 callback，返回以下分开的字段：

- `futureAdmissionClosed`：这张 ticket 以后不能再次委托原动作。
- `effectState=NOT_STARTED/ACCEPTED_PENDING/COMPLETED/UNKNOWN`：已接受效果的真实情况。
- `settled`：已无该步骤的本地 I/O/队列/配置收敛待办；单纯 slot CLOSED 不足。
- identity、ticket/输入摘要、当前 term/config 或 hostingVersion、retiredThrough、请求 nonce。

准备但未消费可关闭并证明 NOT_STARTED；已消费则只关闭未来触发，原效果交给 owner 收敛。Retire 与 Start 竞争同一序列化点：Retire 赢则 Start 拒绝；Start 赢则 Retire 不能返回 NOT_STARTED。重复 Retire 是对同一关闭事实的查询/确认，不重新发起业务动作。
Prepare/Start 本地期限仅用于停止新推进，不作为远端失效证明。不存在“等待够久就删 ticket”的安全路径。

## 5. 跨重启、失联与有界记录

Runtime 每次 Replica 重建使用 S1 ReplicaIncarnation；本地 Ensure/Destroy 使用新的 NodeAdminIncarnation（每次 Node 管理 owner 启动产生的 128-bit 随机值）。接收消息前完成正常存储恢复；旧 incarnation 的 Start/Prepare 绝不适配到新实例。进程内重建 owner 必须先停止并收敛旧 I/O/callback，不能仅换 UUID 且让旧任务继续运行。
可信重启要求相同 Node 存储的排他 owner、旧进程已经停止或被部署隔离、持久 epoch/身份已验证；另一个进程自报新 UUID 不足以证明旧实例停止。复制 Node 身份双活、从旧磁盘回滚不属于正常恢复。

同一 Runtime incarnation 每 Group 单调 sequence、高水位和最多一个活跃 slot，保留最近完成关联结果；所有已退休旧序列拒绝，不因结果详情被裁剪而重开。Node 管理 owner 使用最多 1,024 个未折叠序列的窗口：记录 issuedThrough/retiredThrough 和窗口内 slot，连续退休前缀折叠为高水位；满窗拒绝 Prepare，不淘汰仍未决洞；同一 Group 仍最多一个活跃 hosting slot。Node 重启以新 incarnation 整体拒绝旧票据，持久 hosting 事实从 catalog 恢复。

| 情况 | 隔离未来触发 | 还必须确认 |
| --- | --- | --- |
| 原 owner 可达 | 关联退休/消费高水位证明 | 已接受成员变更 Stable 或 hosting cleanup 已收敛 |
| 原成员步骤 Leader 不可达 | 新 Leader 的 term 大于 ticket.term，且为本次 nonce 的新鲜 quorum 确认 | 当前任期提交已完成、effective=committed Stable、没有 pending config；旧日志中的变更已纳入或已被合法替换 |
| 原 Node 管理端失联 | 其他 Node 的 Raft term **不能**隔离这个 Node 的 create/destroy | 等该 Node 返回退休证明，或可信新 Node incarnation + 完成恢复的 catalog/无本地在途操作 |
| owner 重启 | 新 incarnation 使旧入口请求失效 | 重启本身不抹掉已接受磁盘/日志效果；仍须核对恢复后配置/hosting |

仅见 NOT_FOUND、单个较高 term、当前恰有 Leader、配置集合与目标相同，都不是所需证明。证明只由受信 Admin owner 响应新鲜 nonce 或读取持久已关联结果提供；浏览器不能上传 boolean 解锁。
关闭证明不一定查清历史结果。成员完成结果在源 Runtime 重启后可能丢失：S2 **不为操作追踪修改 CONFIGURATION 日志或 Snapshot 格式**。此时不能由配置相同猜成自身成功；隔离旧请求且确认实际状态已稳定后，Control 可 CLOSE 保留历史未知，再重新预览。代价是少数故障恢复需要一次新的预览，而不是复制一份 Raft 历史到控制面。
hosting v2 的 lastMutation 可以跨重启提供最近一步关联，但被后续合法变更覆盖后也不伪造旧历史。原始证据和当前状态不一致按冲突处理。

原 issuer 的本地 UNKNOWN slot 在更高任期、已提交 Stable、无本地成员/I/O 待办后，可以记录 **本地**收尾且保留 UNKNOWN，不必让恢复后的 Follower 永远挡住新 ticket。该 observation 没有自行制造 quorum；Control 释放未知 Group 操作仍另取当前 Leader 的新鲜稳定多数派证明。原本已接受且仍在执行的工作不能走这个路径。

Node 销毁先持久 tombstone，再停止 Replica 新工作并等待实际 I/O、快照安装/传输清理完成，之后才删除目录。`stopAndDrain` 的完成不是 Future.cancel；Server 受管模式关闭也等待共享协议/I/O lane 真正退出后释放 Node 存储排他锁。I/O 卡死时宁可保留锁等待进程隔离，不把超时当作旧写者已经消失。

## 6. 不会自动触发的动作与验证

### 6.1 新副本的历史起点与加入隔离

空副本不能把“当前成员集合加一个 Learner”当作 index 0 的配置。历史日志可能包含多次 Voter 替换，从错误起点重放会破坏 Joint 转换校验。S2 Ensure 使用源端持久 hosting 记录中**可验证的原始 genesis 配置**，同时固定源端已提交配置索引 `admissionAfterConfigurationIndex=K`。两者随 HOSTED 记录持久化；当前成员集合仍只由 Raft 日志或已校验快照决定。

新建 Replica 的加入隔离由 `ReplicaAdmission` 持有。直到本地已持久且已提交的配置索引大于 K，并包含自己之前，禁止投票、竞选、接受切主；即使历史 genesis 曾把这个 Node 列为 Voter，也不能提前取得投票资格。隔离期间对外显示 lifecycle=PREPARED、role=UNKNOWN、readinessReason=JOIN_ADMISSION_PENDING；历史配置不代表本次接入资格。越过加入边界后才按有效成员配置投影 LEARNER/FOLLOWER，追赶状态始终另列。加入隔离从持久 floor 与本地已提交配置重新计算，不用超时解锁，不复制一份可变成员状态。

Leader 保留完整日志时，直接通过正常 Append 追赶，按 genesis 校验每次历史配置转换；日志已压缩时使用正常 Snapshot 安装，再追其后的日志。安装的快照同样受加入 floor 约束。不得强制制造快照来掩盖日志重放缺陷，也不得放宽 MembershipLog 的转换校验。Control 在 AddLearner 提交之后再等待固定 barrier，后续晋升仍经正常 Raft 成员变更。

兼容边界：v1 hosting 导入记录没有可信 genesis 来源，不能仅凭成员集合或当前配置把它标成可信；原副本仍按已有恢复契约恢复，但不能作为新 Ensure 的 genesis 证据。新初始化受管记录和继承可信 genesis 的 S2 Ensure 可以提供该证据。无法获得可信起点时明确停止预览/执行，不自动重建、更改历史或触发新 Group 创建。

CHECK/Retire 不改变 Raft term；不能为处理成员/hosting 结果未知自动发起重新选举。原切主的人工任期恢复保持 S1 的最后人工手段和写入提示，不扩大成通用“强制恢复”。
暂时无 quorum、Node 永久丢失或存储身份不可信时，可安全停止控制尝试，但不能保证定时解除 Group 限制。受控维护需隔离旧进程和旧存储，恢复各 owner 后提供真实证据，不能在 UI 清锁。[验收 owner](../12-Control-Plane/13-Lifecycle-Acceptance.md)统一列发送/持久化/回调间竞态、重启、旧 ticket 重放和只读证明场景；当前执行的用例、结果及覆盖限制见[实施记录](../12-Control-Plane/22-S1-S2-Implementation.md)，不以设计场景列表代替实际通过证据。
