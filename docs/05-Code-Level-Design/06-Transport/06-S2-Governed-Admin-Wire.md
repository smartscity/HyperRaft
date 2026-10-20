# S2 受控 Admin 的版本与升级

Revision **R3-S2.2 · 2026-10-20 · IN_REVIEW · 未实现**。
当前代码仍为 Admin v5；S1 拟议 v6 仍未实现。本提案在 [S1 wire](05-S1-Admin-And-Transfer-Wire.md) 之上定义 Admin v7；不把 v6 当成已发布版本。[Runtime 08](../08-Runtime/08-Governed-Rebalance-Steps.md)拥有动作语义，本文只拥有编码和兼容。

## Admin v7

保留 v6 envelope、kind 1…19 的布局；受控模式拒绝旧无票据的 EnsureReplica、DestroyReplica、ChangeMembership、TransferLeadership。普通读和 Snapshot trigger 保留原协议，但 Snapshot install 与销毁仍由 lifecycle owner 互斥。

| kind | 命令 | 输入（固定顺序） |
| --- | --- | --- |
| 20 | ObserveGovernance | nonce、remainingBudget；返回当前配置与本地 hosting/gate 事实，Leader 上的配置确认复用 ReadIndex |
| 21 | PrepareStep | authorityId、operationId、stepId、inputDigest、action、expectedOwner、expectedVersions、actionInput、remainingBudget |
| 22 | StartStep | ticket、remainingBudget |
| 23 | InspectStep | ticket、nonce、remainingBudget |
| 24 | RetireStep | ticket、recoveryAttemptId、nonce、remainingBudget |

action 取固定 code：1=MEMBERSHIP、2=ENSURE_REPLICA、3=DESTROY_REPLICA；切主不在此枚举，沿 S1。actionInput 使用现有成员动作/source/target/retain、Replica seed 或 CommittedRemoval 的语义；不得夹入另一个任意 AdminCommand。动作与 expectedVersions 必须一致：

- MEMBERSHIP：issuerNode、Replica incarnation、term、configurationLogIndex、membershipDigest；新增/晋升的目标另带 incarnation，移除目标只核对配置内身份；替换另带 source/target 身份。
- ENSURE/DESTROY：issuerNode、NodeAdminIncarnation、catalogEpoch、catalogRevision、本地 Group hostingState；Destroy 另核对移除证明中的配置与 nonce。
- Ticket 顺序：authorityId、operationId、stepId、inputDigest、ClusterId、GroupId、issuerNodeId、issuerIncarnation、issuerSequence、action、expectedVersions。issuer 在自己的 slot 校验不可变输入摘要，不能仅凭客户端重组 ticket 受理。

新增 result kind 10=GovernanceObservation、11=StepTicket、12=StepObservation、13=StepRetirement；继承 S1 result 0…9。语义 body 为 version=1 + uint32 长度 + UTF-8 JSON，字段与 owner 同名，枚举固定字符串，64-bit 整数十进制字符串。必需字段缺失/未知 action 或 schema 主版本拒绝；不可将未知结果降为 SUCCESS。
所有固定数字 big endian；UUID/nonce/incarnation 为 16 bytes，digest 为 32 bytes；身份使用既有 ProtocolText。可选值先 presence byte，版本整数非负，sequence/budget 为正。frame 仍≤64 KiB，成员≤256；任一超限明确拒绝，不裁剪成员/证据来塞入 frame。`inputDigest` 使用 Control 19 的规范值编码和域 `hyperraft-admin-step-v1`，包含全部 actionInput、expectedVersions、authority/operation/step/Cluster/Group/issuer；超大输入在准备前拒绝。

typed reason 增加 AUTHORITY_MISMATCH、STEP_BUSY、STEP_RETIRED、PRECONDITION_CHANGED、INSTANCE_CHANGED、ACCEPTED_PENDING、EVIDENCE_UNAVAILABLE、STORAGE_UNAVAILABLE。RPC requestId 只关联回复；幂等身份为 ticket/step，不是 requestId。Client Admin adapter 不因 NOT_LEADER、timeout 或连接重建自动重发 Start；查询可在共享预算内重做。

Peer 沿 S1 的 v2 TimeoutNow；正常复制、投票和 Snapshot payload 不因 S2 增字段。S2 不改 CONFIGURATION payload、业务日志/快照和 ElectionMetadata 格式；Node hosting catalog 升为独立 v2，见 Storage owner。

## 能力门禁与旧新矩阵

新能力：`rebalance-plan-v1`（Control）、`governed-admin-step-v1`（相关 Server/Runtime）、`hosting-version-v2`（hosting 节点）。必要切主还要求完整 S1 能力。启用/新增成员时核验全部相关 Voter 和 hosting Node 已升级，并由部署维持最低版本；运行时使用当前 Leader/动作 owner 的新鲜确认和 quorum，不要求故障的待移除 Voter 每次都在线。发现版本回滚或覆盖未知就停新治理，不能靠过期缓存证明已升级。Control/hosting 元数据须支持强制原子发布，成员日志的持久性须为 SYNC_CONFIRMED；NON_SYNC/UNKNOWN 不获得本提案的执行资格。

| 组合 | 行为 |
| --- | --- |
| 全部相关新 Server + 新 Control/Client/MGT | 明确启用受控治理、通过身份/版本/持久化检查后提供计划执行 |
| 新 Control + 混合/未知相关 Server | 允许有明确未知标识的诊断/草稿；禁止 S2 执行，不能降级旧 mutation |
| 旧 Control/嵌入式入口 + 已启用受控治理的 Server | 旧裸成员/hosting/切主拒绝；不能绕过 expected-version |
| 旧 UI/CLI + 新 Control | 旧无绑定 Rebalance 返回 REBALANCE_API_UPGRADE_REQUIRED；读接口兼容 |
| 运行中发现版本回滚/authority 不匹配 | 停新步骤，保留未决意图；查询支持的证据，必要时维护恢复 |

启用顺序：停止旧 Control admission 并安全收尾/隔离旧操作 → 停旧发送者 → 升级相关 Server/Client、迁移 hosting v2 → 配置唯一 authorityId 并拒绝旧入口 → 显式初始化 S2 store → 预检后开启新 Control/MGT。未知旧操作不能通过清空旧收据解决；旧消息因新 Server 拒绝旧格式才失去新增效力，已接受日志/磁盘效果仍需核对稳定。
不能在单个 Node 升级后宣称某 Group 全能力可用；后续新 Voter/新 hosting Node 进入前也过同一门禁。升级影响治理可用性，未声称滚动期间切主/Rebalance 可用或无停机。
未决 S2 记录存在时禁止回滚到接受裸 mutation 的二进制或还原旧 Control/catalog 镜像。已激活 hosting v2 后旧二进制必须拒绝未知版本，不做自动降级转换。没有新增外部协调服务或 Control 多实例租约。
