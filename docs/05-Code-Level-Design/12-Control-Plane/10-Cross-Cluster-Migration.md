# 跨 Cluster 迁移、隔离与 Client 路由

Status: **NEEDS_REVIEW — design only**。共享权威与代际规则见
[Group Catalog](08-Group-Catalog.md)，首次创建见[Bootstrap](09-Group-Bootstrap.md)。

## 首版目标与条件

将同一个逻辑 GroupId 的业务状态从 Cluster A 搬到 Cluster B，保持成功写入的业务效果，
在任意时刻最多一个代际可以接受业务请求。首版采用计划内停服窗口，停写后最终快照转移；
不承诺不停机、不做跨 Cluster 双写、双活、后台增量追赶或跨 Cluster Joint Consensus。

适用条件：由本设计创建的受管 Group、同一 authority、兼容应用/codec/snapshot 版本、
实现 SnapshotStateMachine、源端稳定 Membership、目标三 Voter/两 Learner 均可准备。
源端所有仍有宿主授权的 Node 必须能确认持久隔离；仅有多数派不够完成首版 cutover。
曾经获得创建授权但尚未退役的 Learner/未入 Membership 的 Replica 也在此集合内。
退休宿主必须有已 force 的永久 fence 证明，不能只因当前 Observe 看不到它就忽略。

目标 Node 必须属于 B，源端属于 A，不能让同一个 Node 身份同时属于两者。
已有 Legacy Group 拒绝迁移，返回 `GROUP_NOT_MANAGED`；直接补目录记录不足以证明
旧 binary、旧文件与全部历史宿主已接入 fence，Legacy adoption 留待独立设计。
没有 Snapshot 能力的 Group 返回 `MIGRATION_UNSUPPORTED`，不得退化为复制目录。

## 不可变计划与对象归属

`MigrationPlan` 固定 authority/group、operationId、source(owner/generation)、新预留的
target generation、目标 Cluster/三 Voter/两 Learner、应用格式、拓扑 digest、稳定源
Membership 边界、完整宿主授权集合 digest、资源预算和 expected catalog revision。
生成计划前先排空同 Group 的 Membership/hosting/Rebalance/Drain 工作。
任何集合或版本变化使预览失效；执行后不得按新健康采样悄悄替换成员。

`MigrationOperation` 只编排目录、Admin、证据收集和恢复，不拥有业务快照内容。
`GroupHandoff` 拥有源端协议封存屏障；`ReplicaGenerationGate` 拥有持久 admission；
`MigrationImageTransfer` 拥有有界传输和 offset；Storage 拥有 staged image 和校验；
State stripe 拥有 capture/restore，Client routing 拥有请求的路由快照。
Control 调用 Client Admin，不直接依赖 Server/Runtime/Storage 实现或读取其磁盘。

## 状态机与不可逆点

```mermaid
stateDiagram-v2
    [*] --> PREPARING: claim source and reserve target generation
    PREPARING --> CANCELLED: cancellation wins CAS
    PREPARING --> SEALING: irreversible intent
    SEALING --> SOURCE_FENCED: final image and all hosts retired
    SOURCE_FENCED --> COPYING: stream the pinned image
    COPYING --> TARGET_READY: all targets restored and verified
    TARGET_READY --> TARGET_STARTING: target Raft only, client gate closed
    TARGET_STARTING --> TARGET_VERIFIED: current-term commit and apply
    TARGET_VERIFIED --> PUBLISHED: CAS owner to target
    PUBLISHED --> COMPLETED: confirm serving and release transfer pins
```

**不可逆点是进入 SEALING 的目录 CAS**，不是“目标第一次写入”。从此只允许向前恢复。
取消只允许 PREPARING；取消不会复用已预留的目标 generation。进入 SEALING 后超时、
Control 崩溃、源端失联均不能恢复旧 owner 的服务许可。恢复失败可以造成持续停服，
首版没有“force unseal”。这避免了取消与迟到封存/启动命令竞争造成双写。

目录在 PREPARING 仍允许源代际服务；从 SEALING 到 PUBLISHED 处于显式迁移不可服务状态。
PUBLISHED 的 owner CAS 是**路由归属决策点**，不是 etcd 与两侧 Raft 的分布式事务。
源已永久隔离，目标尚需本地开门，因此允许短暂零可用 owner，不允许两个可写 owner。

```mermaid
sequenceDiagram
    participant C as Control
    participant D as Catalog
    participant A as Source A
    participant B as Target B
    participant U as Client
    C->>D: ClaimMove and immutable plan
    C->>B: prepare isolated resources, no voting
    C->>D: CAS SEALING (no cancellation afterwards)
    C->>A: durable admission fence on every authorized host
    C->>A: commit Seal, drain apply, pin final image
    C->>A: retire peer instances durably on all hosts
    C->>D: record SOURCE_FENCED evidence
    C->>B: bounded image import and validation
    C->>B: authorize target election, client gate closed
    B-->>C: current-term commit, apply and ready evidence
    C->>D: CAS owner=A/g to B/h, Running
    C->>B: validate catalog, persist SERVING
    U->>D: resolve current owner on cache miss/rejection
    U->>B: request bound to B/h
```

## 源端封存：隔离所有业务路径

1. Control CAS 进入 SEALING 后，向计划内全部未退役宿主发送 `BeginHandoff`。
   Node force `QUIESCING`，在协议 owner 和 State owner 上安装 admission 屏障。
   屏障覆盖写提案、转发、Membership、Leader transfer、hosting、Rebalance，以及
   LINEARIZABLE/LOCAL 查询和直接嵌入式 API；不是只关 HTTP 或 Client listener。
2. 尚未 append 的排队请求在真正 append 前重检 gate，并以确定未执行的错误结束。
   已 append/offer 成功的请求按原完成语义处理，不因迁移声称回滚。已接受查询需 drain
   或明确失败；所有宿主 ACK 后不得再执行新的应用查询，包括分区中的旧 Leader/LOCAL 读。
   网络里已经发出的旧回复可能稍后到达，Client 按原 attempt/generation 关联，不伪装为新代际回复。
3. 保留源端必要的 Raft election/replication 以完成屏障：唯一当前 Leader 在全部 admission
   fence ACK 后追加 typed framework `SealGeneration(operationId, generation, planDigest)`。
   Raft 多数派提交该条目 S；此前的业务前缀被确定，协议 owner 禁止在 Seal 后追加任何业务/成员变更。
   领导权变化后由日志重放恢复同一封存，不从健康卡片或本地 operation 推断成功。
4. State stripe 应用所有 S 之前的已提交业务并处理 Seal（框架条目不传给业务 apply），
   在 S 捕获不可变最终业务 image。没有 S 之后的业务变化；只完成恢复所需内部协议动作。
   证据绑定源 generation、S、term(S)、稳定 Membership、payload digest 和应用格式。
5. 所有有效源 Replica 都确认 Seal 已提交/应用；曾授权但未加入 Membership 的宿主确认
   从未服务或已独立隔离。持久保存最终 image 后，再对所有源宿主 force `RETIRED`，
   停止该代际的 peer/client handler，完成在途 callback 的代际检查，返回不可复活的退役证明。
   至少保留两个不同源 Node 上校验一致的最终 image 副本，直到目标验收和保留期条件满足。
   这两份是同一权威 image 的字节副本，不要求业务 snapshot 编码天然跨节点确定；
   镜像保全传输可在 SEALING 阶段执行，但不授予任何目标投票或业务许可。
6. Control 收齐全部授权宿主的终止证据，才记录 SOURCE_FENCED。缺一份就不允许目标选举。
   准备过但尚未收到 START 的迟到宿主也必须覆盖；旧目录缓存不能作为退役证据。

`QUIESCING` 和 `RETIRED` 属于独立于可删除 Replica 数据的永久代际围栏。
旧 snapshot、旧 hosting seed、旧配置文件和 delayed Activate 都不能清除它。
运行时允许本代际选举恢复仅为完成封存；一旦 RETIRED 永久禁止 peer 启动。
源端文件/进程即使保留，也只用于审计或提供受权的快照字节，不能再提供应用服务。

## 快照传输与目标导入

首版在停写后传输最终 image，不做追赶日志协议。目标准备区既不是 Learner，也不参与源端
Membership；目标 Raft 开始前源端已全部退役。任何时刻都不建立跨 Cluster quorum。

`MigrationCheckpoint` 绑定 authority、GroupId、源/目标 generation、operationId、
源 S/term、payload length/digest、应用/snapshot schema、plan digest 和目标初始配置 digest。
复用 SnapshotStateMachine 的流式 capture/readSnapshot/restore 能力，但使用新的迁移
导入契约；不能把现有 InstallSnapshot 原样发到另一个 Cluster。

- 目标从已注册源节点拉取只读、operation-scoped chunk；Control 只安排任务和收集证据，
  不代理或聚合整个 payload。Control 经 Client Admin 发出开始传输的命令；
  Node 之间由 Transport adapter 执行受限 chunk 请求，Server/Runtime 不依赖 Client。
  源节点只接受绑定目标 Node、两侧 generation、operationId 和 checkpoint 的只读请求；
  实际字节格式由 Transport owner 在 D1 定义，不伪装成已有 Admin/InstallSnapshot 命令。
- 建议 chunk 最大 256 KiB，每接收方最多一块 in-flight，整个迁移最多四个流；
  最大 image 由部署明确配置，首版默认上限 10 GiB。 admission 前预留目标磁盘预算；
  传输用 bounded streaming，不将完整 image 放入内存。
- offset/长度/digest 校验后写临时区；重复相同 chunk 幂等，不同内容同 offset 拒绝。
  只有 force 的连续 offset 可报告可恢复进度；崩溃后未 force 的尾部丢弃重传。
  超时释放瞬时 buffer，保留有界 staged state；image checksum 失败不得激活。
- 五个目标均完成持久 image 与应用格式验证，恢复隔离的 StateMachine；restore 失败只使
  该目标准备失败，不切换目录。准备和实际激活由同一个校验后的 immutable image 标识关联。

**目标是新的共识实例代际**：不复制源端 election metadata、日志后缀、Raft Membership 或
提交索引作为目标的活跃状态。新 `MigrationGenesis` 持久关联源 checkpoint，目标业务初值
就是该 image，目标本代际的 index/term 从 0/0 开始，三 Voter/两 Learner 来自目标 manifest。
目标随后正常选举并提交当前任期条目；所有业务门保持关闭，直到目录发布目标 owner。
这是新的 Storage/Recovery 格式语义，现有 Snapshot v1 不允许通过改字段冒充 genesis。

原始 log index/term 只在同一 generation 内有序。诊断、快照描述和任何暴露位置的 API 必须
同时返回 generation；跨代际比较返回 POSITION_GENERATION_MISMATCH。迁移保持业务状态，
不承诺 Raft 日志位置连续。旧 generation 的延迟 Vote/Append/Snapshot/结果帧必须在分发前拒绝。
业务幂等表、序列号等若属于应用状态，应随应用快照迁移；框架 requestId 仍只用于关联。
外部 Sink/异步副作用的 exactly-once 迁移不在本设计内；启用此类未支持扩展的 Group 拒绝迁移。

## 切换、Client 路由和完成

`TARGET_VERIFIED` 要求全部目标准备恢复成功、真实目标 Leader 当前任期提交/ReadIndex
有效、初始配置一致及 apply 完成，而不是仅进程启动。此时目标所有业务门仍关闭。
目录使用 source owner/generation、operationId、plan digest 与阶段 revision 执行 CAS，
原子将 owner 改为 B/新 generation 并发布 RUNNING。目标随后在线性一致目录校验后
force SERVING；观察到新 owner 但目标尚未开门的 Client 得到暂时不可用，有限重试。
完成必须核实目标实际服务许可、可用 Leader 与目录一致，源全部退役；清理进度另行展示。

Client 引入有界 GroupRouteCache。一个 pinned route 同时提供 authority、Cluster、generation
和候选 Node，Leader hint 只能在此代际内更新；Discovery Registry 仍只提供 Node/endpoint。
cache miss 或 stale-route 响应在共享 worker 上合并刷新目录，禁止阻塞 poller。
目录不可用时已有 route 可继续尝试，Server 的本地 durable gate 才是安全边界；缓存失效
策略和 UI 更新速度不承担防双写职责。没有 route 的新请求失败关闭，不能猜 owner。

新的受管帧必须覆盖业务写/读、Admin、peer election/replication/snapshot，并携带
`GroupFence(authorityId, generation)`，与现有 clusterId/groupId 同时校验。
该值是版本围栏，不是密码或授权凭据。Server 在入队前和实际执行前校验；异步 completion
同样绑定原 incarnation，避免同 GroupId 新对象收到旧 callback。

| 返回/事件 | Client 行为 |
| --- | --- |
| STALE_GENERATION / GROUP_MOVING，且本次 attempt 明确在执行前拒绝 | 刷新路由，遵守剩余 deadline 和有限尝试数 |
| 请求曾成功 offer 后没有确定结果，后续才获知 Group 已迁移 | 保持 UNKNOWN_OUTCOME，不能自动在目标重发有副作用命令 |
| 明确业务成功回复迟到，仍匹配在途源 attempt | 按原请求完成；成功效果已包含在最终 image，不转换成目标 generation 的结果 |
| 查询需重试 | 可按现有只读策略重试，不能将 LINEARIZABLE 降为 LOCAL |
| 旧客户端没有 fence 字段 | 对受管 Group 返回协议能力错误或拒绝连接；禁止默认赋值为当前代际 |

`execute(GroupId, Command<R>)` 和干净的 StateMachine.apply 保持业务调用形状；
新的目录装配、错误类型与 epoch-aware 位置属于 Client/协议扩展，不进入业务 Command。
不得宣称透明混合版本：所有参与节点与受管客户端须先升级，旧格式仅服务独立 Legacy Group。

## 恢复与回退矩阵

| 故障位置 | 安全恢复 |
| --- | --- |
| PREPARING，源仍服务 | 同 operation 重试或 CAS 取消；目标始终无投票/服务权；保留被占用的 generation |
| SEALING 之后，部分源端 fence 未完成 | 保持不可取消状态；修复源节点/目录后继续。禁止源重新开放和目标提前启动 |
| Leader 在 Seal 提交前/后崩溃 | 用原代际 Raft 日志和 gate 恢复封存；无法证明 S 时等待，不选择任意本地快照 |
| 源端某个历史宿主不可达 | 不进入 SOURCE_FENCED；多数派证明不能替代该宿主的 LOCAL read/迟到启动隔离 |
| 传输中断、目标磁盘满或 restore 失败 | 源保持 RETIRED；从同一 checkpoint 继续，不能换未审阅镜像/目标或降低校验 |
| 目录 owner CAS 结果未知 | 线性一致查同 operation/owner；不得仅因 timeout 激活另一侧 |
| 发布后目标部分/全部崩溃 | 目标本代际正常恢复；源仍 RETIRED。未完成请求可为 UNKNOWN_OUTCOME |
| Control 重启/所有本地回执丢失 | 从目录阶段、持久节点证据及镜像 pins 重建，只执行当前阶段允许的幂等动作 |
| 迁移完成后希望回到 A | 发起 B→A 的新迁移并分配更高 generation；复制当前业务状态，绝不恢复旧 A 快照覆盖新写入 |
| 源及全部 image 副本永久丢失且目标未完成导入 | 明确数据恢复事故；本协议不能凭元数据重建业务数据，不提供强制成功 |

源 image 默认保留至迁移完成后 24 小时且无 transfer pin；受限存储容量不足时停止新的迁移。
清理只删除无引用的 payload/日志，不删除代际 tombstone。失败清理不撤销已发布 owner，
诊断显示 cleanupPending；用户请求保留更久必须在预算内，不能无限持有打开文件。

## 拟议管理界面

新增 `POST /api/v1/groups/{id}/migrations/preview` 与 `POST /api/v1/groups/{id}/migrations`，
分别做权限化只读预览和幂等提交；只接受目标 Cluster，不接受任意 URL/磁盘路径。
执行权限同时覆盖源 Group 和目标 Cluster；不同于已有同 Cluster Rebalance。
操作查询展示 durable phase、两侧 generation、不可逆点、image bytes/offset、未隔离宿主、
当前 owner、恢复阻塞原因和 cleanupPending。不得显示猜测的完成百分比或剩余时间。

MGT 保持现有 Apple 风格，确认页明确“计划内停服、SEALING 后不可取消、旧客户端需升级”，
取消按钮严格跟随后端可取消状态。浏览器只调用 Control API，不持有目录写凭据。
错误类型至少区分 GROUP_NOT_MANAGED、PLAN_STALE、SOURCE_NOT_FENCED、
MIGRATION_UNSUPPORTED、CHECKPOINT_MISMATCH、CANNOT_CANCEL、STALE_GENERATION
和 INDETERMINATE；错误文本不能包含凭据或本地文件路径。

## 验收契约（全部 NOT RUN）

| ID | 必须验证的边界 |
| --- | --- |
| M-01 | 两 Cluster 十个真实 Node，三 Voter/两 Learner；成功写入集合在目标查询全部可见，业务状态 oracle 一致 |
| M-02 | 迁移全程持续尝试两侧写入，记录请求/响应及 fence 时间；没有双侧同时成功服务的历史，线性读历史满足契约 |
| M-03 | 分区旧 Leader、Learner 的 LOCAL 查询、未入成员的已授权宿主；源隔离不全时目标绝不启动 |
| M-04 | 每个 CAS、force、Seal commit、capture、publish 前后崩溃/响应丢失，恢复不降低 phase/generation |
| M-05 | 延迟旧代际 Activate/Vote/Append/Snapshot/Client/异步 callback；迁移后源重启不得复活 |
| M-06 | chunk 重复、乱序、损坏、过大、磁盘满、断点续传、restore 异常；目标不能提前服务 |
| M-07 | 旧路由 cache、冷启动 Client、目录断连；有限重试和 UNKNOWN_OUTCOME 保持，禁止重复业务 apply |
| M-08 | cancel 与 SEALING 竞争；不可逆点后拒绝取消。迁回必须新 generation 并保留目标已成功写入 |
| M-09 | Membership/Rebalance/Drain/hosting 与迁移冲突；完整宿主集不能在屏障后变化 |
| M-10 | 新旧帧/持久版本、无 fence、错误 authority、schema 不符、Legacy Group，全部明确拒绝 |
| M-11 | 资源满、操作超时、进程关闭、payload 清理失败；可恢复且有界，不丢失永久安全记录 |
| M-12 | 浏览器和 CLI 完整迁移、错误/恢复、权限范围与清理状态；原有回归门禁保留 |

以上是拟议 correctness 验收，不是测试结果或形式化证明。无需运行 Benchmark。
