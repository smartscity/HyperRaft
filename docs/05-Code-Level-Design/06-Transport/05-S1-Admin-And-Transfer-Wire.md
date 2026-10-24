# S1 Admin 与切主线协议兼容契约

Revision **R3-S1.3 · APPROVED · 实施与验证见 Control 22**。Admin v6 的状态读 kind 9/10、result 4/5 已交付；切主 kind 11…19、result 6…9 与 Peer v2 已接入 Runtime/Server，Control/API/CLI/MGT 装配已接入；Control 显式启用治理配置后声明相应能力，执行仍须通过版本、身份与 quorum 预检。旧 kind 1…8 的请求及无新 reason 的旧结果仍编码为 v5，两端 Aeron 分流和 decoder 同时接受 v5/v6；旧无凭据切主明确拒绝。本页不改业务 Write v4、Query v2、业务日志、Snapshot 或 ElectionMetadata 的持久格式。
协议语义由 [Runtime 07](../08-Runtime/07-Leadership-Transfer-Recovery.md)拥有，状态 schema 由 [Control 16](../12-Control-Plane/16-Replica-State-API.md)拥有；这里拥有传输版本、字段编码和升级拒绝规则。

## Admin v6

保持现有 envelope 顺序：version、requestId、ClusterId、GroupId、reply endpoint、command kind。响应仍包含 status、requestId、leader hint、result kind。所有 requestId 只是 RPC 关联，不代替 operationId/ticket 幂等。
新增 command kind 9…19：

| code | command | 逻辑输入 |
| --- | --- | --- |
| 9 | Capabilities | 无；仅返回协议/特性声明 |
| 10 | ObserveReplicaState | 可选目标 NodeId；本地角色/安装阶段，Leader 可返回指定目标的复制进度 |
| 11 | PrepareTransfer | operationId、targetNodeId/targetIncarnation、inputDigest、remainingBudget |
| 12 | StartTransfer | ticket、remainingBudget |
| 13 | InspectTransfer | ticket；返回当前阶段或 INSTANCE_CHANGED/UNKNOWN，不伪造 NOT_EXECUTED |
| 14 | RetireSource | ticket、recoveryAttemptId、nonce |
| 15 | RetireTarget | ticket、recoveryAttemptId、nonce |
| 16 | ConfirmLeadership | nonce、minTermExclusive、可选 expectedConfiguration、remainingBudget |
| 17 | PrepareRevalidation | 原 ticket、recoveryAttemptId、expectedLeader/term、remainingBudget |
| 18 | RevalidateLeadership | 恢复 ticket、remainingBudget |
| 19 | InstallRetirementProof | ticket、关联来源/目标退休收据或本次 quorum 确认；只能经受信 Admin 路径 |

原 kind 1…8 的字节布局保持原义；无 ticket 的 kind 5（TransferLeadership）在升级 Server 上明确拒绝，不回退。旧无凭据嵌入式调用同样不能绕过 Runtime slot。
新增 result kind 4…9 分别为 capabilities、ReplicaState、ticket、attempt observation、retirement receipt、leadership confirmation。原结果 0…3 保留。v6 的 typed reason 字段与顶层 status 分离，区分 PRECONDITION_CHANGED、TICKET_EXPIRED、TICKET_RETIRED、INSTANCE_CHANGED、TRIGGER_CONSUMED、NO_QUORUM_EVIDENCE 和 UNKNOWN_OUTCOME；不从异常文本解析协议结果。

typed reason 的具体布局为：仅 v6、失败 status、result kind 0 时，结果后可追加 `1-byte reasonSchema=1 + ProtocolText reasonName`；无 reason 时不写扩展，保留已交付的状态读与旧结果字节。成功结果不允许 reason，未知 reason/schema 和多余尾随数据拒绝。未实现切主的早期 v6 decoder 会拒绝这类新失败回复，不会误判成功；没有 mutation 降级或回退重发。

## 字段编码与边界

- 多字节数值 big endian；term、index、sequence、budget 为 64-bit 非负整数（sequence/budget 必须正）；overflow/非法负值拒绝。
- Node/Group/Cluster 使用既有 ProtocolText 的 length-prefixed UTF-8，最大 1,024 bytes；UUID/incarnation/nonce 固定 16 bytes，digest 固定 SHA-256 32 bytes；nullable 值采用显式 presence byte。
- Ticket 字段顺序采用 Runtime 07 第 3 节表述的顺序；普通 ticket 增加 purpose=TRANSFER，恢复 ticket 为 REVALIDATE_TERM，引用原 operationId/recoveryAttemptId，目标只能是本次核验的 Leader 自身。二者不能互换调用 Start。
- 配置摘要采用 `"hyperraft-membership-v1"` 域分隔，接着写 1-byte kind（Stable=1/Joint=2）、64-bit configurationLogIndex，依次写 old Voter、new Voter、old Learner、new Learner 集合；各集合按 NodeId UTF-8 无符号字节序排序，集合前写 32-bit count、元素按 ProtocolText 编码，Stable 的 old 集合为空。inputDigest 用 `"hyperraft-transfer-v1"` 域分隔，再按 ProtocolText 写 cluster/group/target，最后写 1-byte purpose（TRANSFER=1 / REVALIDATE_TERM=2）；不依赖 JSON 属性顺序或 toString。
- 新增可扩展状态/收据 body 用 schemaVersion=1 + length-prefixed UTF-8 JSON，字段与 owning 文档同名，64-bit 数值用十进制字符串；枚举使用固定字符串，不把 Java ordinal 写入协议。未知 schema 主版本拒绝；未知可选字段忽略，必需证据缺失拒绝作为成功证明。
- Admin frame 仍最多 64 KiB，成员上限 256；状态观察超限明确失败/标不可用，不截断安全证明。proof 不包含完整投票消息列表，quorum 判断仍由既有 ReadIndex owner 完成。
- Decoder 校验 payload 消耗完毕、所有身份与 envelope 一致、长度/枚举/摘要合法，拒绝尾随数据、损坏、混合身份与不支持版本；未知 outcome 不能降级成普通 SUCCESS。

## Peer v2 的 TimeoutNow

Peer v2 保留 envelope 的 source/Cluster/Group/requestId 和 64 KiB payload 上限。普通 Vote/Replication/Snapshot 的 payload 语义不变；TimeoutNow payload 改为固定 version 1、ticket、barrierIndex，按上面的编码。
升级 Server 可读旧 Peer v1 的普通 Raft 消息用于滚动过渡，但拒绝旧 v1 TimeoutNow；不得将缺 ticket 的消息补默认值后执行。新帧不兼容的节点返回/记录 UNSUPPORTED，不自动发送旧触发。
所有选举投票仍使用现有 Vote/VoteResult；不增加“强制投给某节点”的字段，也不把票据塞进业务日志。

## 升级矩阵与启动限制

| 组合 | 读状态 | S1 切主/恢复 |
| --- | --- | --- |
| 新 Control + 全部相关新 Server | 使用新状态协议 | 通过特性、身份、配置与 quorum 预检后可用 |
| 新 Control + 部分旧 Server | 新 Node 显示新状态，旧 Node 标 UNSUPPORTED/UNKNOWN | 当前 Group 全部 Voter 与目标尚未升级时禁止，不走旧 kind 5 |
| 旧 Control/CLI + 新 Server | v5 旧 Observe 等读继续 | 旧一段式/无 ticket 切主明确拒绝；不能声称满足 S1 |
| 旧 UI + 新 Control | 原有读字段不变 | 旧 HTTP 切主返回 TRANSFER_API_UPGRADE_REQUIRED |

推荐升级顺序：停止旧 Control 的治理 admission → 升级 Server/Client 并禁止旧 TimeoutNow 和旧 TransferLeadership → 确认当前全部 Voter/目标特性与配置 → 发布新 Control/MGT → 通过新鲜 quorum 确认开启 S1。
不承诺混合版本期间的人工切主可用性，也不把该升级过程称为零停机验证。新版本节点后来晋升为 Voter 前也必须满足同一能力 gate；不因一次缓存能力查询永久放行。
“全部 Voter 已升级”是启用时核验并由部署版本下限维持的前提，不要求每次恢复都在线探测全部 Voter。运行时依靠受支持的当前 Leader/目标和新鲜 quorum 证明；已升级的旧目标故障不会因此迫使等待它上线。发现回滚/版本下限失效就关闭新治理 admission，不把旧能力缓存当作升级证明。

旧 v1 HTTP admission 收据缺 sourceTerm/ticket，作为 LEGACY_UNKNOWN 保留历史。启用新协议前必须确认所有当前 Voter 已升级、旧入口禁用，旧发送进程已停止，并取得当前 Leader/quorum；新端对旧无凭据触发的拒绝才使它们失去未来效力，不能凭“读不到旧任务”清除。
在还有未退休的 S1 凭据时不允许回滚到接受旧入口的二进制，也不删除/回滚 Control journal。Control journal 丢失时关闭治理；恢复权威备份并证明无旧发送者，或执行所有相关 Replica 的受控重建运行 incarnation、禁用旧入口并重新取得 quorum 的维护流程。不能将打开一个空目录当作安全恢复；该维护流程不属于普通“再次切主”按钮。

## 实施验收

实施必须增加 codec round-trip/边界/旧新矩阵、伪造来源/过期 incarnation、旧票据重放和升级期间旧消息延迟测试；只在真实执行后标 PASS。状态读 codec、新旧 envelope 分流及实际网络验证见[实施记录](../12-Control-Plane/22-S1-S2-Implementation.md)。切主/恢复 codec、真实网络与进程验收的执行结果也统一见该记录；本线协议不改变业务日志或业务快照格式。

S2 新接收者的 S1 状态投影采用 `UNKNOWN + lifecycle=PREPARED`，`readinessReason=JOIN_ADMISSION_PENDING`，此时 `election.phase=NONE`。这表示本地加入隔离，尚未取得本次成员资格；Membership 样本仍为已校验的历史配置，不能为了界面一致篡改其成员列表或 digest。其加入被提交后回到 RUNNING 并依有效配置投影；失败/停止且未加入时显示 UNKNOWN 与真实生命周期，不宣称已经入组。PREPARED 禁止 FOLLOWER/CANDIDATE/LEADER 投影。
