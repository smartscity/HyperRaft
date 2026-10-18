# S1 审阅卡：Learner 状态与单次切主

Revision **R3-S1.1 · 2026-10-18 · IN_REVIEW**。本页是当前行为设计的审阅入口，不是施工许可或 Architecture Freeze。
代码核对基线：`4ea5405`。仅阅读当前源文件，没有运行代码、测试、build 或 Benchmark。

用户本轮明确顺序：先 Learner 与单次切主，再 Rebalance 预览/执行绑定；多 AZ、跨 Cluster 容灾实现后置。
LC-09 的角色方向、LC-10 的一次提名方向沿用；本卡新增细节尚未认可。图示和已批准的其他范围不因本次审阅重开。

## 当前事实与差距

| 对象 | 当前源码事实 | S1 尚缺什么 |
| --- | --- | --- |
| Replica 成员资格与选举 | Voter 可跟随、竞选或领导；Learner 内部运行角色为 FOLLOWER，但资格检查禁止投票/竞选 | 对外一致、可解释且带采样依据的统一角色投影 |
| 追赶 | 已有日志复制、冲突回退和快照安装流程 | 同一版本的阶段、固定目标、match/commit/applied 展示；不能由 lag 猜快照安装阶段 |
| MGT | GroupDetail 分别显示 membershipRole 与 runtimeRole；后者只有当前 Leader 能显示 LEADER，其余为 UNKNOWN | 一列角色加独立追赶状态；未知原因与采样时间 |
| Runtime 切主 | 固定 target/barrier，等待追赶后发一次 TimeoutNow；观察目标实际成为 Leader 才完成 | Control 端到端一次尝试、明确结果分类与恢复证据 |
| Control 切主 | NOT_LEADER 后最多三轮；实际状态观察循环为固定 25 ms；操作总线已有幂等收据 | 去除隐式重发；共享总期限、只读观察上限、未决操作重启后的排他与查询契约 |

源码依据：[ReplicaElection](../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/election/ReplicaElection.java)、[LeadershipTransferFlow](../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeadershipTransferFlow.java)、[GroupControl](../../../hyperraft-control-plane/src/main/java/io/hyperraft/control/group/GroupControl.java)、[AdminNodeView](../../../hyperraft-transport/src/main/java/io/hyperraft/transport/rpc/AdminNodeView.java)、[GroupDetail](../../../hyperraft-mgt/src/pages/GroupDetail.tsx)。
这是静态检查证据，不是运行或故障验收。

## 先审 Learner：界面一个角色，追赶另列

角色语义由[领域 05](../../02-Domain-Model/05-Replica-Roles-And-DR.md)拥有，本卡只给操作人员看到的例子：

| 角色 | 能否投票 / 竞选 | 一眼应理解的含义 |
| --- | --- | --- |
| LEARNER | 否 / 否 | 正在学习或已经追平，但尚未获得投票资格 |
| FOLLOWER | 有资格 / 有资格 | 有投票资格，当前跟随 Leader |
| CANDIDATE | 有资格 / 正在竞选 | 已进入正式选举，尚未获选 |
| LEADER | 有资格 / 已获选 | 当前本地 Raft Leader；业务是否就绪另看 readiness |
| UNKNOWN | 无法从本次观测判定 | 节点不可达、版本不支持或观察不一致；不等于无投票资格 |

角色属于 **Node 上某一个 Group 的 Replica**。准备或移除是生命周期；离线是可用性，都不是额外选举角色。
Voter 只作为资格解释保留，默认界面不再要求用户同时解读两个 role。协议内部仍由 Membership 和 Election 各自拥有状态，不合并成第二套可变枚举。

例如 `node-4 / G1` 可以显示 `LEARNER · LOG_CATCHING_UP · match 980 / barrier 1000 · applied 970`。
到了 `match 1000` 可以显示“截至该采样已追到 1000”；其角色仍是 LEARNER，applied 也不能改成 1000。
晋升是另一个经过有效成员协议的动作；Follower 日志落后也不会自动降成 Learner。Joint 双多数与离线 Voter 的票数不变。

数据顺序的简明解释：先准备一个不能投票的接收 Replica，再按缺失历史选择“直接补日志”或“安装合法快照后补日志”；最后再判断晋升条件。
已有 800、源保留 801 起的日志就补 801…；源已压缩到 900 则先装 900 的快照，再补 901…。
过程与持久性前提由 [catch-up flow](../../06-Core-Flows/13-Snapshot-Install-And-Catchup-Flow.md)拥有；不是每次新副本都必须传全量快照。

## 再审人工切主：一次固定目标，不自动再提名

范围是同一 Raft Group 的人工 Leader transfer；不修改 Rebalance 调度，也不引入跨 Cluster ACTIVE/STANDBY。
流程摘要：**指定目标 → 检查资格与实际状态 → 当前 Leader 接受一次请求、等待目标追到本次 barrier → 触发目标正常选举一次 → 有界观察结果**。
控制面不指令其他节点无条件投票，也不先把 Learner 晋升。Raft 正常日志重传、心跳和后续选举继续运行。

对外结果语义由[执行预算 12](12-Operation-Budgets.md)拥有：

| 情况 | 操作人员看到什么 | 会再发切主吗 |
| --- | --- | --- |
| 目标已经是 Leader | SUCCEEDED / ALREADY_LEADER，发送 0 次 | 不会 |
| 明确未接受：目标无资格、成员变更冲突、预检失败等 | FAILED，加可证实的原因 | 不会 |
| 新鲜实际状态确认目标已当选 | SUCCEEDED，附目标、任期与观察时间；服务就绪单列 | 不会 |
| 已接受后，Runtime 以可关联证据明确终结且未达到目标 | FAILED，加阶段与原因；不冒充“从未产生影响” | 不会 |
| 已发送后失去响应，或到期限仍不能证明结果 | INDETERMINATE，显示最后确认的事实与只读核对入口 | 不会 |

当前 Admin API 还缺“可关联的终结证据”，因此不能仅凭一个泛化 TIMEOUT/TARGET_UNAVAILABLE 就用第四行报告确定失败。
“没能证明谁胜出”不能被改写成“没有 quorum”等未经证实的原因。
建议总期限 30 秒、最多 20 轮只读观察（含预检）、RPC 至多 3 秒且受剩余期限限制；具体预算规则只在 12 定义。这些是设计默认值，不是停写或 <1 秒性能承诺。

取消只在发送前能保证没有触发；发送后不能收回网络中的命令或已开始的选举。结果不明就明确显示未知，完成本次等待并释放工作线程；不能让 UI 或请求无限挂起。
未知操作保留恢复记录并阻止冲突治理，正常业务仍由真实 Raft 状态决定。**不能靠本地超时自动解锁，也不能靠看到一个 Leader 就认定旧触发已失效**。

## 责任边界与兼容方向

| owner | 职责 | 不应承担 |
| --- | --- | --- |
| Membership / Election | 有效资格、Joint quorum、term/vote、实际选举 | UI 角色作为投票依据 |
| Runtime 的现有复制与切主 owner | barrier、追赶、单次触发与本地操作结束事实 | Control 的 HTTP 幂等收据 |
| 只读角色投影 | 从一致的协议观察派生角色、阶段与证据 | 可变的第二套协议状态 |
| Control 的操作 owner | 一次用户意图、发送账目、总预算、诊断结果与恢复排他 | 任命 Leader、保存业务日志或替代 Raft |
| MGT / CLI | 角色与结果的同一解释、原 operationId 查询 | 超时换 key 重新 POST、每个浏览器各开一条恢复循环 |

推荐只读 API 增量提供统一视图，旧诊断字段保留兼容但不作为新视图的猜测来源。旧 Server 缺数据时显示 UNKNOWN/能力不足；新控制语义需要的证据不足时关闭该操作入口，不能静默回退到旧的重试行为。
保持现行 OperationStatus 枚举，UNKNOWN_OUTCOME 在 Control 映射为 INDETERMINATE；HTTP 收到 202 只表示受理，不表示选举成功。
新 UI 与旧 Control 的组合不能被宣称符合单次语义；需要明确支持版本/能力协商。
这些是待审兼容方向，尚未改动 [Admin API](05-Admin-API.md)、OpenAPI、线协议或持久格式。

模式复审：采用不可变只读投影、现有 Command/操作生命周期与独立预算策略；不合并持久角色，不建立通用工作流引擎，不向 ReplicaRuntime 堆叠 UI 状态，不新增每 Group 线程。

## 施工前未决项与下一步

| ID | 还需补齐的具体契约 | owner / 阻塞范围 |
| --- | --- | --- |
| S1-API | 一致采样的字段/版本、选举与快照阶段来源、角色/进度 DTO、能力协商与旧新版本矩阵 | Runtime / Transport / Control；阻塞新角色 API 开工 |
| S1-RECOVERY | 单次发送账目如何持久化；如何查询同一 Runtime 尝试的结束事实；迟到命令与 Control 重启后如何证明可解除冲突排他 | Runtime / Transport / Control 操作 owner；阻塞单次切主完整实现，不能把问题推到目录或 S2 |

已存在的 Runtime active 对象是瞬态，HTTP 幂等收据不能证明服务端请求是否已接受；这两个未决项不能作为“实现细节”略去。
需要先提出具体 API/恢复方案再提交 S1 完整设计批准，本卡不建议把仍有阻塞的 S1 标为 APPROVED。
本轮先请用户审上述显示与操作行为；S2 保持下一项，不借本轮把 Rebalance 设计视为已确认。
验收范围为 [R-01…R-08、O-01…O-04、U-01](13-Lifecycle-Acceptance.md)，全部 NOT_RUN。设计确认、实施授权与 Architecture Freeze 分开。
