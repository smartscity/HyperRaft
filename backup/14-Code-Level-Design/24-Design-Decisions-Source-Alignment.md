# 本轮新增决策、原文对齐与范围边界

**来源区分：**“基线”指本次上传的129份Markdown；“LLD决策”是本轮完成细节时新增的设计；外部资料只核对通用库/协议边界。没有读取真实生产Java仓库，也没有把旧压缩包替代最新基线。

## 1. 本轮决定的可编码细节

| ID | 原文状况 | 本轮决定 | 权威落点 |
|---|---|---|---|
| LLD-01 | 没有完整Java包与构建源码 | Java21签名，`com.smartscity.hyperraft`根包；10个生产模块不增设 | 01/02 |
| LLD-02 | Command/Query payload和ID value为TBD | 字符串身份值；typed Command/Query；输入不可变/编码快照 | 03、26及对应字段文件 |
| LLD-03 | 旧 LLD 让 Apply 返回业务响应，与已确认的 `void apply` 冲突 | `void apply(Command<?>)`；只读 `query(Query<?>)` 返回业务 `Result<?>`；写入 ACK 是原始 LogPosition | [StateMachine](../07-Data-Structures/application/16-StateMachine.md)、[03](03-Public-API.md) |
| LLD-04 | 旧捕获 API 把业务快照与 Raft 位置混合 | `capture()` 返回仅含业务状态的 Snapshot；Runtime 单独绑定 SnapshotMetadata，后台 Codec 编码；StateAgent 在 StateMachine.close 前关闭 Snapshot | [StateMachine](../07-Data-Structures/application/16-StateMachine.md)、[Snapshot](../07-Data-Structures/snapshot/20-Snapshot.md)、[Metadata](../07-Data-Structures/snapshot/22-SnapshotMetadata.md)、[13](13-Snapshot-Install.md) |
| LLD-05 | Snapshot成员字段是单份Config但描述Joint | 改为index时刻的GroupMembership，后缀重建之后的变化 | Snapshot字段文件、13 |
| LLD-06 | 配置激活时点未冻结 | latest accepted configuration生效；持久化gate；Joint后Final两阶段 | 09-Raft-Protocol、07 |
| LLD-07 | Follower Commit只限本地durable末尾 | 同时限制当前Leader已验证匹配前缀，单调推进 | 09-Raft-Protocol、06 |
| LLD-08 | safeCommitIndex来源抽象 | 有效Snapshot与有序持久CommitCheckpoint；checkpoint可滞后 | 12/14 |
| LLD-09 | Event source可持久化或重建，未选择 | 本地EventJournal+保留WAL/profile重建；cursor旧则保守重放 | 11/18 |
| LLD-10 | SDK callback线程缺失 | 独立有界ClientExecution I/O/完成资源 | 15 |
| LLD-11 | Codec frame/entryKind缺少精确定义 | 明确v1前导头、family、semantic entry kinds、版本检查 | 17/26、Raft条目词汇 |
| LLD-12 | 概览依赖省略类型级边 | 单向Core/API、Codec/Core等，Runtime为composition root | 01 |

上述是设计选择，不是已上线配置或经过 benchmark 证明的结论。本轮关联命名调整包括旧业务 `api.application.Response` → `Result`，通信信封统一为 `api.message.Request/Response/Header`；两者职责不同，不能仅靠 import 区分。详细迁移清单见 [复审表](27-Revision-Review.md)。

## 2. 明确保留的范围边界

- 生产Control Plane的OperationStore后端、HA部署与认证密钥管理，基线未选择，本轮只定义端口/拒绝默认；开发内存实现不能宣传持久化。
- 自动WAL/Snapshot/Event GC为原PRD非首版生产范围。当前保留源数据并以磁盘门限拒绝新写；不靠尚未实现的GC维持“无限运行”。
- 大状态COW/MVCC、热更新执行profile、Follower线性读、Leader Lease及DSL只保留扩展位置，不制造假实现类。
- 本轮定义统一frame前导头及逻辑record；实际编码器、字节golden fixtures、库版本锁定与文件系统durability验证仍是施工产物，不声称已执行。

## 3. Runtime 自动输出与业务边界

StateMachine 不承担输出发布；StateAgent 在成功 Apply 后依据已冻结 Command 和日志位置形成内部输出。Sink 通过版本化 `commandTypes` 声明兴趣，Runtime 负责过滤与投递。`void apply` 无法提供业务接受/拒绝分支，输出只表示 Apply 正常完成；需要更细的业务结果必须先单独批准输入/API 契约变更。现有可恢复源、游标、重放和 fencing 保留，见 [18](18-Event-Sink-Replay.md)。

## 4. 外部一手资料的使用范围

| 资料 | 核对事项 |
|---|---|
| [Raft扩展论文](https://raft.github.io/raft.pdf)，Figure 2 / §6 | 匹配日志前缀限制，以及latest-configuration/joint到final的生效区别；与本轮同步修正对应 |
| [Aeron官方Publications](https://aeron.io/docs/aeron/publications-subscriptions/) | offer复制源buffer到本地log，tryClaim生命周期与背压返回 |
| [Disruptor User Guide](https://lmax-exchange.github.io/disruptor/user-guide/index.html) | ring publication/consumer顺序的背景；不因此为HyperRaft强加新线程 |

外部资料不负责定义HyperRaft业务事件、Cursor、线程数量或API；这些来自基线和本轮明确列出的LLD选择。未用第三方文章覆盖项目协议，也未把网络查询当成私有仓库核查。

## 5. 开始编码前仅需确认的部署项

项目真实Gradle模块/源集、实际JDK/依赖锁版本、Node/Cluster身份分配、数据盘/文件系统、启用的Sink/Control adapter。若与本LLD参数不同，先调整配置或记录兼容差异；不要求重建一套Implementation Contract或重写AGENTS。
