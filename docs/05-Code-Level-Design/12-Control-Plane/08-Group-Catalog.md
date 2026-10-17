# 权威 Group 目录与代际契约

Status: **NEEDS_REVIEW — design only**。范围与决策见[设计入口](07-Deferred-Lifecycle-Contracts.md)。

## 权威与信任边界

推荐使用部署方提供的 etcd v3 KV 作为唯一权威存储，首个适配目标为 v3.6 API。
Control 仍为单实例，只编排流程；etcd 的独立部署不是 Control 主备、选主或自动接管。
应用正常写读不经过 Control，也不逐请求访问目录。没有目录时继续支持现有 Legacy
部署，但不得开放受管 Group 创建、迁移和新的启动授权。

不采用 Control 本地锁文件作为跨 Cluster 权威：另一个机器上的副本不受该锁约束。
不在 HyperRaft 中新建元数据 Raft Group，避免把目录启动依赖于它自己尚未授权的创建。
静态 manifest 可做输入，但无法独立提供动态预留和切换的原子仲裁。

部署域由固定 `AuthorityId` 标识。所有参与的 Cluster、Node、Control 和 Client
绑定同一 authority 与 etcd logical cluster identity；切换 endpoint 不得换成另一份目录。
GroupId 在该部署域中唯一；独立部署域合并不在范围内。ID 保持现有精确 String 语义，
不 trim、不改大小写、不转数字、不强制 UUID。管理入口额外限制为最多 256 UTF-8 bytes，
目录 key 使用无歧义编码，不直接拼接路径。

信任模型沿用内部 Admin RPC 的受信部署边界，不声称抗恶意 Control/管理员。
目录写权限只授予单个 Control 部署身份，Node/Client 使用只读身份；凭据不能下发浏览器。
部署需使用 TLS、固定可信 endpoint、最小 namespace ACL，禁止客户端传入目录 URL。
namespace 改写、拷贝或回滚属于灾难恢复操作，不能作为普通配置更新。

## 唯一状态 owner

| 对象（建议名） | 状态与职责 | 所属边界 |
| --- | --- | --- |
| `GroupDirectoryEntry` | Group 身份、已分配最高 generation、唯一 owner、生命周期和操作指纹 | Core 中不可变领域值；不含 etcd 类型 |
| `GroupCatalog` / `GroupCatalogReader` | 分离类型化预留/CAS 与只读端口，不暴露任意 key/value 写入 | Core 中基础设施无关端口；Control 使用写能力，Server/Client 仅注入只读端口 |
| `EtcdGroupCatalog` | 编码、原子事务、线性一致读取、身份验证、限流 | 拟议独立 adapter，见模块架构提案 |
| `BootstrapOperation` / `MigrationOperation` | 当前阶段的动作与证据要求；从目录恢复，不从 UI timeline 恢复 | Control |
| `ReplicaGenerationGate` | Node 本地 durable generation/phase 与服务许可；阻止旧 incarnation 复活 | Server 生命周期与 Runtime admission 协作；文件由 Storage 拥有 |
| `GroupHandoff` | 在协议线程序列化封存、停止新提案、确认最后提交边界 | Runtime；不读 etcd，不执行文件 I/O |
| `GroupRouteCache` | 有界 Client 路由快照及 Leader hint，失效/刷新合并 | Client；不改变目录事实 |

目录不存 Leader、term、Membership 实时真值、业务快照字节或健康采样。
目录中的初始成员和迁移证据只是不可变授权输入/观察证据；活跃 Membership 始终来自 Raft。
Node 宿主授权是生命周期事实，不是第二份 Raft Membership。

## 逻辑记录与原子性

每个受管 Group 的权威记录至少包含：

```text
authorityId, groupId, schemaVersion
lastAllocatedGeneration (positive, monotonic; exhaustion fails closed)
owner: {clusterId, generation} | absent
lifecycle: Creating | Running | Moving | Tombstoned
operation: {operationId, principalId, idempotencyKeyDigest, inputDigest} | absent
phase-specific immutable manifest / source-destination plan / evidence references
revision (opaque CAS token, never a Raft term or generation)
```

阶段字段是各自的类型化状态，不是一组 nullable boolean。
`authorityId + groupId + generation` 标识一个共识实例代际。
ID 从预留起永不复用；中止仍保留 tombstone。generation 从 1 开始，只增不减；
已预留但中止的迁移代际不得重新使用。目录 revision 与 generation 完全独立。

逻辑 namespace 包括 Group 主记录、不可变 manifest、宿主授权记录、操作幂等索引
及 inventory revision。每个事务规模必须有界，禁止把全部 Group 集合写进一条记录。

- **ReserveCreate**：同时比较 Group key 不存在、幂等索引未占用、inventory revision
  与规划时一致；原子写主记录、manifest、幂等索引并推进 inventory revision。
  该事务还比较并推进有界身份/幂等配额计数，不能用非原子的先计数后写入突破上限。
- **ClaimMove**：比较精确主记录 revision、Running 状态、源 owner/generation；
  原子预留新 generation、不可变迁移计划与幂等索引。每 Group 只有一个生命周期操作。
- **Advance**：比较 revision、operationId、当前阶段和所有必需证据；原子进入下一阶段。
  CAS 冲突必须重读并由状态 owner 判定，不能盲目改成新 revision 重放旧指令。
- **Host authorization**：任何新副本的授权先登记，之后才允许创建本地文件/实例。
  retirement 必须持久禁用并确认停止后登记；目录保留该事实以防迟到命令重新激活。

同一 principal、key 和语义输入返回同一 operation/group；输入变更返回冲突。
catalog commit 超时可能已经成功，必须线性一致查询 operation/key 后恢复；
不能改 GroupId 或 generation 重试以绕过未知结果。
本地回执文件与目录不是双写事务：以目录为准重建本地诊断；本地文件丢失不丢失预留。
只有权威预留确认持久化后 HTTP 才能返回新的 `202`；未知时返回带稳定查询标识的
`INDETERMINATE`，相同 key 仍能找回，不能声称“未创建”。

采用线性一致 Range 与事务比较，不依靠 watch/缓存或 lease 过期授予所有权。
etcd 的默认 KV 读取/事务支持所需仲裁，watch 本身不提供线性一致读取保证。
这是对其能力的使用，跨 etcd 与 Raft 的安全协议仍由本提案负责。
参见 [etcd API](https://etcd.io/docs/v3.6/learning/api/) 与
[API guarantees](https://etcd.io/docs/v3.6/learning/api_guarantees/)。

## 命令校验与并发顺序

每个受管 Admin 动作携带 authority、group、generation、operationId、manifest digest
和预期阶段。Node 的生命周期 worker 先读取目录，再请求本地 owner 执行动作；
执行前重检本地 incarnation/phase，落盘完成后才能发布内存许可或返回成功。
读取目录与本地落盘不是原子事务，协议不能假定两者之间没有变化：

- 可取消的阶段只允许 PREPARE，迟到的 PREPARE 永远不允许投票/业务服务。
- 一旦目录授权 STARTING 或 SEALING，不能再回到可取消阶段。
- 高阶段的本地 fence 必须拒绝较低阶段命令；同一代际 ABORTED/RETIRED 不可复活。
- 发布新 owner 之前，必须取得所有可能被旧授权启动的宿主的持久终止证据。
- 现有 Membership、EnsureReplica、DestroyReplica、Rebalance、Drain 对受管 Group
  必须接入同一目录操作排他规则和本地 admission；仅有 Control 内存 lease 不够。
  已接受的旧动作在迁移规划固定之前排空，不能带着旧结果跨越迁移屏障。

不通过“新旧 Control 的时钟谁更新”决策；不使用 TTL 删除永久围栏。
目录错误、未知版本、状态冲突均关闭新生命周期 admission，不能退化为 Legacy 模式。
首版不支持两个 Control 进程主动运行，即使它们共享同一 etcd；CAS 是 Group 冲突/重试
保护，不是完整的 Control 高可用协议。单实例部署约束和现有目录锁继续保留。

## 持久化、重启和灾难边界

Node 在创建任意受管文件之前持久化 authority/generation/manifest；
在注册 peer/client handler 之前恢复并校验本地 fence 与权威目录。
旧目录 revision、高于目录的本地 generation、authority/etcd identity 不符必须停止该
Group 启动并报告 `AUTHORITY_MISMATCH`，不能把高水位降低。
受管目录和文件必须版本化、校验、force 后原子发布；字节格式在实现 D1 对齐 Storage。
旧 binary 不理解 fence，受管格式上线后的降级禁止。
Replica 数据按 Group/generation 隔离，永久 fence 放在其可清理目录之外。
本地数据丢失不允许对 RUNNING generation 再执行空 genesis/bootstrap；只能走经审核的
副本替换/追赶路径，不能以“仍是相同 manifest”为由重置投票或业务状态。

Control 普通重启按目录未完成记录和 Node 实际状态继续同一 operation；不重放旧命令队列。
目录暂时不可用时：已运行且本地允许的稳定 Group 继续 Raft 写读；创建、迁移、新 Node
启动及路由 cache miss 失败关闭；已封存的 Group 不得因目录不可用重新服务。

etcd 快照恢复可能回退目录数据；增加 etcd revision 不会重建丢失的业务归属决策。
因此恢复为新的 etcd logical cluster identity 后必须停用目录 mutations 和受管新启动，
隔离旧目录，核对所有受管 Node 的 generation/fence 与审计后再专门批准恢复。
首版不提供自动灾难恢复、跨目录合并或丢失所有 fence 后的重建。
这一限制参考 [etcd disaster recovery](https://etcd.io/docs/v3.6/op-guide/recovery/)，
具体 HyperRaft 隔离规则是本提案的设计要求。

## 资源、线程与关闭

建议首版硬上限（为正确性边界，不是容量验收结果）：10,000 个目录身份（含 tombstone），
每条主记录/manifest 64 KiB、单次响应 1 MiB、列表页 100，宿主授权每 Group 最多 256 条。
全域幂等记录最多 100,000 条；达到任一永久记录容量必须拒绝新 admission，
不能自动淘汰 ID、generation 或安全 tombstone。后续归档需另行设计，UI timeline 的
128 条截断规则不适用于权威记录。

每进程一个 adapter session；最多 32 个外部请求、256 个待处理工作、默认 5 秒调用超时。
路由 cache 最多 10,000 Group，同一 miss 合并，最多 32 个刷新，失败不创建无限重试。
Control 默认最多一个活跃跨 Cluster 迁移、16 个排队请求；复用全局 bounded workers。
网络/文件 I/O 在共享 managed worker 上执行，完成后回到协议/State stripe 的原 owner；
不得在热路径阻塞，不建 per-Group pool。发布的 completion 也必须预留容量。
关闭停止 admission，排空或明确失败已接受请求；目录中的持久阶段保留，重新启动后恢复。

etcd adapter 可通过官方 [JSON gateway](https://etcd.io/docs/v3.6/dev-guide/api_grpc_gateway/)
的 Range/Txn 实现，首版无 watch；JDK HTTP、认证 token、JSON 和连接均封装在 adapter。
框架 worker 使用 ExecutorFactory/ManagedExecutor，客户端内部资源必须有关闭 owner。
实现时核实库/版本和线程行为，不把本文当作已经选定 Java SDK 的证明。

## 验收契约（全部 NOT RUN）

- C-01：相同 ID 并发不同 manifest，仅一个成功；同 key 重试返回同一结果。
- C-02：CAS 提交后丢失响应、Control 本地记录写失败，仍不重复预留或执行。
- C-03：目录不可用、revision 冲突、权限失败、损坏/超长值、容量满均明确拒绝。
- C-04：目录恢复成新 identity、旧 Node 文件、迟到启动/取消指令不能降低围栏。
- C-05：Membership/hosting 与迁移并发，只能一个获得阶段许可，所有迟到 completion 被校验。
- C-06：真实 etcd 事务与重启验收，加有界并发、关闭、超时；mock 不替代真实目录验证。
