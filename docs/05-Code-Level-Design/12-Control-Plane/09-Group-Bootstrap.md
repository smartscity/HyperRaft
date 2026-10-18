# 创建新 Group：预留、准备与安全启动

Revision R2 — **IN_REVIEW，未实现**。保留已认可的创建顺序；权威和身份由[内置目录](08-Group-Catalog.md)拥有。
系统目录 Group 使用自己的显式种子清单，不递归调用本流程。

## 输入与不可变决策

调用者提供精确 String GroupId、应用/codec/快照能力、放置约束和幂等键。
不覆盖已有 Group、不强制指定 Leader，不上传应用程序。全新设计统一 Group 生命周期，不添加 Legacy 产品类型。
已有当前代码部署在开启新生命周期前必须升级并完成身份/存储能力检查；不能仅补一条目录记录就获得安全证明。

首次分配在固定 inventory revision 的完整逻辑业务 Group 集合上计算所属 Cluster；结合[初始分配规则](../../03-Configuration/04-Group-Placement.md)和现有 3V+2L Placement。
候选包括待创建 ID，不包括已中止 tombstone；分页固定 revision，变化时整份计划重算并重新预览。
已经创建的 Group 不因新 ID 插入排序而改变归属，后续容灾归属从目录授权读取。

不可变 BootstrapManifest 包含 authority、业务 GroupId、本地 RaftInstanceId、targetCluster、operationId、
初始 3 Voter/2 Learner、inventory/topology/policy digest、应用/codec/snapshot 能力、genesis=EMPTY 和规范摘要。
规范编码使用固定字段顺序、长度前缀与稳定排序，不散列任意 Map 序列化结果。
ReserveCreate 原子保存 ID、manifest、幂等索引和实例记录，恢复不得重跑 planner 换成员。

## 状态与完成语义

| 阶段 | 持久动作 | 可发生的行为 |
| --- | --- | --- |
| RESERVED | 原子预留身份及 manifest | 没有服务许可 |
| PREPARING | 五个目标核验能力/无冲突存储，force 相同 PREPARED 身份 | 可以准备接收资源；不能选举或接受业务 |
| STARTING | 全部准备证据一致后目录授权；各 Node force 启动许可再装配 | 同 Cluster 内正常选举/复制，业务门仍关闭 |
| VERIFYING | 核实本地实例身份、有效配置、当前任期提交、ReadIndex、apply 与初始副本 | 受限启动验证，不执行生产业务测试写 |
| ACTIVATING | 目录授予首次业务 ownerEpoch；该实例提交并应用 Activate | 只有持久生效后开放业务 |
| RUNNING | 发布 ACTIVE route，并确认真实可服务性 | 创建操作完成 |
| ABORTED | 仅在 STARTING 前取消获胜；保留永久 ID tombstone | 清理准备区，ID 不复用 |

创建成功要求五个初始 Node 具有一致实例/manifest，3V+2L 资格正确、Learner 不投票，存在合法 Leader，当前任期提交和 apply 达到验证边界，写主授权与路由一致。
202、目录中出现 ID 或进程启动均不足以证明成功。之后故障按正常 Raft/生命周期处理，不通过修改 seed 缩小 quorum。

## 所有权与启动次序

NodeBootstrap 属于 Server 生命周期，Storage 拥有版本化准备/启动记录；ReplicaFactory 负责装配。
EnsureReplica 仍是已有本地 Raft 实例的接收副本接入，不能增加一个 initialVoter 开关绕过新 Group 创建。

1. 全局 bounded 生命周期 worker 读取权威意图、验证身份/manifest/资源预算。
2. Storage 持久准备记录后创建隔离区；旧文件、未知实例或摘要不同即冲突，不自动清空。
3. 所有准备 ACK 表示 durable 完成。目录 STARTING 决定只能与取消二选一。
4. 各 Node 持久启动授权后正常创建空 genesis；仅该首次创建可使用 index/term 0/0。
5. 后续恢复从 Raft 日志/快照读取 Membership 与选票，不能从当前配置文件重造。
6. 业务门由本地已提交 Activate 和当前 epoch 控制，快照及重启一起恢复；进程冷启动需重新核验目录授权后再开放业务。

没有本地文件不是 Group 全域不存在的证据。数据丢失只能走经授权的副本补建和追赶，不能再次执行 empty genesis。
B 的暖备首次创建另用[StandbyGenesis](10-Cross-Cluster-Migration.md)，从始至终不授予 ACTIVE 权限。

## 失败与恢复

| 情况 | 行为 |
| --- | --- |
| 同 ID 不同 manifest 并发 | 只有一次预留，其余 GROUP_ID_RESERVED；同 key 同输入找回同一操作 |
| 预留/准备响应丢失 | 查询目录/Node durable 证据，不能换 ID 或重复空初始化 |
| 五 Node 中某个准备失败 | 保持 PREPARING，不允许其余先组成另一套 seed；修复或取消 |
| 取消与 STARTING 竞争 | 目录条件更新只有一方成功；旧 PREPARE 最多留下不能运行的准备区 |
| STARTING 后不足 quorum | 修复原成员继续；不回收 ID、不擅改 voters |
| Control/Node 任一阶段崩溃 | 同 manifest/operation 恢复，不丢弃已经接受的 Raft 状态 |
| Activate 或路由发布结果未知 | 读取目录及本地 Raft 控制条目，幂等完成，不再次发放相同 epoch 给另一实例 |
| 超时/关闭/资源满 | 按[预算](12-Operation-Budgets.md)结束本次尝试；安全记录与排他意图按真实阶段保留 |

STARTING 之后本版不支持“取消并复用身份”；退出本次执行不代表撤销已有启动授权。
未知持久格式、旧 binary 或能力不兼容必须失败关闭，不回退为未隔离模式。

## 管理与审阅

拟议 bootstrap-preview 返回固定计划、expected inventory revision、digest 与到期时间；创建仅执行这份计划。
需要 GROUP_CREATE 权限及 Idempotency-Key。过期 PLAN_STALE/PLAN_EXPIRED，不能重新规划后直接创建。
MGT 保留 Apple 风格，展示目标 Cluster/成员、能力、永久 ID 占用、取消边界和实际恢复动作；CLI 使用同一 Admin API。
计划记录/权限沿用 Rebalance 的绑定原则，审批流后置。新 API/存储/协议的编码契约需在实现前固定，本轮不改 OpenAPI。
验收 B 系列集中于[验收文档](13-Lifecycle-Acceptance.md)，全部 NOT_RUN。
