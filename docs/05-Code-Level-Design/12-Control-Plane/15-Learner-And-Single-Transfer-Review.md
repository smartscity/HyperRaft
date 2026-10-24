# S1 审阅卡：副本状态展示与人工主动切主

**后续状态**：S1/S2 详细设计与实施已获批准；S1 状态、单次切主及恢复已接入，当前验证见 [22](22-S1-S2-Implementation.md)。下文的代码差距和 IN_REVIEW 是历史审阅状态，不是当前待办。

历史 Revision **R3-S1.4 · 2026-10-20 · S1-REVALIDATE APPROVED；其他接口/格式 IN_REVIEW**。本页保留 S1 状态接口与恢复契约的审阅记录，不是施工许可或 Architecture Freeze。恢复行为的认可范围见下文；保留 S1.3 的角色/展示澄清和已定方向。
S1.4 说明沿用 S1.3 的静态源码核对基线 `48cb9a0`；该次只核对设计与 Raft 原文，没有重做代码验收或运行生产代码、测试、build、Benchmark。

S1 分别包含两项能力：**副本状态展示**、**人工主动切主**。Rebalance 的预览与执行绑定由独立的 S2 审阅；多 AZ、跨 Cluster 容灾实现后置。S1 是审阅批次编号，不表示把这些能力合成一个功能。
已明确的方向包括统一角色展示、LEARNER 不能投票/竞选、CANDIDATE 保留且显示“选举中”，以及人工指定切主目标只尝试一次。它们不因代码尚未实现而重新变成未决问题。
S1.3 已落实设计状态/实现差距分列和 MGT 展示。S1.4 提交时按要求先讲清“显式重新选举恢复控制”；后续明确认可如下，未推定实现获授权。

**后续决定 · 2026-10-20**：用户明确认可该恢复方案，要求保留为最后的人工手段、不能自动触发、执行前提示写入影响。S1-REVALIDATE / R3-S1.4 记为部分范围 **APPROVED**；后续 [S2.1 行为](18-Rebalance-Preview-Execution-Review.md)也获认可，当前入口为 [S2.2 契约](21-Rebalance-Durability-Recovery-Review.md)。S1 其他接口/格式细节保持原状态，未授权写代码或 Freeze。

本轮 owner：[状态接口 16](16-Replica-State-API.md)、[Control 操作/恢复 17](17-Leadership-Transfer-Operations.md)、[Runtime 凭据/失效证明](../08-Runtime/07-Leadership-Transfer-Recovery.md)、[线协议/升级](../06-Transport/05-S1-Admin-And-Transfer-Wire.md)。本卡保留简明审阅摘要，不重复拥有 schema 或算法。

## 审阅时的已定方向、待审细节与实现差距

S1.2 原表的“S1 尚缺什么”实际混写了**代码尚未实现的部分**与**新增待审契约**，不代表此前没有设计。现拆开标注：

| 对象 | 已明确的方向 / 设计状态 | 当前代码与实现差距 |
| --- | --- | --- |
| Replica 成员资格与选举 | 统一对外角色、Learner 不投票不竞选、Candidate 显示“选举中”已明确；具体采样/API 契约待审 | Voter 可跟随、竞选或领导；Learner 内部运行角色为 FOLLOWER，资格检查已禁止投票/竞选；统一只读角色接口尚未实现 |
| 追赶展示 | S1.2 已有阶段、固定目标、复制/提交/应用进度的设计提案；本次补充术语和数值解释，继续待审 | 日志复制、冲突回退和快照安装已有实现；对外接口尚不能完整提供这些阶段及其采样依据 |
| MGT | 单列角色、独立同步状态的方案已有；本次按用户要求补齐列、文案、未知原因和采样时间，尚未授权实现 | GroupDetail 仍分列 membershipRole/runtimeRole，后者只有当前 Leader 显示 LEADER，其余为 UNKNOWN |
| Runtime 切主 | 固定目标、通过正常选举获选的方向已明确；可关联操作的恢复证据属于待审扩展 | 已固定 target/barrier，追赶后发一次 TimeoutNow，观察目标实际成为 Leader 才完成；没有本提案的一次性凭据及撤销/隔离接口 |
| Control 人工切主 | 一次人工意图只尝试一次、不自动改目标的方向已明确；总期限、结果查询和安全恢复的具体契约已写入 S1.2，仍待审 | 当前 NOT_LEADER 后最多三轮，观察间隔固定 25 ms；已有幂等收据，但尚未实现新方案的发送记录、重启保护和恢复证据 |

源码入口：[ReplicaElection](../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/election/ReplicaElection.java)、[ReplicaTransferFlow](../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaTransferFlow.java)、[GroupControl](../../../hyperraft-control-plane/src/main/java/io/hyperraft/control/group/GroupControl.java)、[AdminNodeView](../../../hyperraft-transport/src/main/java/io/hyperraft/transport/rpc/AdminNodeView.java)、[GroupDetail](../../../hyperraft-mgt/src/pages/GroupDetail.tsx)。这些链接指向当前实现；本节原审阅时的 `LeadershipTransferFlow` 已由带票据的 `ReplicaTransferFlow` 替代。
这是静态检查证据，不是运行或故障验收。

## 副本状态展示：界面一个角色，追赶另列

角色语义由[领域 05](../../02-Domain-Model/05-Replica-Roles-And-DR.md)拥有，本卡只给操作人员看到的例子：

| 角色 | 能否投票 / 竞选 | 一眼应理解的含义 |
| --- | --- | --- |
| LEARNER | 否 / 否 | 正在学习或已经追平，但尚未获得投票资格 |
| FOLLOWER | 有资格 / 有资格 | 有投票资格，当前跟随 Leader |
| CANDIDATE（选举中） | 有资格 / 正在竞选 | 已进入正式选举，尚未获选；本任期通常已投自己，不能再投别人 |
| LEADER | 有资格 / 已获选 | 当前本地 Raft Leader；业务是否就绪另看 readiness |
| UNKNOWN | 无法从本次观测判定 | 节点不可达、版本不支持或观察不一致；不等于无投票资格 |

角色属于 **Node 上某一个 Group 的 Replica**。准备或移除是生命周期；离线是可用性，都不是额外选举角色。
Voter 只作为资格解释保留，默认界面不再要求用户同时解读两个 role。协议内部仍由 Membership 和 Election 各自拥有状态，不合并成第二套可变枚举。

例如 `node-4 / G1` 的默认展示为：**Learner · 正在补日志 · 已确认复制到 980 / 本次目标 1000 · 已应用到 970**。技术详情才展示 `matchIndex / barrierIndex / appliedIndex` 字段名。

`match=980` 表示当前 Leader 已收到确认：目标副本与它的日志连续匹配到第 980 号位置。它是日志位置，不是 TPS、字节数，也不表示业务已执行到 980；收到/存储的持久性仍取决于存储确认契约。
`barrier=1000` 是本次操作选定的追赶目标；Leader 后续继续写到 1100，不会把这次目标偷偷改成 1100。`applied=970` 表示目标业务状态机已处理到第 970 号位置。
`commit` 是目标已知的安全提交位置，决定哪些日志可以继续应用；原例没有提供 commit，不能从 match/applied 猜出它。完整数值例子见 [catch-up flow 的进度解释](../../06-Core-Flows/13-Snapshot-Install-And-Catchup-Flow.md)。

“同一版本”指**数据属于同一次 Leader 任期和兼容的成员/副本实例观察**，不是软件版本相同。例如不能把旧 Leader 的 match 与新 Leader 的目标拼成一个“已追平”。“不能由 lag 猜快照阶段”指落后很多也可能只是在补日志或等待网络；只有安装会话报告正在安装快照，才显示该阶段。
到了 `match 1000` 可以显示“截至该采样已追到本次目标 1000”；其角色仍是 LEARNER，applied 也不能改成 1000。
晋升是另一个经过有效成员协议的动作；Follower 日志落后也不会自动降成 Learner。Joint 双多数与离线 Voter 的票数不变。
MGT 的具体列、文案和未知展示由[状态接口 16 的展示约定](16-Replica-State-API.md)拥有；本次已补设计，页面代码未改。

数据顺序的简明解释：先准备一个不能投票的接收 Replica，再按缺失历史选择“直接补日志”或“安装合法快照后补日志”；最后再判断晋升条件。
已有 800、源保留 801 起的日志就补 801…；源已压缩到 900 则先装 900 的快照，再补 901…。
过程与持久性前提由 [catch-up flow](../../06-Core-Flows/13-Snapshot-Install-And-Catchup-Flow.md)拥有；不是每次新副本都必须传全量快照。

## 人工主动切主：独立功能，一次固定目标

| 能力 | 谁决定目标 | 改变什么 |
| --- | --- | --- |
| 人工主动切主（本轮 S1） | 操作人员为某 Group 指定一个已有 Voter | 只尝试改变 Leader；不增加、移除或晋升副本，不生成均衡计划 |
| Rebalance（独立 S2 审阅） | 根据放置策略生成并预览计划，由用户执行该计划 | 调整 Group 的副本放置；某个步骤可能需要切主，但不等于人工主动切主 |

两者可复用同一安全切主机制和冲突检查，产品入口、意图和结果各自独立。本轮不修改 Rebalance 规划，也不引入跨 Cluster ACTIVE/STANDBY。
流程摘要：**指定目标 → 准备并持久登记一次性凭据 → 唯一 Start → 当前 Leader 等待目标追到固定 barrier → 正常选举触发一次 → 有界观察/撤销收尾**。准备不触发选举；界面仍是一次人工操作，不新增审批流。
控制面不指令其他节点无条件投票，也不先把 Learner 晋升。Raft 正常日志重传、心跳和后续选举继续运行。

对外结果语义由[Control 操作 17](17-Leadership-Transfer-Operations.md)拥有：

| 情况 | 操作人员看到什么 | 会再发切主吗 |
| --- | --- | --- |
| 目标已经是 Leader | SUCCEEDED / ALREADY_LEADER，发送 0 次 | 不会 |
| 明确未接受：目标无资格、成员变更冲突、预检失败等 | FAILED，加可证实的原因 | 不会 |
| 新鲜实际状态确认目标已当选 | SUCCEEDED，附目标、任期与观察时间；服务就绪单列 | 不会 |
| 已接受后，Runtime 以可关联证据明确终结且未达到目标 | FAILED，加阶段与原因；不冒充“从未产生影响” | 不会 |
| 已发送后失去响应，或到期限仍不能证明结果 | INDETERMINATE，显示最后确认的事实与只读核对入口 | 不会 |

当前代码的 Admin API 还缺“可关联的终结证据”；本稿在 Runtime 07 和 Control 17 补齐提案，不能把提案说成已实现。仍不能仅凭泛化 TIMEOUT/TARGET_UNAVAILABLE 用第四行报告确定失败。
“没能证明谁胜出”不能被改写成“没有 quorum”等未经证实的原因。
建议执行总期限 30 秒，其中最后最多 10 秒用于无选举的撤销收尾；观察与 RPC 上限由 12 定义。这些是设计默认值，不是停写或 <1 秒性能承诺。

S1.2 中难懂的 Control 条目，具体是以下含义；它们已经写入设计，但还没有全部实现：

| 原表用语 | 用户实际看到的行为 |
| --- | --- |
| 去除隐式重发 / 端到端一次尝试 | 你点一次“切到 B”，系统最多发起一次切主尝试；回复丢失或收到 NOT_LEADER 后，不换个 Leader 再发，也不改切 C |
| 共享总期限 | 准备、追赶、观察和收尾共用一份时间预算，不是每个步骤或每次重连都重新等 30 秒 |
| 只读观察上限 | 可以查询“现在谁是 Leader、旧请求是否还会生效”，但不能无限轮询；查询不会再次推荐 B |
| 重启后的排他与查询 | Control 重启后仍记得这个未决操作；用原操作编号查看/恢复，不因忘记历史而放行第二个冲突切主 |

超时后能否再切取决于旧请求失效的证明：例如源明确从未触发并已关闭请求，或源/目标共同撤销，或已确认更高任期的有效 Leader。取得相应证据并重新预检后，就能创建新的切主。仅仅等够 30 秒不是安全证据；若旧目标一直失联、现任 Leader 又始终维持原任期，限制可能长期无法解除。具体分支和恢复文案由[操作 17](17-Leadership-Transfer-Operations.md)拥有。

取消只在发送前能保证没有触发；发送后不能收回网络中的命令或已开始的选举。结果不明就明确显示未知，完成本次等待并释放工作线程；不能让 UI 或请求无限挂起。
未知操作在缺乏失效证明时阻止冲突治理，正常业务仍由真实 Raft 状态决定。**解锁所需的是旧请求失效的证明，不要求永远查清它过去是否成功**。源证明从未触发，或源/目标均关闭未消费凭据，或取得更高任期 Leader/quorum 证明，均可在重新预检后开始新的意图。
若旧目标持续失联、当前仍是原任期且 Leader/多数派可确认，提议提供人工“重新选举以恢复控制”：让当前 Leader 参与一次新任期正常竞选，取得有效 Leader/quorum 证明后解除旧意图。它可能中断该 Group 写入，不保证原 Leader 留任；若期间丢多数派，中断可持续到故障恢复，没有 <1 秒或 30 秒的停写上限承诺。无 quorum 时拒绝，不自动执行或强制解锁。
“恢复控制”是解除旧切主限制，不是数据修复或容灾。源/目标已能安全撤销，或已有自然产生的更高任期证明时，不需要主动选举。建议作为最后的人工出口保留；场景、影响、替代等待路径由 [Control 17 §5](17-Leadership-Transfer-Operations.md)详细说明。

## 责任边界与兼容方向

| owner | 职责 | 不应承担 |
| --- | --- | --- |
| Membership / Election | 有效资格、Joint quorum、term/vote、实际选举 | UI 角色作为投票依据 |
| Runtime 的现有复制与切主 owner | barrier、追赶、单次触发与本地操作结束事实 | Control 的 HTTP 幂等收据 |
| 只读角色投影 | 从一致的协议观察派生角色、阶段与证据 | 可变的第二套协议状态 |
| Control 的操作 owner | 一次用户意图、发送账目、总预算、诊断结果与恢复排他 | 任命 Leader、保存业务日志或替代 Raft |
| MGT / CLI | 角色与结果的同一解释、原 operationId 查询 | 超时换 key 重新 POST、每个浏览器各开一条恢复循环 |

只读 API 增量提供统一视图，旧诊断字段保留兼容但不作为新视图的猜测来源。旧 Server 缺数据时显示 UNKNOWN/能力不足；新控制语义需要的证据不足时关闭该操作入口，不能静默回退到旧的重试行为。
保持现行 OperationStatus 枚举，UNKNOWN_OUTCOME 在 Control 映射为 INDETERMINATE；HTTP 收到 202 只表示受理，不表示选举成功。
新 UI 与旧 Control 的组合不能被宣称符合单次语义；需要明确支持版本/能力协商。
具体兼容矩阵已补齐：新切主采用准备/执行接口，旧一段式 HTTP/无 ticket Admin 切主明确拒绝；Admin v6、Peer v2、新 Control journal 均为待审变更。[Admin API](05-Admin-API.md)保留当前事实并链接提案；未修改 OpenAPI、实际线协议或持久格式。

模式复审：采用不可变只读投影、现有 Command/操作生命周期与独立预算策略；不合并持久角色，不建立通用工作流引擎，不向 ReplicaRuntime 堆叠 UI 状态，不新增每 Group 线程。

## 本轮审阅决定与下一步

| ID | 本轮补齐的具体契约 | 状态 / 审阅重点 |
| --- | --- | --- |
| S1-API | 角色/进度 schema、一致采样与持久化前阶段、能力协商和旧新矩阵 | 方案已补齐、待审；旧读字段保留，新 mutation 入口需升级 |
| S1-RECOVERY | 一次性凭据、发送前落盘、源/目标撤销、更高任期证明、重启不重发、历史未知与再次准入分离 | 方案已补齐、待审；不再把 HTTP 收据或等待时长当成安全证据 |
| S1-REVALIDATE | 已无法取得撤销证明、仍为原任期但有当前 Leader/多数派时，人工触发正常选举以恢复治理准入 | **APPROVED · R3-S1.4 · 2026-10-20**；仅最后人工手段，禁止自动触发，执行前必须提示写入影响；未实施 |

S1.4 的恢复说明已获上述范围的明确认可，保留历史解释，不推定整个 S1 的 API/协议契约已通过。当前审阅进展以能力队列和 S2.2 审阅卡为准；不依赖目录/多 AZ/DR 开工，也不启动实现。
验收范围为 [R、O、U 中的 S1 场景](13-Lifecycle-Acceptance.md)，全部 NOT_RUN。设计确认、实施授权与 Architecture Freeze 分开。
