# Phase B：近期日志复用候选

**状态：正确性验证与同机三轮计时完成；保留缓存进入后续阶段，跨场景长期验收仍待 Phase F。**

本阶段只改变 Storage 拥有的日志读取工作集。复制窗口、owner 调度、WAL force、
commit 原子发布、业务计算和成功边界均沿用原路径。

## 改动前后：磁盘操作继续保留，命中读取避开长锁

```mermaid
flowchart LR
    subgraph BEFORE[原始 HyperRaft]
        direction TB
        B1[State stripe 顺序 Apply] --> B2[检查 durable commitIndex]
        B2 --> B3[等待 FileLogStorage 监视器]
        B3 --> B4[查 Segment / 打开 channel]
        B4 --> B5[读记录 / CRC / 重建 LogEntry]
        B5 --> B6[复制 payload / 解码 / 业务执行]
        BW[storage worker append 或 commit] --> BL[持锁执行 WAL 和 metadata force]
        BL -.可能阻塞.-> B3
    end
    subgraph AFTER[候选 HyperRaft]
        direction TB
        A1[State stripe 顺序 Apply] --> A2[捕获 durable metadata 身份与 committed 边界]
        A2 --> A3{近期日志完整命中?}
        A3 -->|是| A4[短内存锁取不可变 LogEntry]
        A4 --> A5{metadata 未变化且存储健康?}
        A5 -->|是| A6[复制 payload / 解码 / 业务执行]
        A3 -->|否| AF[原有持锁存储读取与 CRC 校验]
        A5 -->|否| AF
        AF --> A6
        AW[storage worker 原有 WAL 和 metadata force] --> AC[成功发布后保留近期身份]
        AC -.有界 FIFO：256 条与 1 MiB payload.-> A3
    end
    BEFORE ~~~ AFTER
    classDef disk fill:#fff0d5,stroke:#b16b00
    classDef memory fill:#e0f3e5,stroke:#27804d
    classDef lock fill:#ffe5e5,stroke:#b54949
    class B4,B5,BL,AF,AW disk
    class A4,A6,AC,B6 memory
    class B3 lock
```

两边都必须先具有有效 committed prefix；缓存不产生新的提交证据。黄色是磁盘
路径，红色是可能等待长时间的监视器，绿色是内存操作。颜色不代表已测耗时。
缓存未命中仍可能等待 I/O；大 payload / 大在途窗口可超过预算，必须另测。

## 工程解释

1. 原始位置：`FileLogStorage.entry/entries` 与 append/commit 共用监视器；
   `ApplyGroup.nextCommittedEntry` 在 State stripe 逐条读取。近期 durable
   数据未被复用，读取可能等待无关 append/commit 的 force。
2. 测量依据：旧报告和 Phase A 的重复原始数据都显示 State 读取交集明显，
   且有存储监视器等待；这些交集不是可直接从端到端相减的独立 CPU 成本。
3. 修改对象：新增 storage-local `RecentLogEntries`，拥有 FIFO、双重容量上限、
   身份校验、范围读取和失效处理；FileLogStorage 只增加一个 owner 引用。
4. 快路径：仅对 retained committed 条目尝试缓存，并验证前后 volatile
   metadata 是同一不可变对象；miss/变化走原同步路径。不自旋、不增加线程。
5. 缓存数据：沿用不可变 LogEntry 的防御复制；不保留异步复用 ByteBuffer。
   不新增 wire/持久化格式/API/外部配置，也不改变 force 次数。
6. 新风险：每副本最多 256 个引用/映射节点和 1 MiB payload；实际 JVM 结构
   额外开销另计，总量随副本数增长。冷读仍慢，大工作集可能淘汰。
7. 安全验证：阻塞 append/commit force 时允许旧 committed 命中读取，但不提前
   发布新 commit；未提交读取继续串行。失败后 poisoning 生效；截断、替换、
   compact、snapshot、reopen 和 eviction 均有确定性测试及既有崩溃回归。
8. 收益与保留决定：同机全程 Mean 70.974 → 64.160 ms（−9.60%），P99 146.181 → 126.715 ms（−13.32%）；原版/候选六个样本 Mean 范围不重叠，三轮方向一致。保留该单项缓存改动继续验证；不宣称所有阶段或每次 P99 都改善。

## 诊断口径

同一 candidate benchmark/agent JAR 测量两种运行时，分别保留 runtime SHA 与
harness SHA。逻辑 Apply 读取内的 Segment.readRange 事件用于识别实际读取；
缺少这类事件的命中推断必须先通过冷读/命中/淘汰探针校验以及原版完整冷读覆盖。
Java 文件调用次数/记录字节不等于设备 IOPS 或实际介质读取字节。

Apply task queue residence 是任务排队时间；batch size 是每个任务实际推进条数。
二者不能直接替代每请求第 12 项。monitor 事件只覆盖 ≥1 ms，不能将未采集的小
等待报告为零。已有 Apply 任务可在 owner 回调前看到 durable commitIndex，
因此 commit 操作与等待窗口按交集分解，不强行串成回调后才开始 Apply。

## 验证与实验

完整干净构建已通过：常规 723 项测试、0 失败、2 项 opt-in 诊断跳过；
另行显式运行的 3 项诊断测试全部通过。198 项集成、132 项 Runtime、59 项
Storage 回归通过；153 项 gate 全通过，MISSING_TEST 0。64 项离线 Python 测试
通过。[本地验证原始证据](../../evidence/2026-10-31-normal-write-optimization/phase-b-local/README.md)。固定工作量测试中的时间只用于检查
测量边界，不作为本地性能结果。最终十二阶段数据见下方；本地验证时间不参与性能比较。


## 同机实测结论与边界

[完整中英数据入口：中文](phase-b-data.zh-CN.md) · [English](phase-b-data.en.md) ·
[原始证据及重算方法](../../evidence/2026-10-31-normal-write-optimization/phase-b-41176102542/README.md)。
Actions **41176102542**，原版 `d301fd7`、候选与共同 harness `5e10100`，三轮
B/C/J/J/C/B，共 18 个样本。2 vCPU EPYC 9V45、Java 21、ext4、3 副本同 JVM、
64 固定在途、每样本独立 5 秒预热与 10 秒计时、1 GiB heap、相同原生持久化安全目标。
本轮 runner 与 Phase A 及最初报告不同，**不能把 128 或 115 ms 到 64 ms 写成优化收益**。

| 指标 | 原始 HyperRaft | 缓存候选 | JRaft |
|---|---:|---:|---:|
| 完成请求 | 54,990 | 60,285 | 75,309 |
| 全程 Mean / P50 / P99，ms | 70.974 / 67.932 / 146.181 | 64.160 / 60.392 / 126.715 | 50.863 / 45.526 / 122.317 |
| P95 / P99.9，ms | 105.788 / 904.218 | 99.852 / 848.138 | 98.555 / 151.670 |
| 六样本 Mean 范围，ms | 68.078–75.223 | 59.460–67.664 | 47.492–54.386 |
| 六样本 Mean CV | 4.54% | 4.49% | 5.29% |
| 样本 TPS 均值 | 896.400 | 982.650 | 1,244.706 |

候选的 TPS 样本均值提高 9.62%，Mean 降低 9.60%；它们来自同一固定在途闭环，
并非两个独立证据。各轮两个样本的 Mean 均值分别为：原版 71.650 / 71.615 /
69.812，候选 61.793 / 65.445 / 65.547 ms。P99 有样本交叉，不能说每次都赢。
这些是样本描述性离散程度，未假定请求独立、未伪造置信区间。

![每阶段对照](phase-b-stages.zh-CN.svg)

![本阶段平均延迟瀑布图](phase-b-waterfall.zh-CN.svg)

瀑布图是**一项缓存改动**造成的观测净差分解，不是分别优化六个阶段的实验结果。
只使用互不重叠的 1、9、12、3、4、5；12 的读取交集另列，不能再次相加。

## 按十二个位置判断哪里好、哪里差、怎样验证更优

完整 Mean/P50/P99 数值已在上图和数据表逐项列出；以下判断针对本轮实测。

| 位置 | 优劣与证据 | 机制判断与下一步 |
|---|---|---|
| 1 准入 | **退步**：Mean +0.803 ms，P99 7.460 → 31.488 ms；仍慢于 JRaft | 当前包含 encode、offer、owner 排队和接纳，不能归因成单个 park。后续记录 storage busy/owner 消费区间，以相同到达率核验是否只是负载增加；不先忙自旋。 |
| 2 接纳到业务 Apply | **改善但仍落后**：68.820 → 60.845 ms，JRaft 49.349 ms | 由第 9 项 +4.494 和第 12 项 −12.469 ms 共同形成；不能把整个父区间叫网络耗时。 |
| 3 业务计算 | Mean 0.007 → 0.011 ms，P99 0.069 → 0.227 ms；绝对 Mean 很小 | 同一账户计算，未改业务算法。小数差异不能证明独立优化空间；保留尾部，固定历史后再看。 |
| 4 状态安装 | **退步**：Mean 0.416 → 0.770 ms，接近 JRaft 0.739 ms | 不可变 receipts/outbox 复制随历史增长。候选完成更多请求，历史规模不等是混杂因素；Phase F 固定工作量/预载历史后验证，不删回执换数字。 |
| 5 观察到完成 | Mean 约 0.310 ms，基本不变，低于 JRaft 0.465 ms | H 轮询 receipt，J 原生 FSM closure；这是适配层完成观察差异，不当作共识架构优势。 |
| 6 存储排队 | Mean 0.158 → 0.133 ms，差约 25 µs | 小量下降，不单独声明稳定收益；需与真实队列深度和等待分布对应，不能当磁盘服务时间。 |
| 7 Leader 持久化 | **退步**：1.560 → 1.914 ms，JRaft 0.586 ms | 缓存未删 force 或改发布顺序。记录批次/force、写入与 force 子区间、轮转，再判断 channel 复用；不把持久化路径耗时全归物理磁盘。 |
| 8 首发到 ACK | **退步**：7.456 → 8.883 ms，P99 22.360 → 40.191 ms | 包括发送、Follower 持久化、回包和 owner 消费；不是纯网络 RTT。Phase C 记录 peer window、存储占用和 ACK 消费，优化不能继续恶化此尾部。 |
| 9 接纳到提交派发 | **最大剩余相对差距**：29.222 ms 对 JRaft 2.788 ms，候选比原版增 4.494 ms | 首发前等待 17.258 → 20.320 ms；local durable 与 ACK 都就绪后的派发均值仅 0.020 ms。优先定位首发门禁，不能把 20 ms 全归单在途窗口，也不能省本地 durable 条件。 |
| 10 commit 排队 | Mean 0.185 → 0.150 ms，小幅下降；J 为 N/A | 包含在第 12 项内；N/A 不是零。这不是当前主要差距，不增加固定等待攒批。 |
| 11 commit 持久化 | Mean 1.382 → 1.464 ms，**没有变快** | 关键收益来自让 committed 读取不再被该长锁拖住，而非删除元数据 I/O。需保留恢复与 force 契约；长 force 风险仍存在。 |
| 12 提交派发到业务 Apply | **主要改善**：44.092 → 31.623 ms，P99 107.041 → 95.516 ms；本轮小于 J 的 46.561 ms | 读取交集 23.404 → 0.067 ms；业务执行交集反增 17.967 → 27.687 ms。残余主要覆盖前序串行业务工作，不能继续称为存储读锁，也不能用 H 的第 12 项较短证明全程已领先。 |

## 缓存机制是否真正生效

Leader 每完成请求恰好一次逻辑 Apply 读取。原版 54,990 次全部出现 nested
Segment.readRange；候选 60,285 次均不出现，经冷读/命中/淘汰 fixture 校验后推断
本场景命中率 100%。这**不代表所有 Group/payload/历史下都命中**。

逻辑读取单次墙钟均值 **0.571731 → 0.002152 ms**；实际 Segment 记录读取
54,990 次 / 3,409,380 字节 → 0 / 0（仅 Leader Apply 调用，不是物理设备 IOPS）。
Leader State 的 ≥1 ms FileLogStorage monitor 总等待 **19,892.004 → 18.012 ms**；
候选仍有 17.419 ms 的缓存 monitor 事件。不能将阈值以下未观测等待当成零。

Apply task 已有合并机制：原版 1,021 个任务、候选 1,241 个任务，分别完成
54,990 / 60,285 条。没有新增每请求任务或每 Group 线程；本阶段也没有实施批量
Apply 预取，当前全命中场景缺少进一步预取的收益证据，冷读场景在 Phase F 验证。

第 12 项的候选分解为：读取交集 0.067、执行交集 27.687、未覆盖 3.869 ms。
其中前序业务计算至安装交集 27.352 ms，是执行交集的子集。它们说明窗口覆盖
哪些工作，并不是 CPU/off-CPU 的互斥采样；缺少采样的部分继续标 UNKNOWN。

## 长尾：保留坏样本，并按证据标注资源

全部 **190 个 >500 ms 请求**（原版 123、候选 67）位于各自样本最后 64 个请求中；
JRaft 本轮没有 >500 ms 请求。这是位置关联，**不是末尾阶段必然导致尖峰的因果证明**。
没有剔除这些请求或单独把“稳态”数字替代主结果。

- 原版样本 1-6：Leader Apply 在 FileLogStorage.entry 的 monitor 等待 669.970 ms，
  相应读跨度 670.023 ms；样本 2-1 同类等待出现 341.324 / 326.558 / 227.639 ms。
  这支持“慢存储操作通过共享监视器放大 Apply 等待”的机制。
- 候选样本 2-5：仍有 FORCE_METADATA 250.312 ms、FORCE_DATA 228.143 ms，
  最慢请求的第 9 项为 884.173 ms。缓存保护了命中 Apply 读取，却没有消除提交前
  对持久化与复制门禁的依赖。
- 候选第 12 项的 31.623 ms 不能标成全部“内存耗时”：它包括排队、前序业务、
  调度及未覆盖区间；force 的墙钟跨度也不是独占的设备服务时间。
- 每样本最大 GC pause：原版 59.874–77.192 ms、候选 58.338–68.649 ms、
  JRaft 7.595–9.992 ms。GC 差异值得查，但不凭总量断言 GC 是上述 800–900 ms
  尾部的唯一原因。设备层队列、宿主调度及 force 内部细分仍待测。

完整慢请求、线程/方法栈、force 时间戳和 GC 分布见证据目录 `tails.json`。

## 保留决定

**保留缓存进入 C–F。** 理由是源码机制、确定性阻塞/故障测试、完整正确性回归、
命中/实际读/monitor 数据与三轮全程 Mean 改善相互支持；单项变更规模有界。
这不是长期所有场景验收，也没有证明达到 JRaft 的全程表现。必须继续验证不同
工作集、冷/热缓存、多 Group、公平性、固定历史和固定到达率；当前最大相对差距
转向第 9 项，且第 1/8 项的退步必须作为后续验收约束。
