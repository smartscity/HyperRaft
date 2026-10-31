# 普通写入：最终逐步骤评审与优化结果

**当前实现只保留有界近期日志缓存；调度轮转试验已回滚。架构名称不保证更低延迟。**

[Actions 41187550462](https://github.com/smartscity/HyperRaft/actions/runs/41187550462) · original `d301fd7` · retained/harness `83c9c06`

本轮同机诊断全程 Mean：140.778 → 122.676 ms (-12.86%); JRaft 80.727 ms. 这只是本轮 64 在途诊断结果；固定工作量矩阵另列。

## 结论：有可保留的收益，但没有全面超过 JRaft

**保留近期日志缓存，否决调度轮转；“所有场景 Mean/P50/P99 同时改善”和“全面快于 JRaft”均未达成。** 缓存消除了已证实的重复读取和长锁耦合。它在固定工作量的十个可比场景中，九个场景的 pooled Mean 更低，但这不是九个独立显著性结论：多 Group 存在轮间反转，32 KiB 没有明确均值收益，历史增长的 P99 退化则三轮一致。长期保留建议有明确边界，尾延迟敏感的历史增长负载仍是未解决风险；不能把缓存作为全场景性能验收通过的依据。

| 固定工作 / 历史条件 | 原始 Mean / P99 ms | 缓存 Mean / P99 ms | JRaft Mean / P99 ms | 判断 |
|---|---|---|---|---|
| 64 在途、4,096 条 | 91.773 / 193.689 | 74.890 / 180.065 | 63.738 / 148.593 | 缓存 Mean −18.40%、P99 −7.03%；三轮均值均改善，但仍比 JRaft 慢 17.50% |
| 128 在途、4,096 条 | 183.566 / 378.709 | 140.660 / 265.534 | 158.513 / 388.277 | 本格 pooled 数字优于 JRaft；第一轮仍输，不能宣布稳定超越 |
| 四 Group，共 16,384 条 | 71.967 / 200.770 | 65.926 / 182.447 | 43.419 / 162.118 | 缓存 pooled Mean −8.39%；第二轮均值/P99 反向，仍慢于 JRaft |
| 预载 4,096，再测 4,096 | 137.918 / 201.415 | 124.220 / 259.227 | 102.179 / 161.134 | Mean −9.93%，但 P99 **+28.70%**；三轮 P99 都退化 |
| 32 KiB 请求 | 490.362 / 1047.459 | 506.321 / 909.358 | 84.317 / 145.171 | Mean +3.25%，范围重叠；无明确均值收益，P99.9 也更差，缓存版约为 JRaft 的 6.00 倍 Mean |
| 250/s 固定到达率 | 12.641 / 28.385 | 11.441 / 23.959 | 1.806 / 5.434 | 无丢弃，缓存改善但低负载仍有明显延迟差距 |

1,500/s 与 5,000/s 都发生压测端容量丢弃，三引擎接纳历史不同，明确标为 `NOT_COMPARABLE_ACCEPTED_HISTORY`。尤其不能拿 5,000/s 的缓存均值 106.961 ms 小于 JRaft 112.820 ms 当作胜出。默认 64 在途的 P99.9 为 224.363→229.092 ms（+2.11%），并未随 Mean 一起下降。

独立诊断的 Mean 为 140.778→122.676 ms（−12.86%），但 P99 为 250.712→266.221 ms（+6.19%），P99.9 为 282.066→482.297 ms（+70.99%）。它是带探针、固定时长且业务历史增长的不同实验，不得与上表相减或选择更好看的那一套作为唯一结论。

## 三个主要机制：原来为什么慢，现在还慢在哪里

**第一，原始 Apply 的存储读取与 mutation 长锁耦合。** 本轮 27,226 次 Leader 逻辑读取全部进入 Segment；缓存版 31,295 次全部命中，Segment 调用为零。单次实际读取墙钟 Mean 从 0.969102 降到 0.008696 ms，阈值 ≥1 ms 的存储监视器等待累计从 20,863.991 降到 45.071 ms。与第 12 项请求等待相交的读取时间从 45.580 降到 0.322 ms；这是缓存最强的代码—观测—对照证据。该时间交集会覆盖多条请求，不等于可以独立回收 45 ms 的另一个优化。

**第二，缓存之后主要差距移到首次发送前的 owner / storage slot / peer 进度门禁。** 第 9 项缓存版比 JRaft 多 **40.989 ms**，全程净差为 41.948 ms；这是可相加区间的算术定位，不是“改一个参数即可回收 98% 差距”的承诺。缓存版首次发送前等待 32.474 ms，其中 APPEND slot 交集 24.484、COMMIT 2.194、READ 1.318、UNKNOWN 约 0.001、slot 外 4.479 ms；owner 返回交集 3.051 ms 已包含在这些 slot 中，不能再加。发出后到 ACK 仍有 13.280 ms，含 Follower 持久化和 Leader 消费 ACK，不是纯网络耗时。窗口配置为每 peer 单数据请求，但实际占用仅约 31.6%–42.5%，因此不能只说“窗口太小”：持续 append 占据存储 slot、peer 进度与 owner 调度共同参与。此前优先轮转已经证明能缩短发送前等待，却未稳定改善全程并伤害极端尾部，故已回滚。

**第三，前序业务的串行执行会放大等待，硬件与负载又影响它的尾部。** 缓存后第 12 项仍有 61.422 ms 与 Leader Apply execute 相交，其中前序业务区间 59.778 ms；它们是包含关系。每任务 Apply 队列 Mean 约 0.23–0.37 ms，不能据此把 71.641 ms 都归因于“线程池排队”。账户安装复制不断增长的 receipt/outbox 历史；固定历史对照中，缓存 Java 分配从约 671 增至 1,915 KiB/成功请求、CPU 从 2.247 增至 3.696 ms/成功请求。它支持历史敏感性，尚不能把每个长尾归因给某次 GC 或某一行复制代码。两核共享 runner 限制真实并行度；跨机器网络、设备独占服务时间及 CPU/off-CPU 火焰图仍未测量。

三者不是可相加的根因百分比。原来的“架构超越”可以表达设计目标，不能替代执行路径证据：共享线程、分层与资源有界并不会自动消除长锁、发送门禁和串行状态安装。JRaft 的原生恢复布局、pipeline、队列和线程实现不同；本报告比较这些具体配置下的行为，不给架构名称排名。

## 哪些优化有效、哪些不应继续堆叠

- **最大已验证实现收益：存储拥有的近期日志缓存。** 默认固定工作量 Mean 减少 16.883 ms，读取/长锁机制得到直接验证；保留 256 条、1 MiB payload 的上限、稳定 metadata/health 检查和安全 miss 路径。它不解决持久化、发送门禁和历史增长尾部。
- **调度轮转：已回滚。** 同轮实验中第 9 项 43.179→25.524 ms，但第 12 项 72.341→83.361 ms，准入 3.511→5.077 ms；全程三轮改善不一致，P99.9 +31.46%。不能为了一个局部漂亮数字保留它。
- **现有攒批有实测价值，不能简单关闭。** 缓存默认 Mean 74.890 ms，Leader append 上限改为 1 后为 122.904 ms；三节点 force/成功请求约 1.401→3.386。这个开关只限制 Leader 客户端 append 批次，Follower 仍可复制批量，所以三节点 append 的实际平均仍为 2.804 条；不能称为所有节点“一条一 force”。JRaft 在该消融格保持原生配置，没有随开关改变。
- **32 KiB 的问题不能靠缓存解释完。** 48 KiB 字节上限使两条 32 KiB 请求无法同批，本轮三节点实际 append Mean=1.000；缓存版 force/成功请求约 11.087，对比默认 1.401。缓存版 CPU 13.184 ms/成功请求、Java 分配约 7,934 KiB，JRaft 分别约 2.601 ms、1,174 KiB（后者不含原生分配）；缓存版三轮 GC 累计 3,008 ms。这定位了批量、持久化频率和分配压力，**没有**证明各自贡献比例，也没有主矩阵 cache hit 探针可用于断言淘汰就是全部原因。
- **Commit 文件删除、常驻 channel、额外忙等/线程池：没有实现。** 本轮 Leader commit 操作墙钟 Mean 1.910 ms，其中 force 1.314、其余 0.596 ms；1.910 ms 是每次操作均值，第 11 项 2.036 ms 是按请求映射后的均值，权重不同；剩余不能全当 channel 开关成本。当前合并和恢复边界已存在，改动需要具体收益与生命周期/故障证明，不能牺牲 durable commit 换数字。

## 下一步按证据安排

1. **先解释已复现的历史增长 P99 回退。** 用相同固定历史和业务状态，再做针对性安装/分配/调度时间交集；保留全部尾部，不能只扩大缓存。验收应要求三轮 Mean 和 P99 改善不互相抵消，并检查 P99.9；当前这项仍 OPEN。
2. **对第 9 项做独立的有界 peer-window 设计与小实验。** 需要明确请求数/字节双限、owner/storage 槽调度、stale/out-of-order ACK、冲突回退、term 失效、重传和关闭语义。比较全程及第 1/9/12 项，若只是搬移等待或恶化尾部就回滚；不是恢复已否决的简单轮转。
3. **针对 32 KiB 单独做字节预算与复制/编码分配消融。** 先量化批次、物理 force、复制次数、堆/原生内存和峰值预算，再决定是否调整现有有界批量或减少重复复制；不得直接放大 batch、删 force 或引入每 Group 线程。

需要的是有边界的架构改进和未覆盖路径的测量，不是再猜一个 Disruptor 参数。后续还需独立机器/网络与更长稳定负载，才能区分两核 hosted runner、磁盘、网络及业务状态增长的上限。


[12-stage raw distributions](phase-f-stage-data.zh-CN.md) · [Fixed-work matrix](phase-f-matrix.zh-CN.md) · [Resources](phase-f-resources.zh-CN.md) · [Gates / retrieval](phase-f-gates.zh-CN.md) · [Evidence](../../evidence/2026-10-31-normal-write-optimization/phase-f-41187550462/README.md)

## 先看全程与每一个位置

![Resource paths](phase-f-resource-paths.zh-CN.svg)

![Stage comparison](phase-f-stages.zh-CN.svg)

| 阶段 | 原始 Mean / P50 / P99 | 保留版 Mean / P50 / P99 | JRaft Mean / P50 / P99 | 保留版 Mean 变化 |
|---|---|---|---|---|
| 全程 | 140.778 / 134.794 / 250.712 | 122.676 / 116.534 / 266.221 | 80.727 / 77.997 / 160.861 | -18.102 ms |
| 请求提交 / 准入排队 | 2.519 / 1.667 / 15.277 | 3.057 / 1.790 / 25.168 | 0.509 / 0.139 / 5.004 | +0.538 ms |
| 日志接纳至业务 Apply 开始 | 136.737 / 131.134 / 246.009 | 117.487 / 111.336 / 255.568 | 78.422 / 75.707 / 157.338 | -19.250 ms |
| 业务计算 | 0.033 / 0.010 / 0.599 | 0.051 / 0.010 / 0.916 | 0.033 / 0.005 / 0.656 | +0.018 ms |
| 不可变状态安装 | 0.913 / 0.524 / 4.332 | 1.431 / 1.092 / 5.531 | 1.108 / 0.448 / 5.531 | +0.518 ms |
| 状态安装至观察到完成 | 0.575 / 0.257 / 3.991 | 0.650 / 0.258 / 4.628 | 0.655 / 0.245 / 4.369 | +0.075 ms |
| 存储准备 / 排队 | 0.470 / 0.167 / 3.391 | 0.480 / 0.172 / 3.925 | 0.584 / 0.245 / 5.182 | +0.010 ms |
| Leader 日志同步持久化 | 2.542 / 1.987 / 8.376 | 3.035 / 2.442 / 8.969 | 0.967 / 0.580 / 4.619 | +0.494 ms |
| 首次发送至首次成功 ACK | 11.970 / 10.432 / 32.154 | 13.280 / 12.266 / 34.259 | 4.468 / 3.267 / 22.475 | +1.310 ms |
| 日志接纳至提交派发 | 33.453 / 24.712 / 133.660 | 45.846 / 39.907 / 128.736 | 4.856 / 3.575 / 23.985 | +12.393 ms |
| 提交元数据存储排队 | 0.323 / 0.113 / 2.530 | 0.291 / 0.108 / 2.210 | N/A | -0.032 ms |
| 提交元数据持久化 | 1.935 / 1.454 / 5.526 | 2.036 / 1.661 / 6.414 | N/A | +0.101 ms |
| 提交派发至业务 Apply 开始 | 103.284 / 102.441 / 220.838 | 71.641 / 60.949 / 223.447 | 73.565 / 71.300 / 150.899 | -31.643 ms |

1–5 分割全程，2=9+12；6–12 是重叠或嵌套观察，不能再次累加，分位数不能相加。第 12 项从派发 commit 存储操作时起算，不是 durable commit 完成之后才起算。已运行 Apply 可直接观察新 durable prefix，未必等本轮 owner 回调。

![Mean change decomposition](phase-f-waterfall.zh-CN.svg)

## 逐位置：哪里好、哪里不好、怎样更优

下表的数值变化是观察；解释来自源码和独立探针。相同后台执行可被多条请求等待窗口覆盖，不能把每个差额都当作独立优化收益。

| # | 同机观察（Mean / P99 变化） | 机制与证据边界 | 改进与验证方向 |
|---|---|---|---|
| 1. 请求提交 / 准入排队 | 较原始：均值退化，P99退化。原始→缓存 +0.538 / +9.891 ms; 缓存−J +2.548 / +20.164 ms | 有界入队、owner 接纳与存储门禁共同影响；不是纯编码或纯 Disruptor 时间。 | 保留背压；先分离 offer/queue-residence/owner-return，避免靠忙等争抢共享 CPU。 |
| 2. 日志接纳至业务 Apply 开始 | 较原始：均值改善，P99退化。原始→缓存 -19.250 / +9.560 ms; 缓存−J +39.065 / +98.230 ms | 父区间，等于第 9 + 12 项；不能把它作为第三份独立耗时。 | 针对第 9、12 项的具体等待机制优化，按同一请求重算。 |
| 3. 业务计算 | 较原始：均值退化，P99退化。原始→缓存 +0.018 / +0.317 ms; 缓存−J +0.018 / +0.259 ms | 两端使用相同账户计算；普通写入在 Apply 执行，未前置计算。 | 保持计算位置；不通过减少业务语义来换数字。 |
| 4. 不可变状态安装 | 较原始：均值退化，P99退化。原始→缓存 +0.518 / +1.199 ms; 缓存−J +0.323 / -0.000 ms | 安装不可变账户、回执及 outbox 会复制增长历史；单条成本还可能阻塞后续请求。 | 若固定历史对照仍受此限制，单独评估共享业务状态结构；保留幂等、顺序、快照和 outbox。 |
| 5. 状态安装至观察到完成 | 较原始：均值退化，P99退化。原始→缓存 +0.075 / +0.638 ms; 缓存−J -0.005 / +0.259 ms | HyperRaft 适配器轮询 committed/applied/receipt；JRaft 经 FSM closure。这里含适配器差异。 | 完整 SDK/RPC 延迟另测；不能把轮询成本泛化为生产 Raft 核心开销。 |
| 6. 存储准备 / 排队 | 较原始：均值退化，P99退化。原始→缓存 +0.010 / +0.534 ms; 缓存−J -0.104 / -1.257 ms | 共享存储执行器的准备/排队；已包含在其他请求区间，非新增可相加成本。 | 结合队列分布、CPU 和 force 长尾定位；不增加每 Group 线程池。 |
| 7. Leader 日志同步持久化 | 较原始：均值退化，P99退化。原始→缓存 +0.494 / +0.593 ms; 缓存−J +2.068 / +4.351 ms | WAL、数据 force、metadata 原子发布与软件/锁共同构成；JRaft 使用不同的 RocksDB 原生布局。 | 用 append-1 消融和实际批量/force 计数评估；不删除恢复边界或加入固定 sleep。 |
| 8. 首次发送至首次成功 ACK | 较原始：均值退化，P99退化。原始→缓存 +1.310 / +2.105 ms; 缓存−J +8.811 / +11.784 ms | 包括传输、Follower 队列/持久化，以及 Leader 消费 ACK；不是网络 RTT。 | 继续区分发送前等待和发出后的等待；流水线需同时检查 ACK 尾部、重试和回退。 |
| 9. 日志接纳至提交派发 | 较原始：均值退化，P99改善。原始→缓存 +12.393 / -4.924 ms; 缓存−J +40.989 / +104.751 ms | owner 存储 slot、peer 进度/单在途门禁及 quorum 推进共同影响；已有本地磁盘与快发重叠。 | 后续首选有界 peer-window 独立设计/试验：请求数与字节双限、stale ACK、冲突回退及 term 失效；不恢复已否决的单纯轮转。 |
| 10. 提交元数据存储排队 | 较原始：均值改善，P99改善。原始→缓存 -0.032 / -0.320 ms; J: N/A | commit 操作在共享存储线程上的排队。JRaft 没有同名独立文件区间，N/A 不是零。 | 保留当前最高可提交 index 的合并；按等待窗口求交，避免把此项与第 12 项重复累加。 |
| 11. 提交元数据持久化 | 较原始：均值退化，P99退化。原始→缓存 +0.101 / +0.887 ms; J: N/A | 临时 metadata 文件 force、rename 和目录 force；原先可通过同一存储锁阻塞旧 committed 条目的读取。 | 缓存命中已避开无关 mutation 长锁；miss 仍走安全路径。格式/持久化简化须另作故障模型与迁移评审。 |
| 12. 提交派发至业务 Apply 开始 | 较原始：均值改善，P99退化。原始→缓存 -31.643 / +2.609 ms; 缓存−J -1.924 / +72.548 ms | 从 commit 派发到业务开始，含 commit 发布、Apply 排队、前序业务、读取与解码；并非单次读 I/O。 | 保留经验证的近期日志复用；用读取/执行/未覆盖交集辨别残余，不能把父区间全部归因于磁盘或 GC。 |

## 实际全链路与并发关系

```mermaid
sequenceDiagram
    participant C as 驱动 / 嵌入式入口
    participant O as 共享 Replica owner
    participant W as 共享存储执行器
    participant L as FileLogStorage 所有者
    participant N as Aeron / Follower
    participant A as 共享 State stripe
    C->>C: 编码及 payload 复制
    C->>O: 有界 append mailbox
    O->>O: 校验、连续 index 预留、peer 门禁
    par 本地持久化
        O->>W: 提交不可变 append batch
        W->>L: WAL force 后发布 metadata
        L-->>O: 本地 durable 回执
    and 满足门禁的复制
        O->>N: peer 门禁允许时发送不可变 batch
        N->>N: Follower 持久化 append
        N-->>O: 匹配 ACK 经有界 inbox 回到 owner
    end
    O->>O: 本地 durable 加当前 term quorum
    O->>W: 派发 commit 发布
    W->>L: 临时文件 force、rename、目录 force
    L->>L: 发布 durable commitIndex
    opt 没有运行中的 Apply 任务
        W-->>O: 操作完成
        O->>A: 合并的 CommittedApply 任务
    end
    Note over L,A: 已运行 Apply 可能早于 owner 回调看到 durable commit
    loop 按 index 顺序消费 committed 日志
        A->>L: State 线程同步查找 entry
        alt 保留缓存命中且 metadata 稳定、存储健康
            L-->>A: 短缓存锁取不可变 LogEntry
        else 原始版本或安全缓存回退
            L->>L: mutation 监视器、文件读取、CRC 与重建
            L-->>A: 不可变 LogEntry
        end
        A->>A: payload 复制、解码、计算、安装、appliedIndex
    end
    C->>C: 核对 committed/apply/receipt 后完成结果
```

访问 L 是存储对象调用，并不代表切换到存储线程：旧版和 miss 的同步读取发生在 State stripe。磁盘与网络已经允许重叠，ACK 早到不能绕过本地持久化或 quorum。

```mermaid
flowchart LR
    subgraph BEFORE["原始 HyperRaft"]
        direction TB
        B0["1 准入<br/>2.519 ms"]
        B1["9 提交前<br/>33.453 ms"]
        B0 --> B1
        B2["12 Apply 前等待<br/>103.284 ms"]
        B1 --> B2
        B3["3 业务计算<br/>0.033 ms"]
        B2 --> B3
        B4["4 状态安装<br/>0.913 ms"]
        B3 --> B4
        B5["5 完成<br/>0.575 ms"]
        B4 --> B5
    end
    subgraph AFTER["保留缓存版 HyperRaft"]
        direction TB
        C0["1 准入<br/>3.057 ms"]
        C1["9 提交前<br/>45.846 ms"]
        C0 --> C1
        C2["12 Apply 前等待<br/>71.641 ms"]
        C1 --> C2
        C3["3 业务计算<br/>0.051 ms"]
        C2 --> C3
        C4["4 状态安装<br/>1.431 ms"]
        C3 --> C4
        C5["5 完成<br/>0.650 ms"]
        C4 --> C5
    end
    BEFORE ~~~ AFTER
```

这里只画可相加的请求时间分区；不是把并行的磁盘与网络强行串起来。

## 哪些改动保留，哪些回滚

| Phase | 实现 / 实验结论 | 证据 |
|---|---|---|
| A | 原始单轮 P99 优势未稳定复现；不预设架构更快。 | [Phase A](phase-a.zh-CN.md) |
| B | RecentLogEntries：256 条 / 1 MiB payload，缓存属于 Storage。重复诊断支持读取复用收益，最终适用范围以本轮矩阵为准。 | [Phase B](phase-b.zh-CN.md) |
| C | 公平轮转曾缩短首次发送等待，但三轮全程改善不一致，P99.9 +31.46%；已回滚，未叠加多窗口复杂性。 | [Phase C](phase-c-scheduler.zh-CN.md) |
| D/E | 保留 commit 恢复边界、现有 coalescing 和共享线程/背压；没有凭残余时间实现 channel 常驻或忙等。 | [D/E review](phase-d-e.zh-CN.md) |
| F | 相同工作、历史、payload、共享 Group、到达率及独立冷/热读对照；未改变生产 runtime。 | [Matrix](phase-f-matrix.zh-CN.md) |

## 缓存：收益来源、代价与安全边界

旧路径在 `FileLogStorage.entry/entries` 获取 mutation 监视器，可能等待其他 append/commit 的 force，再读 Segment、校验 CRC、重建日志对象。新 `RecentLogEntries` 拥有 FIFO、条数/字节预算、连续范围获取和失效；命中的 committed 身份在前后验证相同 durable metadata 及健康状态，避开无关 mutation 长锁。payload 防御复制、业务解码及计算仍保留。

新增成本是每副本/Group 最多 1 MiB payload 加映射/对象开销、短缓存锁与 miss 检查；不是整个集群只占 1 MiB。大 payload、较大工作集、重启冷读或淘汰可能减少收益。缓存不改变 WAL/metadata 的 force 策略，实际次数仍受攒批和 commit 合并影响；缓存不参与恢复权威；截断、替换、快照、compact、poison 和 reopen 的正确性证据在 Phase B。

## 不能伪造的细分与采样

编码、准入校验、offer、owner 唤醒、index 预留和业务 Decode 的独占 Mean/P50/P99 为 NOT_MEASURED；它们分别位于第 1/9/12 项内，不能重复填父区间。磁盘 force、monitor 阈值等待、Apply read/execute、peer 门禁和等待窗口交集来自诊断；CPU/off-CPU 火焰图为 NOT_MEASURED。GC/OS 尖峰可能横跨多步，只有时间交集不能证明因果。

本轮没有独立跨机器网络 RTT，也没有硬件电源故障验证或长期稳态容量。弱持久化模式未运行；不能为了矩阵对称虚构可用模式。固定到达率的短观察仍有增长的业务历史。

## 源码与线程所有权索引

- [Admission](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaInbox.java)
- [Owner/storage gates](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java)
- [Storage operation owner](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaStorage.java)
- [Replication/commit](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java)
- [Peer flight identity](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationSession.java)
- [Apply scheduling](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/CommittedApply.java)
- [Ordered retrieval](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/ApplyGroup.java)
- [Durable log/cache](../../../../hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java)
- [Cache owner](../../../../hyperraft-storage/src/main/java/io/hyperraft/storage/log/RecentLogEntries.java)
- [Atomic publication](../../../../hyperraft-storage/src/main/java/io/hyperraft/storage/file/AtomicStorageFile.java)
- [Business state](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountStateMachine.java)
- [HyperRaft completion adapter](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/HyperRaftNormalLane.java)
- [JRaft completion adapter](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/JraftAccountStateMachine.java)

Replica owner 串行推进多个 Group；共享存储 worker 执行阻塞 I/O；共享 State stripe 保持每 Group 顺序；Aeron/Follower 与 native JRaft workers 按原有所有权运行。没有新增每 Group 应用线程。

## 线程、队列与跨阶段影响

```mermaid
flowchart TB
    C["驱动 / 嵌入式入口"] --> Q["有界 Disruptor mailbox"]
    Q --> O["共享 Replica owner / Group 内串行状态"]
    O --> W["有界共享存储执行器"]
    W --> D[("WAL / metadata / directory force")]
    O --> N["Aeron / 原生传输 / Follower durable ACK"]
    N --> Q
    W --> O
    O --> A["合并任务 / 共享 State stripe"]
    A --> H["缓存命中 / 短锁 / payload 复制"]
    A --> M["安全 miss / mutation 锁 / 文件读取"]
    D -. "可能阻塞并行 miss 读取" .-> M
    H --> B["顺序解码 / 计算 / 不可变状态安装"]
    M --> B
    B --> C
    J["JVM GC / safepoint / OS 调度"] -. "可能跨阶段影响；不是已证因果" .-> A
    J -.-> O
    J -.-> W
    classDef memory fill:#dcfce7,stroke:#15803d
    classDef disk fill:#ffedd5,stroke:#b45309
    classDef network fill:#dbeafe,stroke:#2563eb
    classDef queue fill:#e2e8f0,stroke:#475569
    classDef jitter fill:#f3e8ff,stroke:#9333ea
    class H,B memory
    class D,M disk
    class N network
    class Q,O,W,A queue
    class J jitter
```

## 一个真实长尾：慢在前序业务，不应直接贴上“磁盘”或“GC”标签

诊断样本 `1-5-CANDIDATE` 的请求 1103 全程 **515.845 ms**，其中第 12 项 **500.306 ms**。同 Leader State 线程区间求交得到：读取 **0.521 ms**、Apply execute **455.512 ms**、未覆盖 **44.273 ms**；前序业务 **450.821 ms** 是 execute 的子集。最大的几个相交状态安装分别约 15.086、12.725、12.456 ms，等待由一串前序工作放大。这定位了长尾所在位置，尚未把安装墙钟进一步拆成纯 CPU、GC 和被 OS 抢占时间。

该样本有 17 条 >500 ms 请求，发生在请求 1098–1116 附近，并非全部落在最后 64 条 drain 请求。样本最长 GC pause 54.968 ms、已观测最长 force 6.562 ms，都不能单凭最大值解释 500 ms 的等待。完整尾部保留于 [tails.json](../../evidence/2026-10-31-normal-write-optimization/phase-f-41187550462/tails.json)，上述精确交集见 [tail-focus.json](../../evidence/2026-10-31-normal-write-optimization/phase-f-41187550462/tail-focus.json)。

默认固定工作量三轮中，按进程 CPU 时间除以同窗口墙钟及 2 vCPU 归一，原始 HyperRaft 使用率 94.20%–94.84%，缓存版 94.51%–95.63%，JRaft 97.47%–97.86%。这证明该 runner 的 CPU 很忙，不能证明所有等待都是 CPU 服务时间，也不能支持继续增加线程/忙等。所有统计包含同 JVM 的三副本及驱动。

## 正确性、复现与验收边界

| 检查 | 实际证据 | 结论 |
|---|---|---|
| 原始/保留版/共同 harness | 原始 d301fd7；保留及 harness 83c9c06；前后源码/二进制/外部依赖哈希 | PASS；保留版生产 main 与 5e10100 完全一致 |
| Runtime / Storage 回归 | 本次 Actions 132 / 59 项，失败、错误、跳过均为 0 | PASS；不是协议形式化证明 |
| Benchmark 正确性 / native probes | 本次 Actions 26 项；原始 2、保留 4 项显式 probe | PASS，失败、错误、跳过均为 0 |
| 账户历史与成功条件 | 108 样本：全部副本回执/outbox/账户版本/余额/顺序及 committed Apply 校验 | PASS；未将本地 append Future 当成功 |
| 过载与失败记录 | 每个 intent 保留；预提交 DRIVER_DROP 单列；无提交失败、隐藏尾部或测量重跑 | PASS；过载两格不做延迟排名 |
| 原始附件和离线归约 | ZIP 完整 SHA256、两份 raw manifest、18 个完整诊断与 120 个矩阵样本 | 本地重算 PASS；无 native signal dump 干扰 |
| 诊断盲区 | 候选 3.5 样本有一个 UNKNOWN storage slot；其平均 pre-send 交集约 0.001 ms | 明确保留 UNKNOWN，未填零；协议重传本轮两种 HyperRaft 均为 0 |
| 缓存故障边界 | Phase B 59 项 Storage、Runtime/198 项集成等既有完整快照证据；截断、替换、快照、compact、poison、reopen | 引用原快照，不冒充本轮新全量测试；本轮又运行上述 59/132 回归 |
| 构建 | 本轮远端 baseline 2m6s、candidate 2m39s；本地最终受影响 build/installDist 2m42s | PASS；Phase F 新的全仓 clean build 为 NOT_RUN |
| Python / 文档 | 远端与本地各 75 项 Python 通过；最终链接/图形校验另见 evidence verification | 不把重复执行相加为独立测试数 |
| 正式容量 / 真机断电 / 弱持久化 / CPU与off-CPU火焰图 | 未执行或未测量 | NOT_RUN / NOT_VERIFIED / NOT_MEASURED |

详见 [本轮验证清单](../../evidence/2026-10-31-normal-write-optimization/phase-f-41187550462/validation.json)、[本地正确性证据](../../evidence/2026-10-31-normal-write-optimization/phase-f-local/README.md)与 [Phase B](phase-b.zh-CN.md)。三副本同 JVM、EPYC 7763 的 2 vCPU hosted runner、Java 21.0.13、1 GiB heap、ext4；三轮是描述性重复，不是跨机器置信区间。两端保持原生持久化和 committed Leader Apply 成功边界，但存储布局、内部批量及原生指标成本不相同；缺失的 JRaft force/队列观测仍是 N/A。
