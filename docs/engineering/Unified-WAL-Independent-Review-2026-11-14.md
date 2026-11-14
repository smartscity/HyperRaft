# Unified WAL — independent design review

Status: **DESIGN_CHANGE_REQUIRED / NOT IMPLEMENTED / NOT RUN**. This review is
separate from the five approved compatible write-performance changes. It does not
change the current [format source of truth](../05-Code-Level-Design/05-Storage/07-Segmented-Log-Format.md).

## 中文结论

统一 WAL 值得进入详细设计，但不能作为删除现有 journal/force 的小改动。
它能争取省掉的是“普通日志数据已经同步后，再同步一次 lastIndex 元数据”；
多数派确认之后的 COMMIT 持久化仍保留。是否值得实施，取决于五项改造后的
真实磁盘边界及全程瓶颈，而不是把一次 force 直接换算成固定收益毫秒数。

当前普通尾批路径是：数据写入并 force → journal 发布 lastIndex 并 force；
符合当前本地持久化/任期/多数派资格后，COMMIT journal force → 允许 Apply。
复制可与本地追加并行，因此这些文字不能作为全程可相加的阶段列表。
已有“先前合格 COMMIT + 后续 APPEND”融合保留，不能重复算作统一 WAL 新收益。

### 建议的边界

| 概念 | 新设计必须负责的事实 | 不能用什么替代 |
|---|---|---|
| 日志批次 | 可验证的 DATA 记录及批次结束/发布记录，恢复到完整逻辑批次边界 | 不能仅扫描每条 CRC 正确的 DATA 就暴露半个批次 |
| 提交 | 独立 COMMIT 记录，目标不得超过原提交资格允许的 durable 前缀 | 不能把 lastIndex 当 commitIndex；不能提前持久化尚未合格的 COMMIT |
| 截断 | 有序且持久的 TRUNCATE fence / 分支身份，使旧尾部永远不能复活 | 不能仅按最大的 index 选择恢复分支 |
| 检查点/快照 | 完整恢复位置、term、commit、snapshot 边界与文件身份；先发布，再删除旧文件 | 不能删除唯一恢复证据后才写检查点 |
| 换任期 | 保留独立 election metadata 的 term/vote 持久化与原独占屏障 | 不能把此项目悄悄扩大成另一套投票持久化协议 |
| 故障结果 | 写/force 失败使 owner 失效；调用方结果仍可能 UNKNOWN | 不能保证超时/失败代表没有执行，也不能自动重发业务写 |

**批次原子恢复是必须补齐的设计点。** 当前 metadata 在整次追加完成后发布；
如果新 WAL 只逐条接受完整 DATA，崩溃可能暴露本来尚未完整发布的半批。
因此需要可验证的 batch-end 或等价事务发布记录。跨 segment 的一个逻辑
追加也必须整体闭合；不得为了简化实现降低现有恢复发布语义。具体记录布局、
最大事务边界及跨 segment 校验尚未定稿，不能声称设计已冻结。

连续负载可将“上一批已经合格的 COMMIT”和“下一批 DATA + batch-end”一起
force。无下一批时仍应有界及时 flush；最后一笔仍可能经历数据 durable 与
提交 durable 两道必要边界。合并不能跨任期、截断、快照或失败屏障。

### 独立实施前的评审门槛

1. 给出完整版本化字节布局、CRC/长度/序列/批次/分支不变量和恢复状态机。
2. 明确合法未发布尾部与完整坏记录的区别；完整坏记录失败关闭，不跳过。
   所有判断仍依赖现有文件系统/设备兑现 force 的运维前提。
3. 旧格式恢复和迁移必须可验证；新格式 guard 最后发布，旧二进制明确拒绝，
   不把旧 metadata 备份覆盖到新 WAL 上。迁移期间双格式权威选择只有一个。
4. 在每个 write、force、batch-end、COMMIT、truncate fence、checkpoint、
   rename、directory force、rotation、迁移边界验证进程终止及注入失败。
   部分写、完整损坏、缺文件、错误身份和旧分支尾部都需要独立案例。
5. 验证已有同步追加/提交/恢复 API 的返回值和失败语义、用户结果及任期规则。
6. 使用同一负载和硬件比较物理同步次数、CPU、全程/P99、恢复时间与额外磁盘
   空间，保留原格式对照。同步次数减少但全程退步，不算采用依据。

本轮决定：保留为独立候选，不进入当前五项实现。详细格式、迁移协议与恢复
验证未完成，收益 UNKNOWN，Benchmark NOT RUN。

## English review

A unified WAL is a credible separate design candidate, not permission to remove
an existing journal force. Its potential benefit is eliminating the additional
lastIndex metadata force after ordinary data durability. The existing post-quorum
durable COMMIT barrier remains; existing APPEND/previously-qualified-COMMIT fusion
must not be counted again as a new benefit. Replication overlaps local append,
so the listed dependencies are not additive end-to-end durations.

The design must specify self-describing DATA and a verifiable batch publication
boundary, separate COMMIT, durable truncation/branch identity, checkpoints and
snapshot ownership. Scanning individually valid DATA records alone may expose a
partial logical append that the current metadata publication would not expose.
A batch-end or equivalent transaction publication record is therefore required,
including logical appends crossing segments. The binary layout, transaction bound
and cross-segment validation remain unresolved; this is not a frozen design.

Retain local-durable/term/quorum qualification, separate election metadata and
exclusive barriers, failure poisoning and uncertain-result semantics. Never infer
commit from the log tail or persist an unqualified COMMIT. A busy stream may force
a previously-qualified COMMIT together with the next complete DATA batch; a quiet
last request still requires timely commit flushing and can retain two durability
boundaries.

Before implementation, complete the versioned format and recovery state machine,
validate old-format migration with exactly one authoritative format at each crash
point, and make old binaries reject the new guard. Do not skip complete corrupt
records or resurrect truncated branches. Exercise partial writes and failures at
every write/force/batch-end/COMMIT/truncation/checkpoint/rename/directory-force/
rotation/migration boundary, retaining the existing force-retention assumption.
Confirm existing API results, term/durability/Apply behavior and unknown outcomes.

Compare physical forces, CPU, E2E/P99, recovery time and temporary disk space
against the old format on matched resources. Fewer forces alone do not qualify a
performance improvement. **Decision: separate candidate; no implementation in the
five-stage task. Detailed format/migration/recovery qualification incomplete;
performance contribution UNKNOWN; Benchmark NOT RUN.**
