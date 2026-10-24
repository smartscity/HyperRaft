# 单次切主的凭据、撤销与任期隔离

Revision **R3-S1.4 · APPROVED for S1/S2 implementation**。本页拥有 Runtime 的切主尝试和失效证明；Control 的 HTTP、持久收据和显示由 [Control 17](../12-Control-Plane/17-Leadership-Transfer-Operations.md)拥有。已接入票据与显式恢复；当前验证及交付状态见 [Control 22](../12-Control-Plane/22-S1-S2-Implementation.md)。只覆盖同一个 Cluster 内、同一个既有 Raft Group；不引入目录、外部 etcd、跨群身份或容灾写权限。

2026-10-20：S1-REVALIDATE 的恢复行为获用户认可，条件为最后的人工手段、禁止自动触发、执行前明确提示写入影响；见 [Control 批准记录](../12-Control-Plane/17-Leadership-Transfer-Operations.md)。本页具体协议契约仍 IN_REVIEW，未授权实现。

## 1. 为什么不能用超时解锁

当前 `LeadershipTransferOperation` 只有瞬态 target/barrier/deadline，`TimeoutNow` 只有 term/barrier。Control 超时不排除 Start 仍在队列里，或 TimeoutNow 仍在网络中。单纯查到 NOT_FOUND、当前有 Leader、等待了 30 秒，均不能证明旧意图失效。

本提案区分两个结论：

- **历史结果**：旧目标是否曾经当选，可以永久未知。
- **未来效力**：旧 Start/TimeoutNow 是否还可能产生新的有效切主。这个结论有证据后，才允许新意图。

历史未知不必永久占住控制权限。安全解锁不恢复旧意图，也不撤回已发生的选举。

## 2. 对象与唯一 owner

| 提议对象 | owner / 状态 | 不变量 |
| --- | --- | --- |
| `ReplicaIncarnation` | Runtime 装配；每次本地 Replica 建立/恢复生成新的 128-bit 随机身份 | 接入消息前建立；不复用，不从旧快照恢复；与 NodeId、ClusterId、GroupId 一起核对 |
| `TransferTicket` | Runtime 签发的不可变协议值 | 固定源任期、源/目标 incarnation、目标和成员版本；不是可转移的写权限令牌 |
| `SourceTransferSlot` | 源 Replica 串行 owner | 每 Group 最多一个准备/执行中的尝试；串行签发、单次启动、单次触发、关闭和高水位 |
| `TargetTransferGate` | 目标 Replica 串行 owner | 在开始选举前消费或撤销 ticket；重复/已撤销/旧 incarnation 的触发不能开始另一轮选举 |
| `LeadershipConfirmation` | Runtime 复用 ReadIndex | 有当前任期提交、当前配置 quorum 与新鲜请求关联；不是普通 Observe 或缓存 Leader hint |

State 封装尝试阶段，Value Object 封装凭据与证据；复用 Election、Membership、ReadIndex 和 Factory。Storage/Transport 完成回到已有 Replica owner，不新增线程、通用工作流或持久总角色。Core 只放无基础设施依赖的协议值，HTTP 与 Control journal 不进入 Core/Consensus。

## 3. 一次性凭据和正常流程

`TransferTicket` 的逻辑字段：`operationId, clusterId, groupId, sourceNodeId, sourceIncarnation, sourceTerm, sequence, targetNodeId, targetIncarnation, configurationLogIndex, configurationDigest, inputDigest`。
`sequence` 为源 incarnation 内单调递增正整数；溢出拒绝签发，不回绕。来源和目标必须是同一 committed Stable 配置中的 Voter。配置摘要使用确定性成员编码，见 [wire 契约](../06-Transport/05-S1-Admin-And-Transfer-Wire.md)。

1. **准备**：源执行新鲜 ReadIndex 确认，校验目标的 incarnation、资格、可达性及当前配置，签发 ticket，占用一个有界 slot。准备不发送选举消息，不修改 term/vote/成员。相同准备请求返回原 ticket；不同输入冲突。slot 本地超时可释放，但旧 ticket 必须继续被高水位拒绝。
2. **启动**：Control 先持久记录 SEND_INTENT，再只发送一次 `StartTransfer(ticket, remainingBudget)`。源检查完整 ticket、当前 term/role/config、slot 和本地期限。前置条件变化返回明确拒绝；不能换 Leader 重新发送。
3. **追赶**：接受时固定 `barrier=lastLogIndex`，沿用正常复制追赶。配置改变、任期改变、关闭或期限耗尽停止该尝试的新增触发。
4. **触发**：源先将 slot 置为 TRIGGER_DISPATCHED，再尝试将 `TimeoutNowV2(ticket, barrier)` 放入发送通道；任何不确定的发送失败按已可能发出处理。每张 ticket 至多发一次语义触发。
5. **目标消费**：目标在同一个串行事件中校验 incarnation、source 为当前 Leader、currentTerm==sourceTerm、相同 committed Stable 配置、日志达到 barrier、票据未消费/撤销；先消费 ticket，再进入 sourceTerm+1 的正式选举。term/self-vote 持久化成功后才发送 RequestVote。旧异步 completion 必须重检 incarnation、round/term 与有效生命周期。
6. **观察**：目标通过正常 quorum 当选，并经新的 LeadershipConfirmation 验证后，Control 才确认目标当前领导。选举结束后的服务就绪仍独立检查 apply/current-term commit。

准备期限与 remainingBudget 只用于释放资源，不用来证明另一个节点的时钟已经过期；不要求跨机器单调时钟可比较。成功后不会继续提名，也不会因结果响应丢失而重新启动 ticket。
已可能触发的 slot 到期后进入 `RETIRED_AWAITING_PROOF`，释放工作资源但保留一条未隔离凭据；普通 Prepare 不能越过它。取得本页第 7 节的关联证明后才释放治理准入。`REVALIDATE_TERM` 只能作为该凭据的显式恢复子动作占用同一 slot，不是允许第二个目标并发切主。
Control 可经受信 Admin 路径提交其实际取得的完整退休收据，由 Runtime 校验 ticket、来源、nonce 和阶段后安装；不接受 HTTP 调用者提交的布尔解锁值。协议信任模型仍是可信集群/Control，未增加抵抗恶意管理端伪造证据的承诺。

## 4. 同任期撤销：一定处理迟到消息

`RetireSource(ticket)` 和 `RetireTarget(ticket)` 是撤销控制凭据，不发起选举、不写业务数据。均可在明确的恢复尝试中幂等调用；自动收尾只向每个所需端点发一次，丢回复后只查询。

源端处理 `RetireSource` 时，与 Start、复制完成和触发发送串行化：

- 关闭 slot，提升退休 sequence 高水位；即使 Start 尚未收到也拒绝以后到达的同一 ticket。
- 从未进入 TRIGGER_DISPATCHED，且所有旧 completion 已失去推进资格：返回 `SOURCE_CLOSED_NO_TRIGGER`。
- 已可能发出：返回 `SOURCE_CLOSED_TRIGGER_POSSIBLE`，还需要目标端证明或更高任期证明。
- 源 incarnation 已变：旧 Start 已失效，但旧 TimeoutNow 可能已发出；返回 `SOURCE_INSTANCE_CHANGED`，不能推断从未触发。

目标处理 `RetireTarget` 时，与 TimeoutNowV2 消费串行化：

- 未消费该 ticket：先推进退休高水位，再返回 `TARGET_CLOSED_NOT_CONSUMED`。即使触发还在网络中，之后也会被拒绝。
- 已消费或存在该票据启动的选举持久化：返回 `TARGET_CONSUMED`，不取消 Raft 选举，不撤销 term/vote。需要更高任期 Leader 的证明。
- 目标 incarnation 已变：旧触发会被拒绝，但重启前可能已发送投票请求；返回 `TARGET_INSTANCE_CHANGED`，不能伪称从未选举，也走更高任期证明。

源的退休高水位与目标的 `(sourceTerm, retiredSequence)` 高水位、最多一条当前任期消费记录由各自 owner 保存，空间为每 Group 常数级，不保存无限 ticket 集合。一个任期只有一个合法 Leader 签发源序列；相同任期但来源身份冲突一律拒绝。目标按有效 Leader/配置验证后才接受撤销，不能让任意来源推进高水位。
高水位不按时间淘汰；term 前进可淘汰被 term 检查覆盖的旧记录，incarnation 改变可丢弃旧票据记录。重启改变 incarnation，所有旧票据失效，不需要另造一份 Server 切主 WAL。已存在的 term/vote 仍必须满足 Raft 的持久化要求。
退休请求不能把源高水位提高到从未签发过的 sequence；来源/输入摘要不匹配返回冲突。历史详情已被有界压缩时只能返回 RETIRED/UNKNOWN_HISTORY，不能凭高水位编造 SOURCE_CLOSED_NO_TRIGGER 或曾当选的历史；准入结论仍按下面的关联证明判断。

## 5. 更高任期证明：不必等旧目标恢复

对当前 Leader 请求 `ConfirmLeadership(nonce, minTermExclusive, expectedConfiguration)`：

- 复用 [ReadIndex](06-Read-Index.md)，先有本任期提交，再取得与新 nonce 关联的当前有效 quorum ACK；结束时重检 Leader、term、配置。
- 返回 `clusterId, groupId, leaderId, incarnation, term, configurationLogIndex, configurationDigest, readIndex, nonce`。
- 收据只在请求关联的 Control 恢复决策中使用，不把旧缓存证明用于新 mutation。它依赖既有可信 Admin/Peer 身份边界，不是新增拜占庭证书或 PKI。
- 若确认的 `term > ticket.sourceTerm`，旧意图可标为 `TERM_FENCED`，不必联系旧源/目标的每一个节点。

依据与设计推导：旧 Start 被精确 sourceTerm/incarnation 限制；旧 TimeoutNow 只能在目标 term==sourceTerm 时启动 sourceTerm+1 的竞选。如果已经有更高任期的合法 Leader，该旧触发不能赢得同任期的另一个 quorum，也不能借同一 ticket 再提高任期。更高任期消息拒绝旧任期请求。该推导依赖 [Raft 的单任期投票、任期单调与 quorum 相交规则](https://raft.github.io/raft.pdf)，仍需故障验收，不是现有实现证明。
目标之后因真实选举超时进行的正常选举继续；这里隔离的是旧控制触发，不保证未来永不换主，也不阻止正常协议消息。

不能用“当前看到 term 较大”替代该确认：一个孤立 Candidate 也可能拥有较大 term。配置变化时停止收据复用并重新确认；S1 不在 Joint 中开始新的治理切主。

## 6. 旧目标永久失联、仍是原任期时的出口

若源已关闭但目标不能确认，当前合法 Leader 又仍在 sourceTerm，不能按超时放行。同一任期的 ReadIndex 只能证明当前有 quorum，不能证明旧目标没有迟到触发。

提供一个**仅显式选择**的恢复动作 `REVALIDATE_TERM`（控制台：“重新选举以恢复控制”）：

1. Control 先核对旧 ticket 和当前 Leader；若已经可取得更高任期证明，直接只读完成，不发选举。
2. 若仍为原任期，当前 Leader 在 committed Stable 配置下取得新鲜 quorum 确认，并准备一张同样受 incarnation/expectedTerm/单次消费保护的恢复凭据。
3. Control 持久记录本次恢复 SEND_INTENT，只向该 Leader 发一次 `RevalidateLeadership`。该 owner 停止原 Leader 工作，进入下一任期正常竞选；通过既有 Election owner 持久化自投票并请求正常投票。
4. 不指定或保证获胜者，不缩 quorum、不改成员、不直接写 role=LEADER。任何正常获选者均可提供 term>旧 sourceTerm 的确认，旧请求被隔离后再允许用户提交新的切主目标。
5. 响应丢失不重发；恢复触发也有 expectedTerm 与单次凭据，不会因迟到响应启动第二轮。后续检查要覆盖原切主及本次恢复两份可能在途的凭据。

这个显式恢复行为已按上述人工约束认可，尚无实现 API。停止原 Leader 工作到新 Leader 满足服务就绪之间可能无法完成新写入；不保证原 Leader 留任，没有 <1 秒保证，禁止自动执行或藏在“刷新”按钮中。
恢复的**准备**过期不能造成额外永久锁定：旧恢复 ticket 经源 owner 确定关闭且从未触发（`SOURCE_CLOSED_NO_TRIGGER`）后，可在一次新的显式恢复请求中签发新 recoveryAttemptId/ticket。旧 sequence 仍被高水位拒绝；Control 先持久保留该无触发证明再替换已失效的恢复凭据。最多仍保留一张未决恢复凭据，没有自动重试，也没有第二次已触发的恢复选举。已可能触发、已消费或仅历史未知的恢复凭据不得走此替换分支；它们继续等待原凭据的有效证明。
无可确认 Leader/quorum、Joint 未收敛、能力或持久性不满足时拒绝该动作；让正常 Raft 恢复网络/节点后再检查。控制面不能保证网络分区期间一定在固定秒数内恢复切主权限。
预检只能确认当时的多数派；执行中再次分区可能使选举长期无法收敛。Control 的 30 秒预算不约束 Raft 故障恢复时间；到期不回滚持久 term/vote、不恢复旧任期写权限，也不关闭正常选举。已提交历史按正常 Raft 保留，在途客户端结果可能未知。
未采用本动作且旧目标一直不可达、合法 Leader 长期维持原任期时，可以持续提供业务服务，却一直缺少解除旧意图所需的证明。这是治理排他可能无限期保留，不是执行线程或整个 Group 一直阻塞；具体场景和操作选择见 [Control 17 §5](../12-Control-Plane/17-Leadership-Transfer-Operations.md)。

## 7. 准许新切主的判定

对本 Group 所有未决的切主/恢复凭据，至少满足以下一种：

| 可接受的旧意图失效证据 | 还需要什么 |
| --- | --- |
| Control journal 明确未经过 SEND_INTENT，且所有旧发送任务已退出/失效 | 新鲜当前 Leader/quorum、Stable 配置和新目标预检；准备 slot 关闭或期限结束 |
| SOURCE_CLOSED_NO_TRIGGER | 同上；不需要联系目标 |
| SOURCE_CLOSED_TRIGGER_POSSIBLE 或 SOURCE_INSTANCE_CHANGED，加 TARGET_CLOSED_NOT_CONSUMED | 同上；源关闭与目标撤销都必须精确匹配 ticket |
| term 大于所有未决凭据 sourceTerm 的 LeadershipConfirmation | 新目标预检；不需要等旧源/目标上线 |

新操作必须使用新的 operationId/ticket；原票据永不 Resume/重放。新准备与最终 Start 在 Runtime 再校验事实，即使 UI 已显示“可以再次切主”，状态变化仍可明确拒绝。
`NOT_FOUND`、进程重启、操作 Future 失败、旧目标从列表消失、DNS 改动、手工删除锁文件均不构成上述证明。

## 8. 信任、资源与验收边界

依赖正常 Raft 持久 term/vote、唯一 Node/Replica 运行身份和合法成员变更；磁盘回滚、强制 bootstrap/重用 GroupId、旧二进制绕过新入口不在该证明内，必须拒绝治理 admission。
所有副本治理入口包括 Rebalance/Drain/嵌入式调用都经过 Runtime 的同一资格/slot 校验；旧无凭据 TransferLeadership/TimeoutNow 不能绕过。共享 worker、既有 bounded mailbox，禁止阻塞协议线程。
source/target 重启使票据失效的规则要求：旧实例全部 completion 失效后，新 incarnation 才接受消息。不能让两个进程同时持有同一 Node 身份。
预算与排他恢复由 [Control 操作](../12-Control-Plane/17-Leadership-Transfer-Operations.md)和[预算 owner](../12-Control-Plane/12-Operation-Budgets.md)拥有。验收须包含在两个网络方向延迟旧消息、撤销竞争、重启前后投票持久化、目标永久失联、恢复自身丢响应和旧实例 completion；全部尚未运行。
