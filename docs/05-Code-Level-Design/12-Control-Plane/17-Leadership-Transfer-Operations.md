# S1 人工主动切主、未知结果与恢复接口

Revision **R3-S1.4 · APPROVED · 已接入实现，验证见 22**。本页 API、持久收据和撤销协议已获 S1/S2 施工批准，范围及当前验证见[实施记录](22-S1-S2-Implementation.md)；下文“待审/未实现”等讨论记录保留历史语境，不覆盖该批准。ticket、撤销证明与任期隔离由 [Runtime 07](../08-Runtime/07-Leadership-Transfer-Recovery.md)拥有。不把历史未知强行改成失败，也不要求查清全部历史才能解除旧意图。

**部分批准记录 · 2026-10-20**：用户明确“这个恢复方案认可，保留为最后的人工手段，不能自动触发，执行前明确提示写入影响”。S1-REVALIDATE / R3-S1.4 的恢复行为与取舍记为 **APPROVED**；保留正常投票、写入影响和无固定恢复上界的说明。此批准不等于本页所有 API/持久格式/线协议细节获批，也不授权实现或 Architecture Freeze。后续 S2.1 行为亦获认可，当前审阅为 [S2.2 Rebalance 契约](21-Rebalance-Durability-Recovery-Review.md)。

## 操作人员视角：一次切主与超时之后

人工主动切主是独立入口：为某个 Group 选择一个现有 Voter，尝试让它通过正常选举成为 Leader，不调整副本放置。Rebalance 另有预览、计划和执行入口；它的某个步骤可以复用切主机制，但人工切主不创建或执行 Rebalance。

1. 你点击一次“切到 B”，系统最多启动一次切主尝试。即使回复丢失、路由变更或 Control 重启，也不会自动重新向另一个 Leader 推荐 B，更不会改选 C。
2. 系统可以继续查询这次操作的结果；查询只是看状态，不是再次切主。准备、推进和收尾共用一个总期限，不能每查一次或每重连一次又重新计时。
3. 到总期限仍不确定，界面结束等待并显示“结果未知”，以及最后观察、缺少的证据和下一步。执行线程、观察任务不会为这次操作一直占着。
4. “结果未知”和“能否再次切主”分别显示。只要证明旧请求已经不能再引发新的有效切主，重新检查当前条件后就可以创建新操作；不必永远追查上一次到底成功过没有。
5. 如果还不能证明旧请求失效，只阻止该 Group 的冲突治理操作，并给出恢复原因。正常业务是否可用由 Raft 自己决定；Control 不因这条未知记录主动停业务，其他 Group 的操作也不因此等待。

这里“不重试”指不重复人工切主意图；Raft 自身必要的日志复制、心跳和正常选举仍运行。当前代码尚有 NOT_LEADER 后再次发送的路径，故此项是**已定方向的实现差距**。下文的具体 API、期限默认值、持久化和恢复动作仍为待审设计。

## 1. 对外 API 与单次发送

新 UI 的一次“切主”动作调用准备和执行两个 API；中间不增加人工审批步骤。两段式用于让执行请求始终引用一个已持久登记、不可重用的 operationId，避免迟到 HTTP 重发被重新解释成一个新切主。

| 路由 | 输入 / 权限 | 结果 |
| --- | --- | --- |
| POST `/api/v1/groups/{g}/leadership-transfers` | `{target}` + Idempotency-Key；LEADERSHIP_TRANSFER | 202；创建并准备一个意图，返回 operationId 与 PREPARING/PREPARED；此接口本身永不触发选举 |
| POST `/api/v1/operations/{id}/execute-transfer` | 空 body + Idempotency-Key；同资源 LEADERSHIP_TRANSFER | 202；仅 PREPARED 且未过期的意图可启动；持久登记后唯一发送 Start |
| GET `/api/v1/operations/{id}/leadership` | OPERATION_READ | 持久结果/最近证据的投影；不因 GET 重发或重新选举 |
| POST `/api/v1/operations/{id}/leadership-recovery` | `{mode: CHECK/RETIRE/REVALIDATE_TERM, expectedRevision?}` + Idempotency-Key | 202；一个有界 recoveryAttempt；CHECK 要求 OPERATION_READ，RETIRE 要求 LEADERSHIP_TRANSFER；REVALIDATE_TERM 另要求新权限 LEADERSHIP_RECOVERY，并必须提交 detail 的 operationRevision |

所有输入都是 Control 已登记的目标/operationId；HTTP 不允许调用者填 sourceTerm、quorum 证明、ticket 或“强制解锁”标志。
`operationRevision/expectedRevision` 为十进制字符串。REVALIDATE_TERM 必须在当前操作版本上受理；受理时原子推进版本，迟到页面或重复旧请求不能因旧恢复记录被有界裁剪而再触发选举。最近同 key 返回原记录；更早版本返回 409 PRECONDITION_CHANGED，要求重新核对及人工确认。CHECK/RETIRE 不触发选举，保留最近 key 去重；较老诊断收据不承诺永久找回。
同一 execute 的重复 key 或另一个 key 都只能返回原发送账目，不能重新启动同一 operation；输入不同冲突。已被归档的 operationId 返回 410，未知 id 返回 404，均不创建新操作。
准备 key 在收据保留期间幂等；过期收据不再承诺永久找回。即使过期 key 再次创建准备意图，它也没有执行权限，旧 execute 仍绑定旧 id；客户端不得在原动作 deadline 后自动执行迟到准备结果。重新点击才创建新的意图。
若准备时已通过新鲜 quorum 确认目标就是 Leader，直接 SUCCEEDED/ALREADY_LEADER，不分配可执行 ticket，发送次数为 0。

现有一段式 POST `/groups/{g}/leadership` 在启用 S1 协议后返回 409 `TRANSFER_API_UPGRADE_REQUIRED`，不能内部悄悄转换成新的自动重试入口。新 CLI 同样调用准备/执行流程。读 API、旧 OperationStatus 枚举不变；这是一项明确待审的 mutation API 兼容变化。
既有 DELETE `/operations/{id}` 仍要求 OPERATION_CANCEL：尚未发送时终结发送任务并关闭准备 slot；已可能发送时转入同一次有界撤销收尾，不能立即返回“已取消且从未影响选举”。只有收到未触发证明才记录 CANCELLED_BEFORE_TRIGGER，否则保留未知结果和独立 resolution。

## 2. 操作结果与下一次准入分开

新 detail 保留现有 `PENDING/RUNNING/SUCCEEDED/FAILED/CANCELLED/INDETERMINATE`。新增 detail 字段如下：

| 字段 | 含义 |
| --- | --- |
| target / sourceLeader / sourceTerm | 本次固定意图，不能随观察到的新 Leader 改写 |
| phase | `PREPARING/PREPARED/CATCHING_UP/ELECTION_REQUESTED/OBSERVING/RETIRING/FINISHED` |
| sendState | `NOT_SENT/SEND_INTENT/SENT_OR_UNKNOWN`；不是“肯定远端执行”标志 |
| result | `ALREADY_LEADER/TARGET_CONFIRMED/REJECTED/CANCELLED_BEFORE_TRIGGER/UNKNOWN_OUTCOME`，加类型化 reason |
| resolution | 后续追加的 `UNRESOLVED/GOAL_OBSERVED/RETIRED/TERM_FENCED`，含证据引用与时间；不篡改初次超时结果 |
| retryAdmission | `ALLOWED/BLOCKED/UNKNOWN`，附 `blockingReason / blockingOperationId`；没有丢弃已知历史的“重置” |
| recovery | 最近 recoveryAttemptId、模式、阶段、预算消耗与 outcome；旧尝试有界归档 |
| observedLeader / observedTerm / readiness | 最近实际状态，独立于意图；标采样来源/时间和是否新鲜 quorum 确认 |

例如可同时显示 `INDETERMINATE · TERM_FENCED · ALLOWED`：上次是否曾成功未知，但旧命令已无效，允许提交新的切主。新 POST 仍要做当前状态预检。
不能显示“已失败所以可以重试”：历史 FAILED 可能发生在选举触发之后；排他只由证据解除。
PREPARING/PREPARED 对应 PENDING；execute 被持久受理后才 RUNNING。准备阶段的异步工作结束不代表整个操作成功。专属 `LeadershipTransferIntent` 拥有合法阶段和发送/退休不变量，通用 Operation view 只投影诊断状态；共享 admission/worker/audit 复用，不能让通用 Coordinator 在 prepare 返回时自动 complete/release。PREPARED 不长期占用 worker，过期按共享有界调度或后续访问回收，任何 execute 都重新检查期限。

## 3. 有界生命周期

默认预算由 [12](12-Operation-Budgets.md)拥有：从准备意图受理起总计 30 秒，前 20 秒准备/追赶/观察，最后最多 10 秒只做收尾；全程最多 20 轮只读观察，各 RPC 至多 3 秒且不超过剩余预算。PREPARED 票据只在原推进截止前有效（最多 20 秒）；execute 不重置预算，过期不执行。两个 HTTP 调用共享同一个意图期限，不叠加成两次 30 秒。

到推进截止时间或用户取消后：

1. 立即停止新 Start/TimeoutNow 的推进；若已可能发送，先将本次等待结果置为 INDETERMINATE。
2. 有余量时自动做**一次 RETIRE 收尾**：向源关闭旧 ticket；仅当源已可能触发时，向目标撤销一次；随后只读核对。它不包含任何新选举。
3. 得到安全证明后，持久化 resolution 与释放排他事件，再释放控制准入。原历史未知可以保留。
4. 到总期限仍证据不足，结束 Future、释放 worker/inflight/观察任务，显示 NEEDS_RECOVERY 和具体缺失证据；留下持久恢复记录，不保留一个无人可见的内存锁。

自动收尾只针对已知 ticket。Control 重启后不自动重放 Start，也不把旧执行预算重置为新的 30 秒；恢复入口默认 CHECK。CHECK 是一次有界只读核对，RETIRE 是用户显式再做一次幂等撤销，均不重发选举。
用户可显式开始新的 recoveryAttempt，默认 30 秒、20 轮观察；共享同 Group 单任务和全局并发上限。重复 HTTP key 返回原 recoveryAttempt，新的 key 也不能与正在运行的恢复并行；不递归重试、不自动排队。

## 4. 超时后什么时候能再次切主

所有情况最后都需要当前 Leader/quorum、稳定配置、权限与新目标资格预检，不能用缓存按钮状态替代。

| 查明的情况 | 可以再次切主吗 | 下一步 |
| --- | --- | --- |
| 从未登记 SEND_INTENT，且旧发送任务已终结 | 可以 | 关闭准备 slot，重新准备新目标/新 ticket |
| 源证明已关闭且没有发过触发 | 可以 | 不需要等目标恢复 |
| 源已关闭，目标证明 ticket 已撤销且未消费 | 可以 | 网络中迟到的触发会被拒绝 |
| 已确认更高任期的当前 Leader/quorum | 可以 | 旧 ticket 被任期隔离，即使旧目标仍离线 |
| 只有“目标现在是 Leader”的普通采样 | 暂时不行 | CHECK 取得新鲜 quorum 证明；不能把 UI hint 当权限 |
| 已触发但选举结果未明，或目标失联且仍是原任期 | 暂时不行 | RETIRE/恢复目标；或显式选择 REVALIDATE_TERM |
| 当前无法形成 quorum、没有可确认 Leader、Joint 未收敛 | 不行 | 恢复节点/网络/现有成员流程，再 CHECK；禁止强制缩票或删锁 |

**不承诺“超时 N 秒就一定能再切”。承诺每个控制请求有界结束，并给出可执行的恢复动作和恢复准入所需的证据。**
业务读写始终由真实 Raft 状态决定；旧治理结果未知不会关闭正常业务门，其他 Group 也不等待这个 Group。

恢复面板应使用下列文案含义，不要求操作人员先理解 ticket/journal：

| 场景 | 结果与提示 | 可执行动作 |
| --- | --- | --- |
| 已超过本次等待期限，旧请求是否还会触发尚不清楚 | `结果未知 · 暂不能再次切主`；显示具体缺失来源和最后核对时间 | “核对状态”只做有界 CHECK；“结束旧请求”做有界 RETIRE，均不再次推荐目标 |
| 已有安全证据证明旧请求失效 | `上次结果未知 · 旧请求已失效 · 可发起新切主` | 用户重新选择目标；新提交仍检查当前 Leader、目标资格及冲突 |
| 旧目标不可达，当前仍是原任期，但当前 Leader 与多数派可确认 | `待恢复：无法确认旧目标是否仍会处理请求` | 恢复旧目标后核对；或显式选择下节的“重新选举以恢复控制” |
| 多数派不足或当前 Leader 无法确认 | `暂不能再次切主：无法确认有效 Leader/多数派` | 恢复节点/网络，再核对；不提供“忽略风险解锁”或后台无限重试 |

每次显式核对/恢复也有自己的结束时间；失败后回到可查看的恢复面板，不自动再开下一轮。页面刷新只读已记录状态，不能让多个浏览器各自启动恢复循环。已退役或更高任期隔离的旧请求无法再产生新的有效切主，不表示不可达节点立刻知道撤销，也不表示以后不会再有 Raft 自然选举。

## 5. 目标永久失联时的显式恢复

这里的“恢复控制”仅指解除这个 Group 的旧切主限制，让后续冲突治理可以重新预检；不表示 Control 服务重启、业务数据修复或跨 Cluster 容灾。
已按用户认可保留为人工选择的最后恢复手段，优先只读核对和撤销旧请求。它是本项目的恢复行为，不是所有 Raft 实现必须暴露的标准管理功能；已接入 S1，实际验证见 [22](22-S1-S2-Implementation.md)。

### 5.1 什么情况下才需要考虑

典型例子中，A、B、C 是**同一 Group 的三个 Voter 节点**，不是三个 Cluster：

1. A 是任期 42 的 Leader；用户请求切到 B。A 可能已经发出触发，但回复丢失，B 随后不可达。
2. A 已关闭这个旧请求，保证自己不会再发送；但无法确认 B 是否已经消费触发，或以后会不会收到迟到的触发。
3. A 与 C 仍有多数派，A 在任期 42 可以继续正常写入。新鲜状态检查只能证明 A 现在有效，不能撤销尚未联系到的 B 手上的旧请求。
4. 用户希望再次主动切主。此时缺少旧请求撤销证明，也没有更高任期的有效 Leader 证明，才需要在“等待恢复”与“主动产生新任期”之间选择。

因此，结果未知本身不够成为重新选举的理由。如果源证明从未触发、源/目标已安全撤销，或自然选举已经产生更高任期的有效 Leader，就直接核对并解除限制，不额外选举。当前没有可确认 Leader/多数派时也不能用这个入口救活 Group，须先恢复通信/节点或等待正常 Raft 收敛。

### 5.2 执行后发生什么

控制台提供“重新选举以恢复控制”，展示固定提示：`将让当前 Group 发起一次正常选举，期间可能无法完成新写入；当前 Leader 不一定保留。若多数派随后失联，写入恢复时间没有固定上限。不会修改成员或重试原切主目标。`
只允许在 Runtime 能确认当前 Leader/quorum、配置稳定且协议能力完整时选择；未知权限或无 quorum 不显示为可用。
该动作按 Runtime 07 让当前 Leader 停止旧任期的 Leader 工作，进入下一任期正常竞选；不会只是修改一个 term 数字或清除 Control 锁。在上例中，从 42 进入 43，A 可以重新当选，但不保证赢家仍是 A；任意合法获选者经新鲜 quorum 确认后，都可提供旧请求失效所需的证明。然后再允许用户创建新的切主意图，不能自动接着重试“切到 B”。
隔离的含义是旧请求不能再产生新的合法 Leader：即使仍停留在 42 的 B 迟到消费旧触发，它也只能尝试任期 43，不能赢得第二个任期 43 的多数派，亦不能把同一票据再用来竞选 44。这个结论依赖当前票据的精确任期检查与单次消费；B 因正常选举超时产生的新竞选另按 Raft 处理。
本动作本身超时仍是未知，只能 CHECK/RETIRE 已登记的凭据。不能因为第一次恢复不成功自动开始第二次选举；显式新恢复也必须先处理全部未决凭据，或在相同 expectedTerm 下去重为已登记的那一次。
一次恢复凭据最多触发一次；后续 Raft 因自身选举超时发生的正常选举不被关闭，也不算 Control 再次推荐旧目标。不能为了兑现“单次”而停掉共识协议的必要恢复。
若恢复仅准备而从未触发，先通过显式 RETIRE/CHECK 取得并持久化 `SOURCE_CLOSED_NO_TRIGGER`，才允许新的人工作业替换这张失效凭据；见 Runtime 07。这个分支解决准备过期，并不重试一次已可能发生的恢复选举。未决票据仍不得覆盖或裁剪。

### 5.3 对正常写入的影响

| 阶段 / 请求 | 应明确的行为 |
| --- | --- |
| 只读核对、撤销旧凭据 | 不主动发起选举，不主动关闭业务写门；若 Group 原本健康，可以继续按正常规则提交 |
| 触发正式重新选举之后 | 当前 Leader 停止旧任期工作，可能出现没有可服务 Leader 的窗口；新写入可能被拒绝、等待至自身期限或超时，不能承诺用户无感 |
| 新 Leader 当选后 | 还需本任期提交、必要的 apply 和现行服务就绪条件，再正常完成写入；仅看到 role=LEADER 不等于业务已恢复 |
| 已经安全提交的写入 | 在既有 Raft 持久性和故障模型下，正常选举保留已提交历史；不通过回滚已提交业务或降低多数派换取恢复 |
| 已发送但没有明确结果的写入 | 可能已提交，也可能没有；保持 UNKNOWN_OUTCOME，不为掩盖中断自动重放业务命令。明确未接受的请求沿用现有有界重试约定 |
| 预检后再次分区 / 丢多数派 | 新选举可能迟迟不能收敛，写入中断可能持续到故障恢复；预检通过不是未来可用性的保证 |

本动作只主动改变所选 Group 的选举状态，不让其他 Group 跟随重新选举；共享节点/资源的影响仍需真实验收，不能宣称完全无间接影响。线性一致读也可能等待有效 Leader；不偷偷降为弱一致读。
**30 秒是一次控制恢复尝试的等待/资源预算，不是停写上限；本设计没有 <1 秒或 30 秒内必然恢复写入的承诺。** 已持久化的新 term/vote 不能因 Control 超时而退回旧值，也不能自动切回原 Leader。
上述提交安全依据为 [Raft §5.2、§5.4 与 §8](https://raft.github.io/raft.pdf)；本项目的恢复票据和准入规则是附加设计，仍需故障验收，不把论文保证等同于当前实现已验证。

### 5.4 不采用它会不会一直不能再次切主

**按当前提案，可能没有有限的等待上界。** 如果 B 一直无法提供撤销证据，A/C 又长期健康、始终由 A 在任期 42 领导，那么既没有目标撤销证明，也不会凭空出现新的任期证明。再次切主及冲突治理会持续受限；正常业务仍可由 A/C 服务，UI 和 worker 不会一直挂起。
后续出口是联系恢复后的相关节点完成撤销/核对，或已有自然选举产生更高任期并取得有效 Leader 证明。节点仅仅重启、列表消失或 Control 重启不自动构成解除证据；按 Runtime 07 处理仍可能在途的投票请求。
这项限制来自本提案为防止旧控制意图迟到干扰新操作而保留的排他规则，不是 Raft 的“每次切主必须先恢复控制”要求。即使允许多个意图相互干扰，Raft 仍必须守住其日志安全；本设计额外保护的是单次操作语义、可解释结果和治理可用性。
若不接受主动选举的写入代价，又要求旧目标失联时可以确定解除限制，需要另行设计并审阅一种能让远端验证旧请求已撤销的机制；本稿没有悄悄加入这种替代协议，不能用本地 TTL、删锁或再次点击代替证明。

已批准保留这个人工出口，由操作者在“继续正常服务并等待证据”与“接受选举影响以恢复治理”之间选择。执行前必须明确提示本节写入影响；不得由 GET、刷新、普通超时或 Rebalance 自动触发。它不是强制任命 Leader，也不是无多数派时的强制恢复。

## 6. 持久化：有收据才能发、有解除记录才能放行

读取操作视图时，`LeadershipTransferLedger` 在同一发布锁内取得 intent 与
governance blocker 的不可变快照。投影不得把旧 `UNRESOLVED` intent 与新释放后的
`ALLOWED` admission 拼在一起。执行活跃状态另行采样，操作准入仍按当前版本和证据
重新校验；视图快照不新增治理权威或持久格式。

`LeadershipTransferJournal` 由 Control 操作子系统拥有；使用现有 metadata 目录排他锁和 `AtomicControlFile` 强制发布模板。它不是 Raft 日志或全域仲裁，不支持两个 Control 同时写，也不引入 etcd。
新文件 `leadership-transfers.bin`，格式 v1：32-bit magic `0x48525452`、32-bit 版本、32-bit payload 长度、UTF-8 JSON payload、对前述字节的 32-bit CRC32C；整数头用 big endian。payload 含 clusterId、storeId、递增 imageRevision 和 records；64-bit JSON 值为十进制字符串。未知版本、CRC/身份错误、截断、重复 id、非法状态或上限溢出均拒绝加载，不以空文件代替。
首次启用是显式初始化：先强制发布空 journal，再发布绑定 clusterId/storeId 的存储 manifest，完成前不开放治理。manifest 文件为 `leadership-transfer-store.bin`，采用相同 v1 头/JSON/CRC32C 结构，magic 为 `0x4852544d`，最多 4 KiB。部署绑定 expectedStoreId；后续 journal 或 manifest 缺失/不匹配都视为损坏，不自动重建。初始化中断仅允许从身份匹配、revision=0 且 records/archived 均为空的原初始化继续，不能拿该路径覆盖已使用的目录。

每条 record 至少保存：operationId、principal/权限资源、准备/执行 key 的 SHA-256 摘要、目标和输入摘要、完整 ticket、phase/sendState、结果与证据、准入是否已释放、已消耗预算、恢复凭据及恢复发送状态。凭据不能包含 credentials。
同一新鲜 quorum 证明可隔离原 ticket 与恢复 ticket，只在父记录存储一次；重建每张票据的证明仍逐一核对 Cluster/Group/term。确认时间随证据保存，页面后续读取不能把它刷新成新确认。Prepare 在允许 Start 前按两个 ticket、两组退休收据、最大合法未来 Leader ID、最大计数位数预留最终证明空间；不能先把 8 KiB 用满再无法落盘解除证据。
根 image 另保存已通过实际 capability 检查的 Node 集合（最多 10,000 项，编码总量最多 4 MiB）。只有维持部署协议最低版本时才复用它；不支持报告会失效对应缓存，不将不可达视作支持或不支持。部署参数和首次显式初始化见[Control 配置](../../03-Configuration/10-Control-Plane.md)。
先写 PREPARED，再强制写 SEND_INTENT，完成后才允许网络发送。发送后记账失败属于未知，立即停止新 admission，不能重发。SEND_INTENT 落盘但网络尚未发送就 crash，恢复也按可能已发送处理。
没有 SEND_INTENT 时可确定不会由本次工作流发 Start：发送 owner 必须以 journal 成功完成为前提，shutdown/旧 completion 不能绕过。HTTP admission 收据存在而新 journal 不存在时，只能是准备未完成，不能推断旧版操作未执行。
恢复证明、最终 resolution 和解除排他在同一原子 image 中发布。I/O 不明确时适配器进入 failed 状态，相关治理关闭，业务服务不因此停止；重新打开先验证持久 image，不靠内存状态补出成功。

上限：最多 1,024 条记录、每条 8 KiB、文件 16 MiB；最多每 Group 一个未决父操作和一个活跃 recoveryAttempt，父记录保留所有仍可能有效的凭据（最多原切主及一个任期恢复凭据）。新记录无空间返回 BACKPRESSURE；未知/未解除记录不得淘汰。已安全结束的旧记录可归档淘汰；其 execute/recovery 不能凭旧 id 重建操作。
归档 id 另保留最多 1,024 条：仍在该窗口内返回 410，超出有界归档窗口后按未知 id 返回 404；两种响应都不重新受理旧执行。持久 receipts 使用包含它的原始/恢复 ticket 关联，保留 kind、recoveryAttemptId、nonce；重建完整证明必须再次通过 Core 的精确 ticket/证据规则，避免在 8 KiB 记录内重复存放同一张 ticket。
诊断时间线仍采用既有 128 事件上限；它不是安全收据。journal 只保留最近一次已结束恢复详情及累计尝试次数，未决凭据不被历史裁剪删除。
S1 子记录缺失不能独自作为未发送证明：只对通过新两段式入口创建、仍有可信初始化和原子 image 的操作，才可按“未登记 SEND_INTENT”结束；旧版收据、存储损坏和外部删除都进入维护恢复。
有界恢复工作与持久排他分别管理；`OperationCoordinator` 的通用任务清理不能自动释放仍未解决的 transfer guard。guard 由专属操作 owner 维护，不能把持久状态塞回通用 Coordinator。

## 7. 单 Control 边界、升级与旁路

本地元数据丢失/损坏时不能从空目录直接重开治理；按 [wire 升级/恢复契约](../06-Transport/05-S1-Admin-And-Transfer-Wire.md)处理。只迁移可核验的 journal，禁止从旧备份回滚操作状态。Control HA 后置。
所有受管治理入口共享 Group admission；已有 Rebalance/Drain 中需要切主的步骤应调用同一 ticket adapter，保持其现有目标规划不变。未适配时明确 CAPABILITY_NOT_AVAILABLE，不能为了兼容走旧无凭据 transfer。Rebalance 的 S2.1 行为已认可，当前 [S2.2](21-Rebalance-Durability-Recovery-Review.md)细化接口/持久化；它不自动调用人工恢复。
S2 父操作委托普通切主时，先持久化父占用与 childId，再由本 journal 受理/发送；子结果先落盘，父记录后推进。启动合并两份未决占用，任一未解除即阻止冲突操作；详见 [S2 持久化](20-Rebalance-Plan-Persistence.md)。这是同一父意图的子动作，不让父、子互相争抢两把 Group 锁。
Runtime 的 slot、ticket、expectedTerm 检查是第二道约束；服务端不会接受一个裸 `canRetry=true` 来清锁。安装恢复证明必须来自受信 Admin 调用的完整关联收据，不能由 MGT/CLI 输入。

## 8. 审阅结论与边界

本稿保留 S1.2 的 S1-API/S1-RECOVERY 和 S1.3 的角色/展示澄清。S1.4 显式恢复行为先获认可，之后 API、持久化、线协议和 S1/S2 实施也已获明确批准，批准记录见 [22](22-S1-S2-Implementation.md)。设计批准、实现验收和 Architecture Freeze 仍是三个独立结论。
人工恢复的写入代价和前置条件不因批准而消失；没有固定秒数解锁或恢复写入承诺。实际触发频率尚未测量，不宣称属于低概率事件。
原设计审阅轮的实现、真实网络/进程/磁盘/浏览器验收均为 NOT_RUN；当前实现与实际验收已另记于 [22](22-S1-S2-Implementation.md)。Benchmark NOT_RUN，Architecture Freeze 未执行。
