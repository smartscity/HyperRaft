# 内置 Group 目录与业务写权限

Revision R3 — **IN_REVIEW，未实现**。[审阅入口](07-Deferred-Lifecycle-Contracts.md)。替代 R1 外部 etcd 和统一 generation 的方案。

## 无外部协调依赖的权威来源

提议用 HyperRaft 自身的一个系统 Raft Group 承载 `GroupCatalogStateMachine`。不引入外部 etcd、ZooKeeper 或另一种第三方协调服务。
目录拥有全域 ID 预留、不可变计划、实例登记、唯一业务写主、ownerEpoch 和持久操作意图；正常业务读写不逐请求访问目录。
Control 仍单实例，只编排。目录复制不实现 Control 主备、控制进程选主或自动接管。

这是新能力而非现有本地 ControlStateStore 的重命名；现有 bounded timeline/回执不是权威日志。
目录通过现有 Raft 能力实现线性一致读和条件状态变更；不能把本地锁文件作为跨主机唯一性证明。

### 先启动目录，再管理业务 Group

- 部署清单预置唯一 AuthorityId、系统 Group 标识、目录 RaftInstanceId、固定初始 voters、Node 身份、端点和清单摘要。
- 系统 Group 仅此一次使用显式系统启动清单，不调用自己提供的 ReserveCreate；空文件本身不是重建授权。
- 所有种子须确认同一清单并持久准备，再授权首次启动；之后只从自己的 Raft 日志/快照恢复，不能重新使用 genesis。
- 目录初始建议三个 Voter；不机械套用业务 Placement 的 3V+2L。该例外、资源和部署需审阅，不由业务 Rebalance 自动调整目录成员。
- 目录必须有明确的逻辑成员/身份边界；独立逻辑元数据 Cluster 是一种系统装配方案，不代表强制部署第三套完整业务集群。其成员可跨机房，不能由 A/B 两套独立业务 Raft 临时拼票。
- 可在现有机器上部署元数据角色，但若 Node 只能属于一个 Cluster，必须使用独立 Node 身份、端点和资源装配；不能悄悄让一个 Node 同时属于 A/B/元数据 Cluster。

**成本与故障边界必须接受**：无需第三方服务，不代表没有元数据副本和部署成本。
目录多数派必须在目标故障场景后存活；若全部放在 A，A 整体故障时不能安全发放 B 的新写权限。
两城市之间普通多数派无法同时保证任一城市丢失均可继续仲裁；需明确第三独立故障域或接受部分灾难需恢复目录后切换。
本轮不编造一个“两个站点都可独立提升”的协议。元数据部署拓扑是实施前阻塞决策。

具体三票例子：A、B、独立 C 各部署一个系统目录 Voter；A 故障后 B+C 两票可提交授权，不是 C 单独指定主。
若承诺 AZ 故障，独立性按 AZ 检查；若承诺整个 Region 故障，须跨 Region 检查。目录数据存活不等于业务数据存活，纯元数据 C 不替代业务日志副本。
单实例跨 AZ 的正常 Raft 选主不需目录每次授予 ACTIVE；目录只为动态生命周期/独立实例交接仲裁。参见[多 AZ 架构](../../01-System-Architecture/10-Multi-AZ-And-DR.md)。

## 身份与逻辑记录

| 值 | 语义 |
| --- | --- |
| AuthorityId + GroupId | 全域业务身份；GroupId 保持精确 String 语义、调用者提供、预留后不复用 |
| RaftInstanceId | A 或 B 的独立本地日志历史；ClusterId 固定，重建才换实例，不随每次切换改变 |
| ownerEpoch | 每次写权限授予/重新授予递增；不是 term、logIndex 或目录 revision |
| revision | 目录状态的条件更新版本；不是计时器，不作为租约 |
| operationId / planDigest | 同一次操作与不可变输入，响应丢失后可找回 |

每个 Group 记录：版本、身份、A/B 实例登记、当前 authorizedWriter(instance, epoch)、可用路由、
类型化生命周期、活跃操作引用、最高已分配 epoch。计划、manifest、证据和幂等键是有界关联记录。
不存实时 Leader、term、健康指标或第二份实际 Membership；这些仍由各实例 Raft 拥有。

`ReserveCreate` 原子比较 Group 不存在、inventory revision、幂等键和容量，写入固定 manifest。
`ClaimOperation` 原子占用同 Group 的排他意图并绑定不可变计划。Membership/Rebalance/Drain/hosting/主备切换必须遵守同一冲突规则。
`GrantWriter` 只有在[切换协议](10-Cross-Cluster-Migration.md)要求的源冻结/目标追平或灾难隔离证据齐备时才允许执行；单调分配 epoch，CAS 只能有一个结果。
`PublishRoute` 在授权目标已提交本地 Activate 且可服务后发布 ACTIVE；授权与路由是两步，不伪装成跨三套 Raft 的原子事务。

同 principal/key/语义输入返回同一 operation；输入不同返回 IDEMPOTENCY_CONFLICT。
条件更新超时后先线性一致查询同操作，不能换 key 或生成新 epoch 盲重试。202 只表示权威意图已持久接纳，不是切换成功。
目录容量、超时、retention 满额时拒绝新操作，永久 ID/epoch/隔离记录不随 UI 历史截断。

## 业务写权限的真正执行者

`BusinessServingAuthority` 位于 Runtime，控制本地实例业务命令及权威线性读 admission；目录授权经受信、版本化内部 Admin 命令落实到本地 Raft 控制条目。
读取目录后仅设置一个内存 boolean 不足以获得写权限。
本地 Leader 先完成当前任期提交、必要 apply、实例和 epoch 检查，再接受业务命令。
新任 Leader、进程重启和迟到异步 completion 都必须读取/遵守本地日志恢复的 gate。

计划切换使用源端已提交的 FreezeWrites 保护旧 epoch，再发目标授权；不需要永久关掉源端所有 Raft 副本。
旧源隔离的少数派不能提交新业务；新任合法 Leader 必含已提交冻结条目，并在重放 gate 前禁止服务。
灾难无法提交源 Freeze 时，epoch 更新本身不能阻止隔离中的旧多数派：必须先取得[源写能力隔离证据](10-Cross-Cluster-Migration.md)。
首版不采用隐含租约/TTL；没有租约就不能拿“目录 epoch 变了”推导远端旧主已经停写。

Client 的 route=(authority, businessGroup, instance, cluster, ownerEpoch) 是提示，不是服务许可。
旧 route 的请求由服务端明确拒绝；请求、Admin 和流的身份不得默认填为当前 epoch。
本地 peer 消息绑定本地实例，跨集群业务复制绑定来源/目标/epoch；禁止将 B 加入 A 的 Raft Membership。

## 不可用、重启与灾难恢复

- 目录暂时不可用：已获授权且未冻结的 ACTIVE 实例可依本地持久 gate 继续服务；新授权、创建、切换和冷路由查询失败关闭。
- Control 重启：从权威操作和实际节点证据恢复，诊断 timeline 可重建；不重放旧命令队列或重跑 planner 替换计划。
- 任一数据实例重启：先恢复身份/gate/流 cursor，并新鲜核验目录授权；目录不可达时冷启动业务 admission 失败关闭，不能凭旧 ACTIVE 文件开门。存活进程的既有 gate 与冷启动规则不同；副本文件缺失只可受权追赶，不能重新创建业务 Group。
- 目录失去多数派：不 force 新目录、不手改 route。先恢复同一权威历史或进入人工灾难恢复；本设计不承诺此时快速切换。
- 目录旧备份恢复或 AuthorityId 改变：不得开放 mutations。须隔离旧权威与所有可能旧写主、核对 epoch 高水位及操作结果；禁止降低 epoch 或把旧快照当最新权威。
- 旧 binary 不理解新实例/写权限字段时不得参与 DR Group；所有新建 Group 使用统一模型，不设置 Legacy 产品分支。

信任边界为受控内部部署，不是拜占庭协议。只有授权 Control 可修改目录；受限读取/证明接口供 Client/Server 使用。
Node 证据须绑定操作、实例、epoch、日志位置和内容摘要，经认证端点读取；它不是未经实现即可声称存在的密码学证书。

## 对象、线程和容量

Core 拥有不可变目录值和类型化语义；Control 通过 Client 访问系统 Group；系统状态机在 Server 系统装配入口注册，走原有 Runtime/Storage。
Server 的目录校验使用独立受限 Transport 适配器，不引入 Server→Client 依赖；协议热路径只接收验证完成的本地命令。
具体模块归属由[模块架构](../../04-Module-Architecture/12-Control-Plane.md)与[Package Map](../../04-Module-Architecture/13-Package-Map.md)拥有。
无 per-Group 线程，无目录网络 I/O 进入 Core/Consensus/业务 apply。

建议初始硬界限：10,000 个身份（含 tombstone）、100,000 条幂等引用、记录最大 64 KiB、计划最大 1 MiB、列表每页 100。
达到权威记录容量必须明确拒绝；没有静默淘汰。实例历史归档需保留隔离/epoch 高水位。
并发、deadline、路由缓存及恢复预算统一引用[执行预算](12-Operation-Budgets.md)。

字段编码、系统 Group 标识保留方式、持久格式版本和认证证明格式仍为实现前契约门禁，不在代码中临时决定。
验收集中在[验收清单](13-Lifecycle-Acceptance.md)，全部 NOT_RUN。
