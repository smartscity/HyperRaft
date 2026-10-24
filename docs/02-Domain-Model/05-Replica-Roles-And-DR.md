# Replica 角色与跨 Cluster 容灾领域模型

当前单 Cluster 角色模型以[领域关系](03-HyperRaft-Detailed-Domain-Model.md)、
[Leadership](../05-Code-Level-Design/03-Consensus/02-Leadership.md)和
[S1 状态接口](../05-Code-Level-Design/12-Control-Plane/16-Replica-State-API.md)为准。
本页后半的独立 Cluster DR 仍是 IN_REVIEW / DEFERRED 提案，未实现。

## 三种身份不能混用

- Node 是运行进程；Replica 是某 Node 上某一 Raft 实例的副本。Node 没有全局 Leader 身份。
- 成员资格回答“有没有选举和投票资格”；选举状态回答“此刻在跟随、竞选还是领导”。Voter 可以是 Leader，也可以是 Follower；Learner 不能成为 Leader。
- 跨集群业务角色回答“哪一边拥有外部业务写权限”。STANDBY 集群仍有自己的本地 Raft Leader，它只接收复制流和本地治理，不接收外部业务写入。

当前代码：成员身份由 `GroupMembershipConfig.voters/learners` 唯一表达；`ReplicaRole`
为 FOLLOWER/CANDIDATE/LEADER。CANDIDATE 从已持久化的正式 ElectionRound 派生，
PreVote 和持久化等待仍为 FOLLOWER。Learner 不竞选、不投票、不计入 quorum。

## 统一角色视图：一个清楚的显示值，而非第二套可变协议状态

已实现的 `ReplicaStateSampler` 从同一 owner 的有效 GroupMembership、ReplicaRole 和 ElectionRound 发布只读 `AdminReplicaState`：

| 对外 role | 内部有效资格 | 运行/选举事实 | 投票/竞选资格 |
| --- | --- | --- | --- |
| LEARNER | 所有有效配置中都不是 Voter，但属于 Learner 集合 | 跟随复制，可处于快照/日志追赶或已追平 | 均无；不计入 quorum |
| FOLLOWER | Voter | 未领导且没有正式竞选；PreVote 作为 phase 展示 | 有；具体投票仍检查 term、已投票对象和日志新旧 |
| CANDIDATE | Voter | 已持久化新任期、自投票的正式选举阶段 | 有；达到有效 quorum 才成为 Leader |
| LEADER | Voter | 已经赢得有效配置要求的选举 | 有；业务服务另需当前任期提交、apply 与业务写权限 |

不属于有效配置的准备/移除副本，用 lifecycle=PREPARED/REMOVED 表达，role 不伪装为 LEARNER。
不可达/采样混合版本时显示 UNKNOWN 与采样时间；不能猜测角色。只读视图无 setter，不参与 quorum 决策。
Joint 阶段只要在任一侧是 Voter，就按现行有效成员规则有选举资格；获选和提交仍需两侧各自多数。
不能要求“整个变更都 commit 后才有投票资格”而暗改当前配置条目 durable append 即生效的协议。
资格 owner 仍是[有效 Membership](../05-Code-Level-Design/02-Core/03-Membership.md)。

推荐 UI 默认只展示 role，详情用“可参与投票：是/否”解释能力，不并列展示两个都叫 role 的字段。
同步状态独立为 SNAPSHOT_INSTALLING、LOG_CATCHING_UP、CAUGHT_UP；缺少足够证据时为 UNKNOWN，不能用 0 lag 代替未知。
CAUGHT_UP 只表示在所标注的 Leader term、成员配置版本与采样时间下，已确认匹配到固定目标 barrier；不表示永久追平不断增长的日志。
appliedIndex 单独展示；日志追平不等于状态机已应用，也不等于业务已可服务。快照/日志进度的来源与持久化条件由 [catch-up flow](../06-Core-Flows/13-Snapshot-Install-And-Catchup-Flow.md)拥有。
落后的 Voter Follower 仍是 Voter；已追平的 Learner 仍是 Learner。晋升是成员变更，不是进度条到 100% 的副作用。

成员集合与 ReplicaRole 不合并成一个持久枚举：离线成员仍计入配置，选举会反复改变运行状态，二者生命周期不同。
可集中在资格验证/投影 owner 中禁止非法组合，而不是让每个调用者自行拼接判断。
协议状态、成员摘要与采样依据由现有 API owner 定义；本次仅统一底层 ReplicaRole，不改变 Admin wire 字段。
该接口的字段、采样与兼容规则现由 [S1 状态接口](../05-Code-Level-Design/12-Control-Plane/16-Replica-State-API.md)拥有。CANDIDATE 中文显示“选举中”；投票资格不等于同一任期还能改投，已自投票的 Candidate 不能给另一候选者重复投票。

## 独立 Cluster 容灾：业务主备与本地选主

提议同一个逻辑业务 Group 使用一个全域 GroupId，拥有 A、B 两个不同的本地共识实例。
`RaftInstanceId` 标识本地历史，包含所属 Cluster；业务 GroupId 不是可用于合并两套日志的实例身份。
现有 Group 在代码中同时承担业务身份与共识边界；这次分离是显式待审模型变化，不声称已支持。

| 层次 | A 的正常状态 | B 的正常状态 |
| --- | --- | --- |
| 业务角色 | ACTIVE，允许外部业务写 | STANDBY，只接收受权复制，不接收外部业务写 |
| 本地 Raft | 有自己的 Leader/Follower/Learner | 有自己的 Leader/Follower/Learner |
| 跨集群关系 | 输出已提交的有序业务流 | B Leader 接收流并提交到 B 本地多数派 |
| 选举 | 仅 A 的 Voter 参与 | 仅 B 的 Voter 参与；B 不投 A 的票 |

用户认可 B Leader 必须持续跟随 A Leader 的业务复制流；文档/API 使用 STANDBY 表示这层跟随关系，避免与 Raft FOLLOWER 混淆。来源 Leader 变化后继续同一授权业务历史，不停在旧 Leader 上。
每个业务 Group 至多一个授权写主，不强制整个 Cluster 的全部业务 Group 都主或都备。
多个 Group 一起切换是受控批次，不承诺跨 Group 的原子切换或事务一致性。

Cluster 是逻辑成员/管理边界，不是 AZ 的同义词。一个 Cluster 的 Node 可部署多个 AZ；
跨 AZ 的同组成员仍使用一个 quorum。两地三中心的放置需要按 Voter 票数和城市故障域单独计算。
当前 Placement 的 3 Voter + 2 Learner 不等于五票；不引入隐含 witness。
Region/AZ/Host 和逐 Group 的保护范围由[拓扑领域](06-Topology-And-Protection.md)拥有；多 AZ 实现后置，不能把“跨 AZ”当作“跨 Cluster”的替代叫法。

`ownerEpoch` 只在业务写权限交接/撤销时单调增加。它不是 Raft term，也不是 catalog revision。
正常 A→B→A 切换保留两侧各自日志历史，不在每次切换时重建 Raft 或归零 index。
必要的灾难重建创建新的实例身份；旧实例不能凭旧文件重新获得业务写权限。

一条 Raft 选举只在同一本地实例内完成。跨集群切换由[主备协议](../05-Code-Level-Design/12-Control-Plane/10-Cross-Cluster-Migration.md)完成，不能通过让 A 的 Voter 投 B 的 Leader 实现。
