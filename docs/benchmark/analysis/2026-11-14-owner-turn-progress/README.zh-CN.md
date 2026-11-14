# 首轮推进记账修正：整体与逐步骤对比

**2 倍目标：NOT_MET**. 同并发 64，H 无阶段探针全程 Mean ≤ J 的一半，且 P99 ≤ J；默认与历史负载分别验收。

[Actions](https://github.com/smartscity/HyperRaft/actions/runs/43551596129) · [证据](evidence.md) · [源码身份](report-source.json) · [验收判定](acceptance.json)

生成 HEAD：`6739eb622fac7f9d0dcf5053389494b4eb43dacb`；实测最终源码：`6739eb622fac7f9d0dcf5053389494b4eb43dacb`；当前生产/构建匹配：`True`。生成时间、实测环境与分析代码差异见源码身份及证据文件。

| 改造阶段 | 源码 |
|---|---|
| H_BEFORE | `def7971754b065af7724c43d8d5b6aa6120ac85b` |
| H_AFTER | `6739eb622fac7f9d0dcf5053389494b4eb43dacb` |

改动前是上一轮最终候选；本次只改首轮进展记账，覆盖外层已完成的存储回执收取与首批接纳。原有 State 优化、轮末复制合批、磁盘自主消费、内存前缀复制和主动结果通知两边均保留，不重复计作本次收益。旧报告保留。

1 Group、3 副本同 JVM，共享 GitHub Actions runner；相同账户业务与真实 Apply 结果；并发 64、每对端 W1、最多 32 条/49,152 bytes。JRaft 1.4.1：applyBatch=32、pipeline=true、sync=true、syncMeta=true、Disruptor=4096。H Aeron，J Bolt/TCP；本机对照不是跨机 RTT 或容量 SLA。27 组持续负载按三轮均衡轮换，另有 12 组独立冷首笔。

**实际技术路径。** JRaft 使用默认 `RocksDBLogStorage`，`sync=true`、`syncMeta=true`，并非靠只写内存取得对比结果。HyperRaft 使用真实 Aeron；本次账户路径显式使用 `AccountCodec`，固定负载的 `AccountPayloadCodec` 包装它，不是 SBE 账户编码。外层发送已实现小帧 `tryClaim` 和大帧有界 direct frame pool；内层 `RaftPeerCodec` 仍在堆上聚合 payload，入站仍复制到 `byte[]`。因此端到端零拷贝、zero allocation 和 zero GC 都尚未成立；whole-JVM 堆分配总量也不能证明某笔请求因 GC 变慢。调用链及证据见[系统性源码评审](../../../engineering/Write-Path-Systemic-Review-2026-11-14.md)。

冷首笔原子诊断已补齐类加载观测：ClassLoad 阈值为 0，并核对实际录制设置及稳定期起点。它只证明被检查类型的加载时机，不证明全部初始化完成。旧报告曾使用 100µs 过滤阈值，冷诊断观察成本不同，不能直接相减归因；无探针全程及持续负载 1～12 的计时边界保持不变。

## 总：无阶段探针全程与资源

每格合并 3×4096 个原始请求重算分位数，不平均 P99。512 条预热使用同 JVM 的独立 fleet，计时 fleet 重建；history 在计时前追加 4096 条。无 Java agent/阶段探针，但物理计数开启。CPU/堆分配包含驱动、三副本和后台线程；直接/native/mmap 分配为 UNKNOWN，不能据此证明 zero GC。

| 负载 | 版本 | Mean / P99 / P99.9 ms | TPS | CPU ms/请求 | 堆分配 KiB/请求 | GC 次数 / ms |
|---|---|---:|---:|---:|---:|---:|
| fixed-default | H_BEFORE: 改动前 | 22.597 / 61.728 / 76.387 | 2637.4 | 0.730 | 19.490 | 6.000 / 136.000 |
| fixed-default | H_AFTER: 首轮推进记账修正 | 21.881 / 61.226 / 69.910 | 2765.9 | 0.695 | 19.151 | 6.000 / 146.000 |
| fixed-default | JRAFT: JRaft 1.4.1 | 12.008 / 29.178 / 37.148 | 4971.1 | 0.393 | 15.771 | 6.000 / 71.000 |

**fixed-default: NOT_MET** — H/J Mean 1.822×; P99 2.098×. 目标: Mean ≤ 6.004 ms; P99 ≤ 29.178 ms.

修正后 − 改动前：Mean -0.716 ms / -3.17%; P99 -0.502 ms / -0.81%. 修正后 − J：Mean +9.872 ms / +82.21%; P99 +32.048 ms / +109.84%.

| 负载 | 版本 | Mean / P99 / P99.9 ms | TPS | CPU ms/请求 | 堆分配 KiB/请求 | GC 次数 / ms |
|---|---|---:|---:|---:|---:|---:|
| fixed-history | H_BEFORE: 改动前 | 14.883 / 26.638 / 31.620 | 4158.1 | 0.461 | 19.240 | 6.000 / 39.000 |
| fixed-history | H_AFTER: 首轮推进记账修正 | 13.062 / 25.139 / 32.034 | 4671.3 | 0.407 | 19.231 | 6.000 / 41.000 |
| fixed-history | JRAFT: JRaft 1.4.1 | 7.927 / 15.990 / 20.492 | 7493.4 | 0.260 | 15.724 | 3.000 / 18.000 |

**fixed-history: NOT_MET** — H/J Mean 1.648×; P99 1.572×. 目标: Mean ≤ 3.964 ms; P99 ≤ 15.990 ms.

修正后 − 改动前：Mean -1.820 ms / -12.23%; P99 -1.499 ms / -5.63%. 修正后 − J：Mean +5.135 ms / +64.77%; P99 +9.148 ms / +57.21%.

<!-- OWNER_TURN_MEASURED_REVIEW_BEGIN -->
### 先看本次真正改变了什么

**接纳提前，首次发送基本没提前。** 第 1 项 Mean 变化 -0.982 ms，9A 多等 0.985 ms；合计 18.085→18.088 ms（+0.002 ms）。先看到的是等待位置移动，不能直接称为发送提速。

![请求开始到首次发送标记](waiting-shift.zh-CN.svg)

各版本内部同一组 6144 条请求：`1=RESERVED−REQUEST.start`，`9A=first SENT−RESERVED`，所以连续区间 Mean 可相加，P99 不可。前后是不同实测请求；J 使用 ACCEPT 分界。此图不是无探针全程或因果占比。

| 诊断位置 | H 修正后 Mean/P99 ms | J Mean/P99 ms | 当前判断 |
|---|---:|---:|---|
| 9A | 11.400 / 39.895 | 2.667 / 9.725 | 发前等待优先定位 |
| 5 | 9.325 / 85.693 | 0.139 / 3.657 | 结果交付仍有大差额 |
| 12 | 14.629 / 61.387 | 16.281 / 78.776 | 本项 Mean/P99 已低于 J |

第 5 项先看通知→决定 N3 7.063 ms、清理入队完成→派发 N5 1.547 ms。本收条七个清理操作仅 0.068 ms，进度可见→通知 N2 0.051 ms；不能笼统说清理慢。N3 尚有 5.584 ms 未被已观测工作解释，应关联通知发布、结果分区取走及决定开始，不能当作已证实的纯调度时间。

8.5 为 6.720 ms，包含 ACK 回程、入队和消费，不是纯网络 RTT；按同一首 ACK 身份拆实际收到→入队→取走。第 12 项当前有优势，但未改 State/持久化算法，不能归成它们的独立收益，更不能放松持久化。

| 无探针负载 | H/J CPU ms/请求 | H/J 平均逻辑 CPU 占用 | H 堆分配 KiB/请求，前→后 | H GC 累计收集时间 ms，前→后 |
|---|---:|---:|---:|---:|
| fixed-default | 0.695/0.393 | 1.914/1.940 | 19.490→19.151 | 136.000→146.000 |
| fixed-history | 0.407/0.260 | 1.888/1.932 | 19.240→19.231 | 39.000→41.000 |

两引擎接近 runner 的 2 个逻辑 CPU 供给，H 每请求 CPU 更多：支持额外 CPU 工作/竞争值得优先查，但不证明具体热点或独占根因。平均逻辑 CPU 占用=Σ进程CPU时间/Σ资源窗口时间；不是把墙钟排队算成 CPU。GC 累计收集时间不是 STW 暂停；这些总量不能证明已减少 GC 尾延迟。

fixed-default：Mean 改善 2/3、P99 改善 3/3; fixed-history：Mean 改善 3/3、P99 改善 2/3. 共享主机三轮只支持本轮样本结论；两倍目标仍为 NOT_MET，不把诊断变化换算为无探针收益。

[阶段](pooled-stages.json) · [路径](pipeline-paths.json) · [通知分区](pooled-delivery.json) · [工作分区](delivery-wait-detail.json) · [全程/资源](pooled-fixed.json) · [逐轮](stage-increments.json) · [验收](acceptance.json)

<!-- OWNER_TURN_MEASURED_REVIEW_END -->

### 收益与采用边界

**fixed-default: 本轮全程改善条件 = PASS**. 要求 Mean 下降且 P99 不升；这与对 J 的两倍目标是两个判定。

CPU 0.730→0.695 ms/请求; 堆分配 19.490→19.151 KiB/请求.

**fixed-history: 本轮全程改善条件 = PASS**. 要求 Mean 下降且 P99 不升；这与对 J 的两倍目标是两个判定。

CPU 0.461→0.407 ms/请求; 堆分配 19.240→19.231 KiB/请求.

CI 通过不能代替性能采用。只有两个负载同时满足上述全程条件，才能称本轮在这些样本上改善；局部步骤下降、少分配或少发消息都不够。三次轮换是描述性比较，不证明统计显著或所有硬件都更快。

## 总：核心资源位置的左右对照

![核心资源位置耗时](overview.zh-CN.svg)

上述图来自每个版本 3 × 2048 条诊断请求。每项标出自己的 Mean/P99，不能相加分位数。1～5 是全程的顺序分区，等价路径仍为 1→9→12→3→4→5；2 = 9 + 12；9 包含 8 并与 6/7 重叠。12 只计 10/11 在请求等待内的部分：若 Apply 早于持久化完成标记，完整 11 的尾部会延伸到 12 之后；晚到标记单列，不能算成请求还在等待。完整 10/11 与父 12 的原始计时都保留。最终版融合存储命令时，7 与 11 也可能覆盖同一物理工作，禁止把它们相加当磁盘总耗时。J 的 10/11 是结构性 N/A，不是零。🧵=线程交接/排队，💾=持久化，🌐=传输及对端，🧠=内存，🧮=计算；JVM 尖峰需要具体同线程停顿证据，图标不是归因证明。

```mermaid
flowchart LR
  subgraph H[HyperRaft]
    direction TB
    H1["1. 🧵 接纳与排队<br/>6.688 ms Mean / 42.006 ms P99"]
    H3["3. 🧮 业务计算<br/>0.085 ms Mean / 1.365 ms P99"]
    H4["4. 🧠 安装状态<br/>0.068 ms Mean / 1.238 ms P99"]
    H5["5. 🧵 返回业务结果<br/>9.325 ms Mean / 85.693 ms P99"]
    H6["6. 🧵 日志存储排队<br/>3.383 ms Mean / 15.723 ms P99"]
    H7["7. 💾 日志持久化<br/>2.641 ms Mean / 9.092 ms P99"]
    H8["8. 🌐 对端排队、落盘与 ACK<br/>14.203 ms Mean / 36.844 ms P99"]
    H9["9. 🧵 发送与持久化多数派<br/>26.281 ms Mean / 72.913 ms P99"]
    H10["10. 🧵 提交存储排队<br/>1.134 ms Mean / 5.805 ms P99"]
    H11["11. 💾 提交持久化<br/>1.385 ms Mean / 5.430 ms P99<br/>完整11；晚标记尾部可超出12"]
    H12["12. 🧵 提交派发至业务开始<br/>14.629 ms Mean / 61.387 ms P99"]
    H1 --> H9 --> H12 --> H3 --> H4 --> H5
    H9 -. "包含" .-> H8
    H9 -. "重叠" .-> H6 --> H7
    H12 -. "仅请求等待内的部分" .-> H10 --> H11
    H7 -. "融合任务可重叠；不可相加" .-> H11
  end
  subgraph J[JRaft]
    direction TB
    J1["1. 🧵 接纳与排队<br/>0.968 ms Mean / 6.961 ms P99"]
    J3["3. 🧮 业务计算<br/>0.106 ms Mean / 2.660 ms P99"]
    J4["4. 🧠 安装状态<br/>0.077 ms Mean / 2.261 ms P99"]
    J5["5. 🧵 返回业务结果<br/>0.139 ms Mean / 3.657 ms P99"]
    J6["6. 🧵 日志存储排队<br/>1.002 ms Mean / 10.962 ms P99"]
    J7["7. 💾 日志持久化<br/>1.471 ms Mean / 9.790 ms P99"]
    J8["8. 🌐 对端排队、落盘与 ACK<br/>10.869 ms Mean / 31.221 ms P99"]
    J9["9. 🧵 发送与持久化多数派<br/>13.616 ms Mean / 39.168 ms P99"]
    J10["10. 🧵 提交存储排队<br/>N/A"]
    J11["11. 💾 提交持久化<br/>N/A"]
    J12["12. 🧵 提交派发至业务开始<br/>16.281 ms Mean / 78.776 ms P99"]
    J1 --> J9 --> J12 --> J3 --> J4 --> J5
    J9 -. "包含" .-> J8
    J9 -. "重叠" .-> J6 --> J7
  end
  H ~~~ J
```

[Mermaid 源码](flow.zh-CN.mmd)

诊断全程（含观察成本）：

| 版本 | Mean/P99 ms |
|---|---:|
| H_BEFORE | 62.779 / 198.979 |
| H_AFTER | 57.076 / 183.799 |
| JRAFT | 31.187 / 112.252 |

诊断步骤不能与无阶段探针全程直接相减；最小叶子仅代表最小已观察操作，并非CPU指令级原子。墙钟含内部调用、排队、观察和暂停。

## 独立改动的逐轮收益与退步

| 负载 | 轮次 | Mean 差额 ms | P99 差额 ms |
|---|---:|---:|---:|
| fixed-default | 1 | +1.401 | -2.912 |
| fixed-default | 2 | -0.670 | -9.157 |
| fixed-default | 3 | -2.879 | -1.561 |

Mean 改善 2/3、退步 1/3；P99 改善 3/3、退步 0/3。

| 负载 | 轮次 | Mean 差额 ms | P99 差额 ms |
|---|---:|---:|---:|
| fixed-history | 1 | -1.340 | +2.404 |
| fixed-history | 2 | -0.128 | -0.203 |
| fixed-history | 3 | -3.994 | -5.153 |

Mean 改善 3/3、退步 0/3；P99 改善 2/3、退步 1/3。

负数表示改善；同一轮次不是同时运行。唯一生产变量是首轮进展记账；没有扩大窗口、批次、线程池或调度预算。不能把之前的多项改造收益归给本次修正，也不能把不同 runner 的旧报告相减当作因果。

### 实际工作量：批次、强制持久化与复制消息

| 负载 | 版本 | Leader 日志批次 | Leader 条目/批 | 三副本数据 force | 元数据 force | 复制消息 |
|---|---|---:|---:|---:|---:|---:|
| fixed-default | H_BEFORE | 1528.000 | 8.042 | 2569.000 | 2961.000 | 2128.000 |
| fixed-default | H_AFTER | 1342.000 | 9.156 | 2353.000 | 2738.000 | 2082.000 |
| fixed-default | JRAFT | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN |
| fixed-history | H_BEFORE | 1318.000 | 9.323 | 2338.000 | 2702.000 | 2096.000 |
| fixed-history | H_AFTER | 1232.000 | 9.974 | 2252.000 | 2590.000 | 2088.000 |
| fixed-history | JRAFT | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN | UNKNOWN |

三副本抓取不是同一瞬间，尾部可能在抓取后才完成；每请求分摊不是逐请求归因。复制消息含请求、ACK 与心跳，不等于网络包；日志批次数不等于 fsync 次数。J 同口径物理计数缺失为 UNKNOWN。实际更多/更少工作必须和全程、P99、CPU 一起判断。

[Physical counters](physical-counters.json)

## 源码机制：两边如何推进

```mermaid
flowchart LR
  subgraph H["HyperRaft"]
    direction TB
    H1["🧵 队列取出首批并预留索引"]
    H2["🧠 本轮已做回执/接纳工作 → 纳入继续判断"]
    H3["🧵 容量/控制屏障/4轮与时间上限仍生效"]
    H4["🌐💾 轮末准备发送；每对端W1；持久化投票"]
    H5["💾 本地持久化+多数派 → 提交位置持久化"]
    H6["🧮🧵 顺序Apply → 主动通知真实结果"]
    H1 --> H2 --> H3 --> H4 --> H5 --> H6
  end
  subgraph J["JRaft 1.4.1"]
    direction TB
    J1["🧵 Apply消费者攒批 → 日志管理器"]
    J2["🧠 内存前缀供复制；磁盘消费者独立推进"]
    J3["🌐💾 持久化多数派 → FSM通知"]
    J4["🧮 顺序Apply → 本次适配器完成Future"]
    J1 --> J2 --> J3 --> J4
  end
  H ~~~ J
```

[Mermaid](mechanism.zh-CN.mmd)

这张图不为未测内部箭头编造耗时；数值在资源图和步骤表中。修正未扩大预算，也未改变提交、Apply、任期或持久化条件。

## 分：1～12 逐项说明

### 1. 准入等待

| 改动前 Mean/P99 ms | 修正后 Mean/P99 ms | J Mean/P99 ms | 修正后 − J Mean | 修正后 − 改动前 Mean |
|---:|---:|---:|---:|---:|
| 7.670 / 45.344 | 6.688 / 42.006 | 0.968 / 6.961 | +5.719 ms / +590.61% | -0.982 ms / -12.80% |

**请求在等什么。** 请求从调用方进入有界队列，再等协议线程取走这一批、检查请求并预留日志索引。

**源码确认的机制。** H 的磁盘消费者已独立推进，接纳不必等上一批落盘；请求仍要等唯一协议线程处理到它。该线程同时处理 ACK、存储回执和控制消息。改动前，空闲入口接纳首批后进入内层循环，内层却没有把刚才的接纳计入本轮工作；若没有 ACK/回执，它可能直接结束，即使队列里还有请求且容量允许。外层收取存储回执也有同一记账遗漏；本次把这些已完成工作统一带入继续推进判断，不扩大轮数或时间预算。J 的接纳消费者、复制器与磁盘消费者分别推进。J 的第 1 项在日志管理器入口结束，H 在预留索引后结束，全部差额不能归给这个缺陷。

**本次定位（Mean/P99）。** 入队→整批取出: 6.078 / 38.341 → 5.156 / 34.465 ms. 取出→索引预留: 0.943 / 6.977 → 0.928 / 8.405 ms.

这些是同一父项的分区或明确标记的重复视图。没有逐请求因果证据时，不能从均值变化认定某个条件独占造成跨引擎差额；分位数不相加。

**证据边界。** 计时差额已测得；源码机制不等于独占归因。线程未执行、方法墙钟和 GC 总量都不能单独证明抢锁、CPU 或 JVM 暂停原因。

**下一步。** 用真实入口测试区分空闲首批、忙碌入口、ACK 推进及边界退出；实测再看 1.3v2 队列驻留是否下降。若仍高，沿同一请求关联协议线程的 ACK/回执/控制工作与运行空隙；不能仅把所有时间叫线程调度。

**已尝试及排除范围。** 本轮只修外层已完成回执收取/首批接纳的进展记账，直接检验有界继续推进能否改善 1/9；6/12 等变化可能来自接纳、复制和存储到达节奏，不代表改了它们的算法。其他网络、存储、State 改造的本轮独立验证为 NOT RUN；不能把未验证方案称为已排除。

修正后 − 改动前 P99：-3.338 ms / -7.36%.

[源码/计时归属](https://github.com/smartscity/HyperRaft/blob/6739eb622fac7f9d0dcf5053389494b4eb43dacb/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java) · [raw](pooled-stages.json) · `admission`

### 2. 接纳至 Apply（9+12）

| 改动前 Mean/P99 ms | 修正后 Mean/P99 ms | J Mean/P99 ms | 修正后 − J Mean | 修正后 − 改动前 Mean |
|---:|---:|---:|---:|---:|
| 44.847 / 145.450 | 40.910 / 119.984 | 29.897 / 105.375 | +11.014 ms / +36.84% | -3.937 ms / -8.78% |

**请求在等什么。** 日志已经接纳，业务还没开始；请求在等复制、持久化以及业务执行线程接手。

**源码确认的机制。** 这不是单独干活的步骤，而是从接纳到 Apply 的总等待；它恰好被第 9 和第 12 项分开。

**证据边界。** 计时差额已测得；源码机制不等于独占归因。线程未执行、方法墙钟和 GC 总量都不能单独证明抢锁、CPU 或 JVM 暂停原因。

**下一步。** 优先解决 9 与 12 中最大的独占分区，避免把等待移到另一项后宣称提速。

**已尝试及排除范围。** 本轮只修外层已完成回执收取/首批接纳的进展记账，直接检验有界继续推进能否改善 1/9；6/12 等变化可能来自接纳、复制和存储到达节奏，不代表改了它们的算法。其他网络、存储、State 改造的本轮独立验证为 NOT RUN；不能把未验证方案称为已排除。

修正后 − 改动前 P99：-25.466 ms / -17.51%.

[源码/计时归属](https://github.com/smartscity/HyperRaft/blob/6739eb622fac7f9d0dcf5053389494b4eb43dacb/scripts/benchmark/normal_stage_analysis.py) · [raw](pooled-stages.json) · `consensus_apply`

### 3. 业务计算

| 改动前 Mean/P99 ms | 修正后 Mean/P99 ms | J Mean/P99 ms | 修正后 − J Mean | 修正后 − 改动前 Mean |
|---:|---:|---:|---:|---:|
| 0.085 / 1.449 | 0.085 / 1.365 | 0.106 / 2.660 | -0.021 ms / -19.39% | -0.000 ms / -0.01% |

**请求在等什么。** 状态机线程正在执行这笔账户业务的计算。

**源码确认的机制。** 两边执行同一账户算法；墙钟差额没有独立区分 CPU、缓存、JIT、分配和暂停。

**证据边界。** 计时差额已测得；源码机制不等于独占归因。线程未执行、方法墙钟和 GC 总量都不能单独证明抢锁、CPU 或 JVM 暂停原因。

**下一步。** 先用完整调用 CPU/分配与 JIT 证据定位，再考虑业务数据结构；普通写入仍在提交后计算。

**已尝试及排除范围。** 本轮只修外层已完成回执收取/首批接纳的进展记账，直接检验有界继续推进能否改善 1/9；6/12 等变化可能来自接纳、复制和存储到达节奏，不代表改了它们的算法。其他网络、存储、State 改造的本轮独立验证为 NOT RUN；不能把未验证方案称为已排除。

修正后 − 改动前 P99：-0.084 ms / -5.80%.

[源码/计时归属](https://github.com/smartscity/HyperRaft/blob/6739eb622fac7f9d0dcf5053389494b4eb43dacb/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountComputation.java) · [raw](pooled-stages.json) · `compute`

### 4. 状态安装

| 改动前 Mean/P99 ms | 修正后 Mean/P99 ms | J Mean/P99 ms | 修正后 − J Mean | 修正后 − 改动前 Mean |
|---:|---:|---:|---:|---:|
| 0.060 / 1.139 | 0.068 / 1.238 | 0.077 / 2.261 | -0.009 ms / -11.94% | +0.007 ms / +12.27% |

**请求在等什么。** 计算已经完成，状态机正在把结果安装为新的内存业务状态。

**源码确认的机制。** 两边安装相同业务状态。短方法里出现长尾不等于业务变复杂，需要同线程与具体分配证据。

**证据边界。** 计时差额已测得；源码机制不等于独占归因。线程未执行、方法墙钟和 GC 总量都不能单独证明抢锁、CPU 或 JVM 暂停原因。

**下一步。** 只在发现重复复制或分配时更改状态结构；同时验证快照一致性和历史大小。

**已尝试及排除范围。** 本轮只修外层已完成回执收取/首批接纳的进展记账，直接检验有界继续推进能否改善 1/9；6/12 等变化可能来自接纳、复制和存储到达节奏，不代表改了它们的算法。其他网络、存储、State 改造的本轮独立验证为 NOT RUN；不能把未验证方案称为已排除。

修正后 − 改动前 P99：+0.099 ms / +8.71%.

[源码/计时归属](https://github.com/smartscity/HyperRaft/blob/6739eb622fac7f9d0dcf5053389494b4eb43dacb/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountStateMachine.java) · [raw](pooled-stages.json) · `install`

### 5. 结果交付

| 改动前 Mean/P99 ms | 修正后 Mean/P99 ms | J Mean/P99 ms | 修正后 − J Mean | 修正后 − 改动前 Mean |
|---:|---:|---:|---:|---:|
| 10.116 / 89.990 | 9.325 / 85.693 | 0.139 / 3.657 | +9.186 ms / +6608.57% | -0.791 ms / -7.82% |

**请求在等什么。** 业务已经 Apply 完成，但调用方还没收到结果；这里等通知、收条清理和结果派发。

**源码确认的机制。** 两边都返回真实计算结果。H 在 Apply 后通知结果分区，再做收条清理与派发；J 在 FSM 回调里完成 Future。H 多了有意隔离业务回调的线程交接，已不轮询提交/Apply。

**证据边界。** 计时差额已测得；源码机制不等于独占归因。线程未执行、方法墙钟和 GC 总量都不能单独证明抢锁、CPU 或 JVM 暂停原因。

**下一步。** 用冷首笔 5.1～5.6 区分通知、等待消费、清理和派发。只优化最大的独占段，保留超时、失败和任期检查。

**已尝试及排除范围。** 本轮只修外层已完成回执收取/首批接纳的进展记账，直接检验有界继续推进能否改善 1/9；6/12 等变化可能来自接纳、复制和存储到达节奏，不代表改了它们的算法。其他网络、存储、State 改造的本轮独立验证为 NOT RUN；不能把未验证方案称为已排除。

修正后 − 改动前 P99：-4.297 ms / -4.78%.

[源码/计时归属](https://github.com/smartscity/HyperRaft/blob/6739eb622fac7f9d0dcf5053389494b4eb43dacb/hyperraft-server/src/main/java/io/hyperraft/server/write/WriteResultStripe.java) · [raw](pooled-stages.json) · `delivery`

### 6. 存储任务排队

| 改动前 Mean/P99 ms | 修正后 Mean/P99 ms | J Mean/P99 ms | 修正后 − J Mean | 修正后 − 改动前 Mean |
|---:|---:|---:|---:|---:|
| 3.651 / 15.029 | 3.383 / 15.723 | 1.002 / 10.962 | +2.382 ms / +237.80% | -0.268 ms / -7.34% |

**请求在等什么。** 日志已经接纳，但存储线程还没开始这批写入；这里等存储任务准备和队列里的前序工作。

**源码确认的机制。** 请求已经分配索引，但自己的日志任务仍未开始。H 的存储队列还要执行排在前面的日志与提交任务；每个副本内按顺序消费。磁盘消费者自主推进不等于磁盘能同时完成所有队列任务。首轮继续接纳可能让更多请求提前进入这里，使第 1 项下降、第 6 项上升；只有全程同时改善，才是少等待而非换了排队位置。J 也有落盘队列，但没有 H 这条独立提交位置持久化任务。

**证据边界。** 计时差额已测得；源码机制不等于独占归因。线程未执行、方法墙钟和 GC 总量都不能单独证明抢锁、CPU 或 JVM 暂停原因。

**下一步。** 把日志任务入队、前序 APPEND/COMMIT 身份、实际开始和 force 关联，判断是否只是从 1 转移到 6。只在相邻任务兼容时合批，保留任期/快照/失败回执屏障；验收同时看全程和低负载尾部。

**已尝试及排除范围。** 本轮只修外层已完成回执收取/首批接纳的进展记账，直接检验有界继续推进能否改善 1/9；6/12 等变化可能来自接纳、复制和存储到达节奏，不代表改了它们的算法。其他网络、存储、State 改造的本轮独立验证为 NOT RUN；不能把未验证方案称为已排除。

修正后 − 改动前 P99：+0.694 ms / +4.62%.

[源码/计时归属](https://github.com/smartscity/HyperRaft/blob/6739eb622fac7f9d0dcf5053389494b4eb43dacb/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/OrderedStorageQueue.java) · [raw](pooled-stages.json) · `storage_queue`

### 7. Leader 日志持久化

| 改动前 Mean/P99 ms | 修正后 Mean/P99 ms | J Mean/P99 ms | 修正后 − J Mean | 修正后 − 改动前 Mean |
|---:|---:|---:|---:|---:|
| 3.196 / 8.666 | 2.641 / 9.092 | 1.471 / 9.790 | +1.170 ms / +79.49% | -0.555 ms / -17.36% |

**请求在等什么。** 存储线程正在写这一批日志，并把恢复所需的信息强制持久化。

**源码确认的机制。** H 先同步日志数据，再发布可恢复的元数据；J 同步 RocksDB WriteBatch。零拷贝或换传输不能消除 force。已有兼容融合只共享可共享的元数据发布，不允许业务在持久化前成功。

**证据边界。** 计时差额已测得；源码机制不等于独占归因。线程未执行、方法墙钟和 GC 总量都不能单独证明抢锁、CPU 或 JVM 暂停原因。

**下一步。** 对照每批数据/元数据 force 次数与恢复门禁，不能用关闭同步换数字。

**已尝试及排除范围。** 本轮只修外层已完成回执收取/首批接纳的进展记账，直接检验有界继续推进能否改善 1/9；6/12 等变化可能来自接纳、复制和存储到达节奏，不代表改了它们的算法。其他网络、存储、State 改造的本轮独立验证为 NOT RUN；不能把未验证方案称为已排除。

修正后 − 改动前 P99：+0.425 ms / +4.91%.

[源码/计时归属](https://github.com/smartscity/HyperRaft/blob/6739eb622fac7f9d0dcf5053389494b4eb43dacb/hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java) · [raw](pooled-stages.json) · `storage_io`

### 8. 首次发送至 ACK

| 改动前 Mean/P99 ms | 修正后 Mean/P99 ms | J Mean/P99 ms | 修正后 − J Mean | 修正后 − 改动前 Mean |
|---:|---:|---:|---:|---:|
| 15.834 / 36.771 | 14.203 / 36.844 | 10.869 / 31.221 | +3.334 ms / +30.67% | -1.631 ms / -10.30% |

**请求在等什么。** Leader 已经首次发送，正在等对端接收、落盘、返回 ACK，并处理这个 ACK。

**源码确认的机制。** 这段包括发送、Follower 收取/排队/落盘、ACK 回程和 Leader 消费，不能当作纯网络 RTT。两边都等待持久化投票。W1 是每个对端各一个在途窗口，前批 ACK 必须处理后才能继续使用该窗口。轮末组批已在改动前存在，本次没有新增传输、零拷贝或窗口策略；接纳节奏可能间接改变实际发送批次。首 ACK 的身份缺失时，父项保留完整样本，子项只能标 UNKNOWN，不能拿全部 Follower 的均值填空。

**证据边界。** 计时差额已测得；源码机制不等于独占归因。线程未执行、方法墙钟和 GC 总量都不能单独证明抢锁、CPU 或 JVM 暂停原因。

**下一步。** 先按首 ACK 路径分解，再改占比最大的对端排队、落盘或 ACK 消费；缺少身份时保留 UNKNOWN。

**已尝试及排除范围。** 本轮只修外层已完成回执收取/首批接纳的进展记账，直接检验有界继续推进能否改善 1/9；6/12 等变化可能来自接纳、复制和存储到达节奏，不代表改了它们的算法。其他网络、存储、State 改造的本轮独立验证为 NOT RUN；不能把未验证方案称为已排除。

修正后 − 改动前 P99：+0.073 ms / +0.20%.

[源码/计时归属](https://github.com/smartscity/HyperRaft/blob/6739eb622fac7f9d0dcf5053389494b4eb43dacb/scripts/benchmark/normal_path_breakdown.py) · [raw](pooled-stages.json) · `replication`

### 9. 接纳至提交派发

| 改动前 Mean/P99 ms | 修正后 Mean/P99 ms | J Mean/P99 ms | 修正后 − J Mean | 修正后 − 改动前 Mean |
|---:|---:|---:|---:|---:|
| 26.893 / 56.934 | 26.281 / 72.913 | 13.616 / 39.168 | +12.665 ms / +93.01% | -0.612 ms / -2.27% |

**请求在等什么。** 请求已接纳；先等首次发送，再等持久化多数派，最后等提交任务被派发。

**源码确认的机制。** 先看 9A 接纳到首次发送、9B 首次发送到首份成功 ACK、9C 首 ACK 到提交派发。首份 ACK 不一定已经满足多数派或本地持久化，因此 9C 不是纯派发开销。首轮修正让已有接纳工作不会被误当作本轮无进展；它不保证多接纳一批、不保证发出更大批次，也不绕过 W1。H 与 J 都可用已接纳内存日志复制；H 仍要求 Leader 本地持久化加多数派，J 三副本中两个持久化 Follower 可组成多数派。本次保持该差异。

**本次定位（Mean/P99）。** 9A: H_BEFORE 10.415 / 32.874 / H_AFTER 11.400 / 39.895 / JRAFT 2.667 / 9.725 ms. 9B = 8: H_BEFORE 15.834 / 36.771 / H_AFTER 14.203 / 36.844 / JRAFT 10.869 / 31.221 ms. 9C: H_BEFORE 0.643 / 4.982 / H_AFTER 0.678 / 6.429 / JRAFT 0.081 / 2.087 ms.

这些是同一父项的分区或明确标记的重复视图。没有逐请求因果证据时，不能从均值变化认定某个条件独占造成跨引擎差额；分位数不相加。

**证据边界。** 计时差额已测得；源码机制不等于独占归因。线程未执行、方法墙钟和 GC 总量都不能单独证明抢锁、CPU 或 JVM 暂停原因。

**下一步。** 9A 按同一批次对齐已接纳、可发送、窗口释放、组包和实际发送。先验证修正是否真的让第二批更早接纳，再判断发送是否更早；满 32 条的 RPC 不能变成 64 条。9B 查首 ACK 路径，9C 找最后满足的本地持久化/投票/提交容量条件；不删除安全条件换数字。

**已尝试及排除范围。** 本轮只修外层已完成回执收取/首批接纳的进展记账，直接检验有界继续推进能否改善 1/9；6/12 等变化可能来自接纳、复制和存储到达节奏，不代表改了它们的算法。其他网络、存储、State 改造的本轮独立验证为 NOT RUN；不能把未验证方案称为已排除。

修正后 − 改动前 P99：+15.979 ms / +28.07%.

[源码/计时归属](https://github.com/smartscity/HyperRaft/blob/6739eb622fac7f9d0dcf5053389494b4eb43dacb/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java) · [raw](pooled-stages.json) · `commit_ready`

### 10. commit 任务排队

| 改动前 Mean/P99 ms | 修正后 Mean/P99 ms | J Mean/P99 ms | 修正后 − J Mean | 修正后 − 改动前 Mean |
|---:|---:|---:|---:|---:|
| 1.251 / 6.021 | 1.134 / 5.805 | N/A | N/A | -0.117 ms / -9.33% |

**请求在等什么。** H 的提交任务已经派发，正在排队等存储线程开始执行；J 没有同口径的独立任务。

**源码确认的机制。** H 把提交进度持久化，必须排在所依赖的日志之后；J 普通路径没有对应的独立提交位置写盘任务。H 队列里的等待是真实工作依赖及消费者调度，不是 J 漏测。

**证据边界。** 计时差额已测得；源码机制不等于独占归因。线程未执行、方法墙钟和 GC 总量都不能单独证明抢锁、CPU 或 JVM 暂停原因。

**下一步。** 关联提交任务前面的日志任务，判断提前接纳是否增加这里的排队；只合并相邻兼容任务，保留空闲独立 flush 和任务失败回执。

**已尝试及排除范围。** 本轮只修外层已完成回执收取/首批接纳的进展记账，直接检验有界继续推进能否改善 1/9；6/12 等变化可能来自接纳、复制和存储到达节奏，不代表改了它们的算法。其他网络、存储、State 改造的本轮独立验证为 NOT RUN；不能把未验证方案称为已排除。

修正后 − 改动前 P99：-0.216 ms / -3.60%.

[源码/计时归属](https://github.com/smartscity/HyperRaft/blob/6739eb622fac7f9d0dcf5053389494b4eb43dacb/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/CommitProgress.java) · [raw](pooled-stages.json) · `commit_queue`

### 11. commit 元数据持久化

| 改动前 Mean/P99 ms | 修正后 Mean/P99 ms | J Mean/P99 ms | 修正后 − J Mean | 修正后 − 改动前 Mean |
|---:|---:|---:|---:|---:|
| 1.681 / 7.562 | 1.385 / 5.430 | N/A | N/A | -0.295 ms / -17.57% |

**请求在等什么。** H 的存储线程正在执行提交任务，把已提交位置变成崩溃后可恢复的信息；J 没有这个独立步骤。

**源码确认的机制。** H 在已提交位置可恢复后才允许 Apply，J 无此独立任务。这里还包括存储线程的任期与本地位置校验；任期查询查的是内存索引，不是额外读盘，所以 11 并非纯磁盘服务时间。兼容融合可能让提交同步与后续 APPEND 共用元数据发布，11 仍是该提交的服务区间，可与 7 重叠。

**证据边界。** 计时差额已测得；源码机制不等于独占归因。线程未执行、方法墙钟和 GC 总量都不能单独证明抢锁、CPU 或 JVM 暂停原因。

**下一步。** 按实际命令统计共享发布与独立发布，分别验证日志数据先 force、提交再发布，以及失败时所有请求的回执。

**已尝试及排除范围。** 本轮只修外层已完成回执收取/首批接纳的进展记账，直接检验有界继续推进能否改善 1/9；6/12 等变化可能来自接纳、复制和存储到达节奏，不代表改了它们的算法。其他网络、存储、State 改造的本轮独立验证为 NOT RUN；不能把未验证方案称为已排除。

修正后 − 改动前 P99：-2.132 ms / -28.19%.

[源码/计时归属](https://github.com/smartscity/HyperRaft/blob/6739eb622fac7f9d0dcf5053389494b4eb43dacb/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/StorageWrite.java) · [raw](pooled-stages.json) · `commit_io`

### 12. 提交派发至 Apply

| 改动前 Mean/P99 ms | 修正后 Mean/P99 ms | J Mean/P99 ms | 修正后 − J Mean | 修正后 − 改动前 Mean |
|---:|---:|---:|---:|---:|
| 17.955 / 109.247 | 14.629 / 61.387 | 16.281 / 78.776 | -1.651 ms / -10.14% | -3.325 ms / -18.52% |

**请求在等什么。** 提交已派发，但业务还没开始；H 等提交持久化和状态机线程接手，J 等 FSM 执行到这笔请求。

**源码确认的机制。** H 已派发提交，但业务还没开始：可能等前面的存储任务、提交信息持久化，或顺序状态机处理到本条。J 等 FSM 通知和前序业务，没有 H 的独立提交位置写盘任务。已在运行的 State 能先于协议线程收取回执看见已强制持久化进度，所以回执不是每笔请求的必等条件。先看 12.1～12.4 的实际顺序，再判断剩余时间；本次未改 State 或持久化算法，变化可能来自上游到达节奏。

**本次定位（Mean/P99）。** 12.1: 1.251 / 6.021 → 1.134 / 5.805 ms. 12.2: 1.681 / 7.562 → 1.385 / 5.430 ms. 12.3: 4.703 / 40.442 → 4.383 / 30.064 ms. 12.4: 10.319 / 87.392 → 7.726 / 41.721 ms.

这些是同一父项的分区或明确标记的重复视图。没有逐请求因果证据时，不能从均值变化认定某个条件独占造成跨引擎差额；分位数不相加。

**证据边界。** 计时差额已测得；源码机制不等于独占归因。线程未执行、方法墙钟和 GC 总量都不能单独证明抢锁、CPU 或 JVM 暂停原因。

**下一步。** 分别看 12.1～12.4。减少落盘后协议线程收取回执或 State 等待时，不能让 Apply 读到未强制持久化的提交位置。

**已尝试及排除范围。** 本轮只修外层已完成回执收取/首批接纳的进展记账，直接检验有界继续推进能否改善 1/9；6/12 等变化可能来自接纳、复制和存储到达节奏，不代表改了它们的算法。其他网络、存储、State 改造的本轮独立验证为 NOT RUN；不能把未验证方案称为已排除。

修正后 − 改动前 P99：-47.860 ms / -43.81%.

[源码/计时归属](https://github.com/smartscity/HyperRaft/blob/6739eb622fac7f9d0dcf5053389494b4eb43dacb/hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/StateStripe.java) · [raw](pooled-stages.json) · `apply_dispatch`

## 子步骤：把等待拆到可判断的位置

准入 schema 2 在一整批已取出时先记共同时间，再逐条发原有标记。原 1～12 和旧 1.3/1.4 均保留。新版 1.1+1.2+1.3v2+1.4v2 与旧版四段各自等于第 1 项；不要把两种视图相加。观察偏移是记时边界差异，不能直接当成生产可节省时间。入队标记在 offer 方法开始时记录，共同出队在 drain 返回之后，因此 1.3v2 也包含入队/取出操作、观察成本和线程停顿，不是纯排队。J 无这组 H 专用标记，细项为 UNKNOWN。

### 第 1 项：修正后与旧边界并列

| 子区间 | H 旧版 Mean / P99 ms | H 最终版 Mean / P99 ms | J Mean / P99 ms |
|---|---:|---:|---:|
| 1.1 驱动→运行时入口 🧵 | 0.569 / 9.387 | 0.522 / 6.613 | UNKNOWN |
| 1.2 入口→入队观察 🧠 | 0.080 / 1.869 | 0.082 / 1.486 | UNKNOWN |
| 1.3v2 入队→整批共同出队 🧵 | 6.078 / 38.341 | 5.156 / 34.465 | UNKNOWN |
| 1.4v2 整批出队→预留索引 🧠 | 0.943 / 6.977 | 0.928 / 8.405 | UNKNOWN |
| 1.3旧 入队→逐条出队标记（另一视图） | 6.339 / 39.359 | 5.415 / 35.134 | UNKNOWN |
| 1.4旧 逐条出队标记→预留（另一视图） | 0.682 / 5.069 | 0.669 / 6.292 | UNKNOWN |
| 观察偏移：共同出队→逐条标记（不可重复相加） | 0.261 / 3.259 | 0.259 / 4.015 | UNKNOWN |

### 实际日志批大小：检查是不是小批次增加了工作

下面按 Leader DURABLE 的真实批次计数，覆盖每个版本全部 6144 条诊断请求。批次数不等于 fsync 次数，不能把这个表和无 agent 物理指标混算；J 没有同口径批次标记，保留 UNKNOWN。

| 版本 | 条目数 | 已持久化日志批次 | 平均条目/批 |
|---|---:|---:|---:|
| H_BEFORE | 6144 | 676 | 9.089 |
| H_AFTER | 6144 | 703 | 8.740 |
| JRAFT | UNKNOWN | UNKNOWN | UNKNOWN |

### 第 12 项：等提交、等落盘、等收取、等 State

| 子区间 | H 旧版 Mean / P99 ms | H 最终版 Mean / P99 ms | J Mean / P99 ms |
|---|---:|---:|---:|
| 12.1 等提交记录开始执行 🧵 | 1.251 / 6.021 | 1.134 / 5.805 | UNKNOWN |
| 12.2 执行/发布观察窗口 💾🧵 | 1.681 / 7.562 | 1.385 / 5.430 | UNKNOWN |
| 12.3 Apply 之前出现的回执分界 🧵 | 4.703 / 40.442 | 4.383 / 30.064 | UNKNOWN |
| 12.4 已发布进度→状态机开始计算 🧵 | 10.319 / 87.392 | 7.726 / 41.721 | UNKNOWN |

schema 2 明确保留三种实际顺序。回执在 Apply 前：沿用原四段。持久化标记≤Apply<回执：12.3 为 0，12.4 是持久化标记到 Apply，晚到回执单独记录，不能说请求还在等它。若 Apply 甚至早于持久化完成标记：12.2 只表示执行开始到 Apply 的观察窗口，真实 force/发布分界 UNKNOWN。标记在持久化发布之后记录，晚标记不代表提前 Apply。原始时刻、带正负号的偏移与旧交集视图均保留；父 10/11 的完整服务区间不变，父 12 精确闭合。

| 版本 | Apply 早于协议线程回执 / 请求数 | Apply 早于持久化标记 / 请求数 |
|---|---:|---:|
| H_BEFORE | 827 / 6144 | 0 / 6144 |
| H_AFTER | 830 / 6144 | 1 / 6144 |
| JRAFT | N/A | N/A |

### 第 8/9 项：发前、对端与回执

| 子区间 | H 旧版 Mean / P99 ms | H 最终版 Mean / P99 ms | J Mean / P99 ms |
|---|---:|---:|---:|
| 9A 接纳→首次发送 🧵 | 10.415 / 32.874 | 11.400 / 39.895 | 2.667 / 9.725 |
| 9B 首次发送→ACK（第 8 项）🌐💾 | 15.834 / 36.771 | 14.203 / 36.844 | 10.869 / 31.221 |
| 9C ACK→提交派发 🧵 | 0.643 / 4.982 | 0.678 / 6.429 | 0.081 / 2.087 |
| 8.1 发出→对端入口 🌐 | 3.612 / 9.931 | 3.257 / 8.555 | UNKNOWN |
| 8.2 首 ACK 对端排队 🧵 | 0.709 / 4.101 | 0.647 / 3.607 | UNKNOWN |
| 8.3 首 ACK 对端落盘 💾 | 3.847 / 11.560 | 3.288 / 9.899 | UNKNOWN |
| 8.4 对端落盘→回 ACK 🧵 | 0.375 / 3.946 | 0.291 / 2.469 | UNKNOWN |
| 8.5 ACK 回程→Leader 消费 🌐🧵 | 7.291 / 26.399 | 6.720 / 23.102 | UNKNOWN |
| 8.3.1 首 ACK 对端强制持久化日志数据 💾 | 1.458 / 6.247 | 1.331 / 5.135 | UNKNOWN |
| 8.3.2 首 ACK 对端强制持久化元数据 💾 | 0.779 / 4.024 | 0.702 / 3.526 | UNKNOWN |
| 8.3.3 首 ACK 对端强制持久化目录 💾 | 0.000 / 0.000 | 0.000 / 0.000 | UNKNOWN |
| 8.3.4 对端持久化内未单列工作 🧵🧠 | 1.610 / 7.718 | 1.254 / 6.623 | UNKNOWN |
| 所有对端排队（独立样本组） | 0.751 / 4.405 | 0.715 / 4.150 | 1.057 / 7.353 |
| 所有对端持久化（独立样本组） | 3.998 / 11.736 | 3.461 / 10.554 | 1.935 / 6.291 |
| 12 等待内的前序业务重叠 | 2.827 / 25.411 | 2.354 / 13.836 | 6.214 / 29.579 |
| 12 其余等待 | 15.127 / 84.958 | 12.276 / 53.739 | 10.067 / 61.867 |

9A+9B+9C 按同一请求等于 9；9C 仍可能包含等待本地持久化，不全是提交派发调度。所有对端样本不能加入首 ACK 路径。重发后若不能识别具体尝试，相关全量子项为 UNKNOWN，保留父项和已知子集，不能删掉慢请求。

| 版本 | 首 ACK 尝试身份未知 / 请求数 |
|---|---:|
| H_BEFORE | 0 / 6144 |
| H_AFTER | 0 / 6144 |
| JRAFT | 0 / 6144 |

### 9A：本地持久化标记之后，还在做什么

这里只分解 max(首次发送−本地持久化标记, 0)，不是整个 9A；提前发送的请求贡献 0，全部保留。窗口占用与协议线程工作可能同时发生，按既定优先级分配成互斥区间；分类是观察到的工作，不是独占根因。标记晚于持久化发布，所以“早于标记发送”不能直接证明早于物理 force。

| 版本 | 发送早于持久化标记 / 请求数 | 持久化标记之后 Mean / P99 ms |
|---|---:|---:|
| H_BEFORE | 1559 / 6144 | 4.859 / 22.191 |
| H_AFTER | 941 / 6144 | 5.952 / 28.881 |
| JRAFT | 3093 / 6144 | 1.001 / 6.871 |

| 版本 | 已观察工作分区 | Mean / P99 ms |
|---|---|---:|
| H_BEFORE | 上一批占窗口：ACK 尚未到 Leader (`PREVIOUS_ACK_BEFORE_RECEIVE`) | 0.982 / 7.836 |
| H_BEFORE | 复制调度内其余工作 (`PUMP_OTHER`) | 0.438 / 3.526 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时协议线程 内其余工作 (`PREVIOUS_ACK_INBOX_WAIT_OWNER_OTHER`) | 0.371 / 4.626 |
| H_BEFORE | 检查本地持久化、多数派和提交条件 (`COMMIT_CHECK`) | 0.362 / 2.968 |
| H_BEFORE | 协议线程 接纳追加请求 (`INBOX_APPEND`) | 0.357 / 3.576 |
| H_BEFORE | 协议线程 内其余工作 (`OWNER_OTHER`) | 0.181 / 2.549 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时检查本地持久化、多数派和提交条件 (`PREVIOUS_ACK_INBOX_WAIT_COMMIT_CHECK`) | 0.179 / 2.819 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时协议线程 收取存储完成回执 (`PREVIOUS_ACK_INBOX_WAIT_STORAGE_COMPLETION`) | 0.176 / 2.450 |
| H_BEFORE | 为当前批次取日志和组包 (`CURRENT_PREPARATION`) | 0.175 / 1.500 |
| H_BEFORE | 提交当前批次到传输层 (`CURRENT_PUBLICATION`) | 0.163 / 2.111 |
| H_BEFORE | 上一批占窗口：同步日志数据 (`PREVIOUS_FOLLOWER_FORCE_DATA`) | 0.162 / 1.827 |
| H_BEFORE | 上一批占窗口：对端存储内其余工作 (`PREVIOUS_FOLLOWER_IO_OTHER`) | 0.152 / 2.597 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时协议线程 接纳追加请求 (`PREVIOUS_ACK_INBOX_WAIT_INBOX_APPEND`) | 0.136 / 2.920 |
| H_BEFORE | 上一批占窗口：发送到对端入口 (`PREVIOUS_OUTBOUND`) | 0.126 / 3.443 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时复制调度内其余工作 (`PREVIOUS_ACK_INBOX_WAIT_PUMP_OTHER`) | 0.124 / 1.805 |
| H_BEFORE | 上一批占窗口：协议线程 处理 ACK (`PREVIOUS_ACK_PROCESSING`) | 0.107 / 1.895 |
| H_BEFORE | 上一批占窗口：同步恢复元数据 (`PREVIOUS_FOLLOWER_FORCE_METADATA`) | 0.091 / 1.139 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时协议线程 未执行 (`PREVIOUS_ACK_INBOX_WAIT_OUTSIDE_OWNER`) | 0.084 / 2.952 |
| H_BEFORE | 上一批占窗口：落盘后准备 ACK (`PREVIOUS_FOLLOWER_COMPLETION`) | 0.079 / 1.760 |
| H_BEFORE | 发送窗口转换 (`WINDOW_TRANSITION`) | 0.078 / 1.458 |
| H_BEFORE | 协议线程 处理 ACK (`INBOX_ACK`) | 0.053 / 0.795 |
| H_BEFORE | 为其他批次取日志和组包 (`OTHER_PREPARATION`) | 0.050 / 0.707 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时协议线程 处理 ACK (`PREVIOUS_ACK_INBOX_WAIT_INBOX_ACK`) | 0.048 / 1.081 |
| H_BEFORE | 上一批占窗口：ACK 等待进入收件队列 (`PREVIOUS_ACK_ADMISSION_WAIT`) | 0.043 / 1.640 |
| H_BEFORE | 协议线程 处理收件队列 (`INBOX_BATCH`) | 0.041 / 1.905 |
| H_BEFORE | 上一批占窗口：对端等待开始写 (`PREVIOUS_FOLLOWER_QUEUE`) | 0.038 / 0.831 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时协议线程 处理收件队列 (`PREVIOUS_ACK_INBOX_WAIT_INBOX_BATCH`) | 0.022 / 0.651 |
| H_BEFORE | 协议线程 收取存储完成回执 (`STORAGE_COMPLETION`) | 0.015 / 0.648 |
| H_BEFORE | 上一批占窗口：ACK 入队工作 (`PREVIOUS_ACK_ADMISSION_WORK`) | 0.009 / 0.071 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时PREPARATION (`PREVIOUS_ACK_INBOX_WAIT_PREPARATION`) | 0.005 / 0.112 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时PUBLICATION (`PREVIOUS_ACK_INBOX_WAIT_PUBLICATION`) | 0.004 / 0.088 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时进入协议线程 (`PREVIOUS_ACK_INBOX_WAIT_OWNER_ENTRY`) | 0.003 / 0.019 |
| H_BEFORE | 处理心跳 (`HEARTBEAT`) | 0.003 / 0.000 |
| H_BEFORE | 提交其他批次到传输层 (`OTHER_PUBLICATION`) | 0.002 / 0.000 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时处理心跳 (`PREVIOUS_ACK_INBOX_WAIT_HEARTBEAT`) | 0.001 / 0.020 |
| H_BEFORE | 发送已排队，协议线程 未执行 (`OUTSIDE_OWNER_QUEUED`) | 0.000 / 0.002 |
| H_BEFORE | 进入协议线程 (`OWNER_ENTRY`) | 0.000 / 0.002 |
| H_AFTER | 上一批占窗口：ACK 尚未到 Leader (`PREVIOUS_ACK_BEFORE_RECEIVE`) | 1.054 / 7.593 |
| H_AFTER | 协议线程 接纳追加请求 (`INBOX_APPEND`) | 0.642 / 8.180 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时协议线程 内其余工作 (`PREVIOUS_ACK_INBOX_WAIT_OWNER_OTHER`) | 0.517 / 5.103 |
| H_AFTER | 复制调度内其余工作 (`PUMP_OTHER`) | 0.493 / 3.930 |
| H_AFTER | 检查本地持久化、多数派和提交条件 (`COMMIT_CHECK`) | 0.438 / 3.289 |
| H_AFTER | 协议线程 内其余工作 (`OWNER_OTHER`) | 0.232 / 2.710 |
| H_AFTER | 为当前批次取日志和组包 (`CURRENT_PREPARATION`) | 0.228 / 2.216 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时检查本地持久化、多数派和提交条件 (`PREVIOUS_ACK_INBOX_WAIT_COMMIT_CHECK`) | 0.215 / 2.591 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时协议线程 收取存储完成回执 (`PREVIOUS_ACK_INBOX_WAIT_STORAGE_COMPLETION`) | 0.198 / 2.078 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时协议线程 接纳追加请求 (`PREVIOUS_ACK_INBOX_WAIT_INBOX_APPEND`) | 0.182 / 2.111 |
| H_AFTER | 提交当前批次到传输层 (`CURRENT_PUBLICATION`) | 0.182 / 2.372 |
| H_AFTER | 上一批占窗口：协议线程 处理 ACK (`PREVIOUS_ACK_PROCESSING`) | 0.165 / 2.727 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时复制调度内其余工作 (`PREVIOUS_ACK_INBOX_WAIT_PUMP_OTHER`) | 0.156 / 2.896 |
| H_AFTER | 上一批占窗口：发送到对端入口 (`PREVIOUS_OUTBOUND`) | 0.152 / 3.548 |
| H_AFTER | 上一批占窗口：同步日志数据 (`PREVIOUS_FOLLOWER_FORCE_DATA`) | 0.151 / 2.605 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时协议线程 未执行 (`PREVIOUS_ACK_INBOX_WAIT_OUTSIDE_OWNER`) | 0.138 / 2.943 |
| H_AFTER | 上一批占窗口：对端存储内其余工作 (`PREVIOUS_FOLLOWER_IO_OTHER`) | 0.137 / 2.124 |
| H_AFTER | 上一批占窗口：同步恢复元数据 (`PREVIOUS_FOLLOWER_FORCE_METADATA`) | 0.119 / 1.774 |
| H_AFTER | 发送窗口转换 (`WINDOW_TRANSITION`) | 0.087 / 1.671 |
| H_AFTER | 协议线程 处理 ACK (`INBOX_ACK`) | 0.077 / 1.430 |
| H_AFTER | 上一批占窗口：ACK 等待进入收件队列 (`PREVIOUS_ACK_ADMISSION_WAIT`) | 0.067 / 1.541 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时协议线程 处理 ACK (`PREVIOUS_ACK_INBOX_WAIT_INBOX_ACK`) | 0.063 / 1.918 |
| H_AFTER | 为其他批次取日志和组包 (`OTHER_PREPARATION`) | 0.062 / 1.475 |
| H_AFTER | 上一批占窗口：落盘后准备 ACK (`PREVIOUS_FOLLOWER_COMPLETION`) | 0.049 / 1.032 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时协议线程 处理收件队列 (`PREVIOUS_ACK_INBOX_WAIT_INBOX_BATCH`) | 0.046 / 1.756 |
| H_AFTER | 上一批占窗口：对端等待开始写 (`PREVIOUS_FOLLOWER_QUEUE`) | 0.038 / 0.697 |
| H_AFTER | 协议线程 处理收件队列 (`INBOX_BATCH`) | 0.020 / 0.445 |
| H_AFTER | 上一批占窗口：ACK 入队工作 (`PREVIOUS_ACK_ADMISSION_WORK`) | 0.014 / 0.048 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时PREPARATION (`PREVIOUS_ACK_INBOX_WAIT_PREPARATION`) | 0.010 / 0.104 |
| H_AFTER | 协议线程 收取存储完成回执 (`STORAGE_COMPLETION`) | 0.010 / 0.446 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时进入协议线程 (`PREVIOUS_ACK_INBOX_WAIT_OWNER_ENTRY`) | 0.005 / 0.032 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时PUBLICATION (`PREVIOUS_ACK_INBOX_WAIT_PUBLICATION`) | 0.004 / 0.122 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时处理心跳 (`PREVIOUS_ACK_INBOX_WAIT_HEARTBEAT`) | 0.002 / 0.024 |
| H_AFTER | 提交其他批次到传输层 (`OTHER_PUBLICATION`) | 0.001 / 0.000 |
| H_AFTER | 发送已排队，协议线程 未执行 (`OUTSIDE_OWNER_QUEUED`) | 0.000 / 0.002 |
| H_AFTER | 进入协议线程 (`OWNER_ENTRY`) | 0.000 / 0.002 |
| JRAFT | J 进入发送准备调用之前 (`J_BEFORE_PREPARATION`) | 0.768 / 6.012 |
| JRAFT | J 当前发送调用内的准备 (`J_SEND_PREPARATION`) | 0.234 / 2.898 |

[完整分区定义与全部改造阶段](pipeline-deep-summary.json)

### 第 5 项：保留结果通知和清理细分

| 子区间 | 改动前 Mean/P99 ms | 修正后 Mean/P99 ms | J |
|---|---:|---:|---|
| 5.N1 状态安装→索引可见 🧠 | 0.289 / 4.454 | 0.262 / 4.151 | N/A |
| 5.N2 索引可见→通知开始 🧵 | 0.056 / 1.259 | 0.051 / 0.964 | N/A |
| 5.N3 通知开始→响应决定 🧵 | 7.621 / 79.560 | 7.063 / 72.440 | N/A |
| 5.N4 响应决定→本收条清理入队完成 🧠 | 0.320 / 3.648 | 0.314 / 3.088 | N/A |
| 5.N5 清理入队完成→实际派发 🧵 | 1.735 / 12.983 | 1.547 / 12.419 | N/A |
| 5.N6 派发→调用方收到结果 🧵🧠 | 0.095 / 1.411 | 0.088 / 1.287 | N/A |

六段逐请求闭合到 5，P99 不相加。5.N2 包含进度发布及暂停；5.N3 含通知调用与交接；5.N5 可含前序回调及其他清理。5.N6 是 writeLocally 路径的本地结果解码/Future 完成，不是客户端网络回程。J 无 H 专用分界，N/A 不是 0。

| 不重叠细分 | 改动前 Mean/P99 ms | 修正后 Mean/P99 ms |
|---|---:|---:|
| 通知前：后续完整Apply | 0.000 / 0.000 | 0.000 / 0.000 |
| 通知前：前序通知调用 | 0.000 / 0.000 | 0.000 / 0.000 |
| 通知前：剩余，含发布/探针/暂停 | 0.056 / 1.259 | 0.051 / 0.964 |
| 通知至决定：其他清理 | 0.510 / 5.577 | 0.714 / 5.413 |
| 通知至决定：前序回调 | 0.824 / 11.349 | 0.765 / 7.851 |
| 通知至决定：未归因剩余 | 6.287 / 65.231 | 5.584 / 49.565 |
| 本收条的七个清理操作 | 0.064 / 0.965 | 0.068 / 0.926 |
| 本收条决定与操作间剩余 | 0.257 / 3.408 | 0.246 / 2.904 |
| 派发前：其他清理 | 0.140 / 1.887 | 0.151 / 1.696 |
| 派发前：前序回调扣除清理 | 0.249 / 3.119 | 0.215 / 2.248 |
| 派发前：未归因剩余 | 1.346 / 11.692 | 1.180 / 11.001 |

[Full barriers](delivery-barriers.json) · [Exclusive wait detail](delivery-wait-detail.json)

## 冷首笔与更细子步骤

每个引擎、每个探针配置 3 次新 JVM 首笔；没有前一笔业务，但有选主和 NO_OP。仅 3 次，P99/TPS 为 N/A，不与持续负载混算。表中方法 self 排除了已观测子调用，仍包含未打点调用、observer 和线程停顿，不是 CPU 指令级“原子”。

旧/新内部类只在存在并实际被调用时记录。例如旧 PeerProtocolCodec.encode 与新 Encoding.writeTo 是不同实现路径；缺少某个方法不等于零耗时，不能用方法行的消失作为提速证据。共有的父区间与无 agent 全程仍是比较依据。

| 探针配置 | 引擎 | 轮次 | 全程 ms |
|---|---|---:|---:|
| probe-free | HYPERRAFT | 1 | 55.074 |
| probe-free | JRAFT | 1 | 15.304 |
| probe-free | JRAFT | 2 | 19.247 |
| probe-free | HYPERRAFT | 2 | 68.424 |
| probe-free | HYPERRAFT | 3 | 56.715 |
| probe-free | JRAFT | 3 | 18.533 |
| diagnostic | HYPERRAFT | 1 | 100.927 |
| diagnostic | JRAFT | 1 | 72.548 |
| diagnostic | JRAFT | 2 | 27.201 |
| diagnostic | HYPERRAFT | 2 | 119.942 |
| diagnostic | HYPERRAFT | 3 | 139.907 |
| diagnostic | JRAFT | 3 | 34.457 |

### HYPERRAFT / 1

每行标出起止含义与相对请求开始的真实时间。资源图标表示该区间涉及的工作，不按方法名推断瓶颈。这里只能在同一父区间内相加；9.2等于8，8.F是并行对端视图，12.2出现时是完整11.1在请求等待内的替代视图，禁止重复相加。

| 子区间 / 起止与资源 | 开始→结束（相对请求 ms） | 墙钟耗时 ms | 方法自身观察耗时（扣除已观察子调用，ms） |
|---|---:|---:|---|
| 1.1 🧵🧠 驱动开始→运行时入口 | 0.000 → 22.814 | 22.814 | `io.hyperraft.server.write.GroupWrites.accept` 17.579; `io.hyperraft.server.write.GroupWrites.receipt` 2.237; `UNOBSERVED` 1.318; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.713; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 0.312; `io.hyperraft.server.write.WriteCompletionTracker.submit` 0.304; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.141; `io.hyperraft.server.write.WriteResultStripe.accept` 0.054; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.052; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.030; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.022; `io.hyperraft.server.write.PendingWrites.admit` 0.021; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.018; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.008; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.004 |
| 1.2 🧵🧠 运行时入口→调用入队方法 | 22.814 → 23.244 | 0.430 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 0.401; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.030 |
| 1.3 🧵 调用入队→逐请求出队标记（旧边界） | 23.244 → 24.116 | 0.872 | `UNOBSERVED` 0.872 |
| 1.4 🧵🧠 逐请求出队标记→索引预留 | 24.116 → 25.663 | 1.546 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.664; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.499; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.225; `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.079; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.048; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.018; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.012 |
| 3.1 🧮🧠 业务计算开始→计算结束 | 82.137 → 82.207 | 0.070 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.053; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.008; `io.hyperraft.benchmark.account.AccountComputation.result` 0.006; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.003 |
| 4.1 🧠 计算完成→状态安装完成 | 82.207 → 91.234 | 9.027 | `io.hyperraft.benchmark.account.AccountStateMachine.install` 4.674; `io.hyperraft.benchmark.account.ReceiptHistory.add` 4.322; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.013; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.006; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.005; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.004; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.003 |
| 5.1 🧠 状态安装完成→Apply完成标记 | 91.234 → 95.942 | 4.707 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 2.684; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 1.331; `UNOBSERVED` 0.248; `io.hyperraft.runtime.state.WriteApplication.applied` 0.194; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.127; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.095; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.024; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.005 |
| 5.2 🧵🧠 Apply完成→结果发布 | 95.942 → 95.988 | 0.046 | `UNOBSERVED` 0.046 |
| 5.3 🧵 结果发布→结果线程消费 | 95.988 → 96.123 | 0.135 | `UNOBSERVED` 0.135 |
| 5.4 🧵🧠 结果线程消费→响应决定 | 96.123 → 96.201 | 0.077 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.066; `io.hyperraft.server.write.PendingWrites.drain` 0.005; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.004; `io.hyperraft.server.write.WriteNotice.consumed` 0.002 |
| 5.5 🧵🧠 响应决定→派发开始（含收条清理） | 96.201 → 97.296 | 1.095 | `io.hyperraft.server.write.WriteReceipt.delivery` 0.465; `io.hyperraft.server.write.WriteReceipt.outcome` 0.201; `io.hyperraft.server.write.PendingWrites.finish` 0.180; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.098; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.027; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.026; `io.hyperraft.server.write.WriteDeadlines.remove` 0.020; `io.hyperraft.runtime.state.WriteApplication.close` 0.019; `io.hyperraft.server.write.PendingWrites.drain` 0.016; `io.hyperraft.server.write.WriteReceipt.close` 0.012; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.010; `io.hyperraft.server.write.WriteResultStripe.drain` 0.008; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.005; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.003; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.003; `io.hyperraft.server.write.WriteNotice.close` 0.002 |
| 5.6 🧵🧠 派发开始→调用方观察结果 | 97.296 → 100.927 | 3.631 | `io.hyperraft.benchmark.account.AccountCodec.readResult` 2.651; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.400; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.208; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.187; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.060; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.059; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.023; `io.hyperraft.observability.metric.ClientObservation.completed` 0.023; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.017; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.003 |
| 6.1 🧵 接纳→日志存储开始 | 25.663 → 62.479 | 36.816 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 22.533; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 4.953; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 2.188; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 1.955; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 1.144; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.935; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.872; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.705; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.342; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.325; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.297; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.157; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.111; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.052; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.038; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.030; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.028; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.026; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.018; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.018; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.017; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.010; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.007; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.007; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.007; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.007; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.006; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.006; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.006; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002 |
| 7.1 💾🧵 日志存储开始→持久化标记 | 62.479 → 65.213 | 2.734 | `io.hyperraft.storage.file.DurableFileIo$1.force` 2.128; `io.hyperraft.runtime.replica.StorageWrite$Append.execute` 0.309; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.089; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.067; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.031; `io.hyperraft.storage.log.FileLogStorage.append` 0.027; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.020; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.017; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.013; `io.hyperraft.storage.log.LogSegment.append` 0.011; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.011; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 9.1 🧵🧠 接纳→首次发送 | 25.663 → 57.975 | 32.312 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 22.533; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 4.953; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 2.167; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.681; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.410; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.342; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.325; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.297; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.157; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.115; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.111; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.038; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.030; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.026; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.018; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.018; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.016; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.010; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.007; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.007; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.007; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.006; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.006; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.006; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.005; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 9.2 🌐💾 首次发送→首 ACK（同第8项） | 57.975 → 68.926 | 10.950 | `UNOBSERVED` 10.950 |
| 9.3 🧵💾 首 ACK→提交派发 | 68.926 → 69.528 | 0.603 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.578; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.014; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 8.1 🌐 首次发送标记→对端处理入口 | 57.975 → 59.042 | 1.067 | `UNOBSERVED` 1.067 |
| 8.2 🧵 对端处理入口→存储开始 | 59.042 → 59.598 | 0.557 | `UNOBSERVED` 0.557 |
| 8.3 💾🧵 对端存储开始→持久化标记 | 59.598 → 61.733 | 2.135 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.504; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.231; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.102; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.082; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.061; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.037; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.037; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.025; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.020; `io.hyperraft.storage.log.LogSegment.append` 0.014; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.006; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.4 🧵 对端持久化标记→ACK发送 | 61.733 → 62.719 | 0.986 | `UNOBSERVED` 0.986 |
| 8.5 🌐🧵 ACK发送→Leader处理ACK | 62.719 → 68.926 | 6.207 | `UNOBSERVED` 6.207 |
| 10.1 🧵 提交派发→提交任务执行开始 | 69.528 → 70.210 | 0.681 | `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.294; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.271; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.031; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.029; `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 0.015; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.013; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.012; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.008; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 0.005; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001 |
| 11.1 💾🧠 提交任务执行开始→持久化标记（完整11） | 70.210 → 72.588 | 2.379 | `io.hyperraft.runtime.replica.StorageWrite$Commit.execute` 1.441; `io.hyperraft.storage.file.DurableFileIo$1.force` 0.720; `io.hyperraft.storage.log.FileLogStorage.publish` 0.089; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.049; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.036; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.022; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.commit` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 12.3 🧵 持久化标记→Apply之前的回执分界 | 72.588 → 72.857 | 0.268 | `UNOBSERVED` 0.219; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.022; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.006; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$6` 0.003; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002 |
| 12.4 🧵 最后相关标记→业务开始（可能未等本次回执） | 72.857 → 82.137 | 9.281 | `io.hyperraft.benchmark.account.AccountCodec.decode` 6.505; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 1.874; `UNOBSERVED` 0.863; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.022; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.016 |
| 8.F1 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 59.598 → 61.733 | 2.135 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.504; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.231; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.102; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.082; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.061; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.037; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.037; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.025; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.020; `io.hyperraft.storage.log.LogSegment.append` 0.014; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.006; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.F2 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 63.816 → 65.504 | 1.688 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.304; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.091; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.062; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.059; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.050; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.033; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.024; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.018; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.016; `io.hyperraft.storage.log.LogSegment.append` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |

提交观察顺序：`CALLBACK_BEFORE_APPLY`；回执−Apply = -9.281 ms，持久化标记−Apply = -9.549 ms。正值表示该观察晚于业务开始，不计为当前请求等待。第12项由 `['10.1', '11.1', '12.3', '12.4']` 分区，完整11.1仍单列。


| 准入的另一种分区视图 | Mean ms |
|---|---:|
| batchDrainToReserved | 1.579 |
| driverToRuntime | 22.814 |
| offerToBatchDrain | 0.839 |
| serverToOffer | 0.430 |
| 观察标记偏移（不可重复相加） | 0.032 |

5.5/5.6 的显式操作视图与上面 self 表是替代分区，不得重复相加。UNOBSERVED 表示该操作探针没有覆盖，不能据此认定整段没执行。

| 子区间 | 操作 | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 22.205 |
| 1.1 | `WRITE_RESULT_RESERVE` | 0.608 |
| 5.5 | `UNOBSERVED` | 0.361 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.080 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.140 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.003 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 0.024 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 0.473 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.006 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.010 |
| 5.6 | `UNOBSERVED` | 3.631 |

### JRAFT / 1

每行标出起止含义与相对请求开始的真实时间。资源图标表示该区间涉及的工作，不按方法名推断瓶颈。这里只能在同一父区间内相加；9.2等于8，8.F是并行对端视图，12.2出现时是完整11.1在请求等待内的替代视图，禁止重复相加。

| 子区间 / 起止与资源 | 开始→结束（相对请求 ms） | 墙钟耗时 ms | 方法自身观察耗时（扣除已观察子调用，ms） |
|---|---:|---:|---|
| 1.1 🧵🧠 调用开始→apply返回或提前接纳 | 0.000 → 5.605 | 5.605 | `io.hyperraft.benchmark.account.AccountCodec.encode` 1.983; `UNOBSERVED` 1.506; `io.hyperraft.benchmark.JraftAccountReplica.append` 1.030; `com.alipay.sofa.jraft.core.NodeImpl.apply` 0.593; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.243; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.119; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.105; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.018; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.009 |
| 1.2 🧵 apply调用后→日志管理器接纳 | 5.605 → 6.293 | 0.688 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.510; `UNOBSERVED` 0.178 |
| 3.1 🧮🧠 业务计算开始→计算结束 | 45.463 → 51.041 | 5.579 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 5.501; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.031; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.028; `io.hyperraft.benchmark.account.AccountComputation.result` 0.019 |
| 4.1 🧠 计算完成→状态安装完成 | 51.041 → 61.631 | 10.590 | `io.hyperraft.benchmark.account.AccountStateMachine.install` 5.156; `io.hyperraft.benchmark.account.ReceiptHistory.add` 3.918; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 1.441; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.023; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.022; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.017; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.012 |
| 5.1 🧵🧠 安装完成→调用方观察结果（完整5） | 61.631 → 72.548 | 10.917 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 9.312; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.476; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.273; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.273; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.231; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.128; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.064; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.037; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.033; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.029; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.026; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.019; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.016 |
| 6.1 🧵 接纳→日志存储开始 | 6.293 → 15.965 | 9.671 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 8.421; `UNOBSERVED` 0.696; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.538; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.008; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.008 |
| 7.1 💾🧵 日志存储开始→持久化标记 | 15.965 → 17.325 | 1.360 | `org.rocksdb.RocksDB.write` 1.115; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.077; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.070; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.051; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.035; `UNOBSERVED` 0.013 |
| 9.1 🧵🧠 接纳→首次发送 | 6.293 → 20.273 | 13.979 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 8.421; `UNOBSERVED` 5.004; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.538; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.008; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.008 |
| 9.2 🌐💾 首次发送→首 ACK（同第8项） | 20.273 → 33.178 | 12.906 | `UNOBSERVED` 12.906 |
| 9.3 🧵💾 首 ACK→提交派发 | 33.178 → 33.234 | 0.056 | `UNOBSERVED` 0.056 |
| 8.1 🌐💾 首次发送→首ACK（完整8） | 20.273 → 33.178 | 12.906 | `UNOBSERVED` 12.906 |
| 12.1 🧵 提交派发→FSM业务计算（完整12） | 33.234 → 45.463 | 12.228 | `io.hyperraft.benchmark.account.AccountCodec.decode` 5.720; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 4.744; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 1.020; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.622; `UNOBSERVED` 0.113; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.009 |
| 8.F1 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 31.083 → 32.394 | 1.311 | `org.rocksdb.RocksDB.write` 0.757; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.447; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.055; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.024; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.018; `UNOBSERVED` 0.010 |
| 8.F2 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 30.224 → 30.723 | 0.499 | `org.rocksdb.RocksDB.write` 0.364; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.044; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.042; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.022; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.018; `UNOBSERVED` 0.009 |

5.5/5.6 的显式操作视图与上面 self 表是替代分区，不得重复相加。UNOBSERVED 表示该操作探针没有覆盖，不能据此认定整段没执行。

| 子区间 | 操作 | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 5.605 |

### JRAFT / 2

每行标出起止含义与相对请求开始的真实时间。资源图标表示该区间涉及的工作，不按方法名推断瓶颈。这里只能在同一父区间内相加；9.2等于8，8.F是并行对端视图，12.2出现时是完整11.1在请求等待内的替代视图，禁止重复相加。

| 子区间 / 起止与资源 | 开始→结束（相对请求 ms） | 墙钟耗时 ms | 方法自身观察耗时（扣除已观察子调用，ms） |
|---|---:|---:|---|
| 1.1 🧵🧠 调用开始→apply返回或提前接纳 | 0.000 → 4.066 | 4.066 | `io.hyperraft.benchmark.JraftAccountReplica.append` 1.112; `com.alipay.sofa.jraft.core.NodeImpl.apply` 0.986; `UNOBSERVED` 0.933; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.705; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.115; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.112; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.069; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.021; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.013 |
| 1.2 🧵 apply调用后→日志管理器接纳 | 4.066 → 4.066 | 0.000 |  |
| 3.1 🧮🧠 业务计算开始→计算结束 | 22.962 → 23.715 | 0.753 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.681; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.027; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.025; `io.hyperraft.benchmark.account.AccountComputation.result` 0.019 |
| 4.1 🧠 计算完成→状态安装完成 | 23.715 → 25.266 | 1.551 | `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.613; `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.467; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.391; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.024; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.023; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.018; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.015 |
| 5.1 🧵🧠 安装完成→调用方观察结果（完整5） | 25.266 → 27.201 | 1.935 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 0.550; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.373; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.266; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.241; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.236; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.117; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.026; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.024; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.024; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.023; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.022; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.018; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.016 |
| 6.1 🧵 接纳→日志存储开始 | 4.066 → 10.436 | 6.370 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 4.687; `UNOBSERVED` 1.517; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.143; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.014; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.009 |
| 7.1 💾🧵 日志存储开始→持久化标记 | 10.436 → 11.472 | 1.036 | `org.rocksdb.RocksDB.write` 0.821; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.081; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.051; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.047; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.022; `UNOBSERVED` 0.014 |
| 9.1 🧵🧠 接纳→首次发送 | 4.066 → 10.692 | 6.626 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 4.687; `UNOBSERVED` 1.772; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.143; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.014; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.009 |
| 9.2 🌐💾 首次发送→首 ACK（同第8项） | 10.692 → 21.048 | 10.357 | `UNOBSERVED` 10.357 |
| 9.3 🧵💾 首 ACK→提交派发 | 21.048 → 21.100 | 0.052 | `UNOBSERVED` 0.052 |
| 8.1 🌐💾 首次发送→首ACK（完整8） | 10.692 → 21.048 | 10.357 | `UNOBSERVED` 10.357 |
| 12.1 🧵 提交派发→FSM业务计算（完整12） | 21.100 → 22.962 | 1.862 | `io.hyperraft.benchmark.account.AccountCodec.decode` 0.810; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.791; `UNOBSERVED` 0.191; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.043; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.018; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.008 |
| 8.F1 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 17.504 → 19.941 | 2.437 | `org.rocksdb.RocksDB.write` 2.139; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.119; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.090; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.067; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.015; `UNOBSERVED` 0.007 |
| 8.F2 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 17.744 → 18.780 | 1.035 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.547; `org.rocksdb.RocksDB.write` 0.405; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.034; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.031; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.012; `UNOBSERVED` 0.007 |

5.5/5.6 的显式操作视图与上面 self 表是替代分区，不得重复相加。UNOBSERVED 表示该操作探针没有覆盖，不能据此认定整段没执行。

| 子区间 | 操作 | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 4.066 |

### HYPERRAFT / 2

每行标出起止含义与相对请求开始的真实时间。资源图标表示该区间涉及的工作，不按方法名推断瓶颈。这里只能在同一父区间内相加；9.2等于8，8.F是并行对端视图，12.2出现时是完整11.1在请求等待内的替代视图，禁止重复相加。

| 子区间 / 起止与资源 | 开始→结束（相对请求 ms） | 墙钟耗时 ms | 方法自身观察耗时（扣除已观察子调用，ms） |
|---|---:|---:|---|
| 1.1 🧵🧠 驱动开始→运行时入口 | 0.000 → 42.595 | 42.595 | `io.hyperraft.server.write.GroupWrites.accept` 24.074; `io.hyperraft.server.write.GroupWrites.receipt` 12.690; `io.hyperraft.benchmark.account.AccountCodec.encode` 2.317; `UNOBSERVED` 2.026; `io.hyperraft.server.write.WriteCompletionTracker.submit` 0.539; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 0.431; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.229; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.086; `io.hyperraft.server.write.PendingWrites.admit` 0.074; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.038; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.036; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.023; `io.hyperraft.server.write.WriteResultStripe.accept` 0.020; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.008; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.004 |
| 1.2 🧵🧠 运行时入口→调用入队方法 | 42.595 → 44.810 | 2.216 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 2.180; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.036 |
| 1.3 🧵 调用入队→逐请求出队标记（旧边界） | 44.810 → 48.877 | 4.067 | `UNOBSERVED` 4.067 |
| 1.4 🧵🧠 逐请求出队标记→索引预留 | 48.877 → 52.217 | 3.341 | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 1.940; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.879; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.393; `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.079; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.020; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.018; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.012 |
| 3.1 🧮🧠 业务计算开始→计算结束 | 101.001 → 106.800 | 5.799 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 5.730; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.030; `io.hyperraft.benchmark.account.AccountComputation.result` 0.029; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.010 |
| 4.1 🧠 计算完成→状态安装完成 | 106.800 → 108.670 | 1.870 | `io.hyperraft.benchmark.account.ReceiptHistory.add` 1.355; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.465; `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.022; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.014; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.008; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.004; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.003 |
| 5.1 🧠 状态安装完成→Apply完成标记 | 108.670 → 110.379 | 1.710 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 1.380; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.177; `io.hyperraft.runtime.state.WriteApplication.applied` 0.043; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.033; `UNOBSERVED` 0.032; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.020; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.020; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.004 |
| 5.2 🧵🧠 Apply完成→结果发布 | 110.379 → 110.418 | 0.038 | `UNOBSERVED` 0.038 |
| 5.3 🧵 结果发布→结果线程消费 | 110.418 → 111.012 | 0.594 | `UNOBSERVED` 0.594 |
| 5.4 🧵🧠 结果线程消费→响应决定 | 111.012 → 111.666 | 0.655 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.644; `io.hyperraft.server.write.PendingWrites.drain` 0.005; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.003; `io.hyperraft.server.write.WriteNotice.consumed` 0.002 |
| 5.5 🧵🧠 响应决定→派发开始（含收条清理） | 111.666 → 114.778 | 3.111 | `io.hyperraft.server.write.WriteReceipt.delivery` 1.037; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.964; `io.hyperraft.server.write.PendingWrites.finish` 0.439; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.202; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.198; `io.hyperraft.server.write.WriteReceipt.outcome` 0.161; `io.hyperraft.server.write.WriteDeadlines.remove` 0.021; `io.hyperraft.runtime.state.WriteApplication.close` 0.016; `io.hyperraft.server.write.PendingWrites.drain` 0.016; `io.hyperraft.server.write.WriteReceipt.close` 0.013; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.013; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.010; `io.hyperraft.server.write.WriteResultStripe.drain` 0.009; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.007; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.002; `io.hyperraft.server.write.WriteNotice.close` 0.002 |
| 5.6 🧵🧠 派发开始→调用方观察结果 | 114.778 → 119.942 | 5.164 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 2.564; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.956; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.797; `io.hyperraft.observability.metric.ClientObservation.completed` 0.314; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.259; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.171; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.055; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.029; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.015; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.003 |
| 6.1 🧵 接纳→日志存储开始 | 52.217 → 88.797 | 36.580 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 18.650; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 6.598; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 3.856; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 2.040; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 1.975; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 1.410; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.378; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.297; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.196; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.182; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.178; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.148; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.144; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.131; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.096; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.038; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.036; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.032; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.029; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.028; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.024; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.022; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.022; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.015; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.009; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.008; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.007; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.006; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.006; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.005; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.003 |
| 7.1 💾🧵 日志存储开始→持久化标记 | 88.797 → 91.762 | 2.964 | `io.hyperraft.storage.file.DurableFileIo$1.force` 2.092; `io.hyperraft.runtime.replica.StorageWrite$Append.execute` 0.469; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.110; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.079; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.069; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.044; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.033; `io.hyperraft.storage.log.FileLogStorage.append` 0.025; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.015; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.010; `io.hyperraft.storage.log.LogSegment.append` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 9.1 🧵🧠 接纳→首次发送 | 52.217 → 85.003 | 32.785 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 18.650; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 6.598; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 3.809; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 1.382; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.500; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.378; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.292; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.182; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.169; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.160; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.144; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.143; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.096; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.038; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.036; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.032; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.028; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.024; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.022; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.022; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.019; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.015; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.008; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.007; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.006; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.006; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.005; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.003; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 9.2 🌐💾 首次发送→首 ACK（同第8项） | 85.003 → 93.597 | 8.594 | `UNOBSERVED` 8.594 |
| 9.3 🧵💾 首 ACK→提交派发 | 93.597 → 93.684 | 0.087 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.056; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.018; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 8.1 🌐 首次发送标记→对端处理入口 | 85.003 → 87.871 | 2.868 | `UNOBSERVED` 2.868 |
| 8.2 🧵 对端处理入口→存储开始 | 87.871 → 88.260 | 0.389 | `UNOBSERVED` 0.389 |
| 8.3 💾🧵 对端存储开始→持久化标记 | 88.260 → 90.090 | 1.831 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.363; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.105; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.094; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.060; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.049; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.034; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.031; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.023; `io.hyperraft.storage.log.LogSegment.append` 0.023; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.017; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.016; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.006; `io.hyperraft.storage.log.FileLogStorage.publish` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.4 🧵 对端持久化标记→ACK发送 | 90.090 → 90.295 | 0.205 | `UNOBSERVED` 0.205 |
| 8.5 🌐🧵 ACK发送→Leader处理ACK | 90.295 → 93.597 | 3.302 | `UNOBSERVED` 3.302 |
| 10.1 🧵 提交派发→提交任务执行开始 | 93.684 → 93.873 | 0.190 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.095; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.027; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.025; `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 0.013; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.011; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.009; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.008; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001 |
| 11.1 💾🧠 提交任务执行开始→持久化标记（完整11） | 93.873 → 94.783 | 0.910 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.518; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.270; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.066; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.020; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.011; `io.hyperraft.runtime.replica.StorageWrite$Commit.execute` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.commit` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 12.3 🧵 持久化标记→Apply之前的回执分界 | 94.783 → 95.828 | 1.045 | `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.284; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.262; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.147; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.105; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.084; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.065; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.022; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.014; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 0.007; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.006; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.006; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$6` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.003; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.002; `UNOBSERVED` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002 |
| 12.4 🧵 最后相关标记→业务开始（可能未等本次回执） | 95.828 → 101.001 | 5.173 | `io.hyperraft.benchmark.account.AccountCodec.decode` 2.767; `UNOBSERVED` 1.846; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.325; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.215; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.019 |
| 8.F1 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 87.922 → 90.873 | 2.951 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.930; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.551; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.127; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.086; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.080; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.042; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.040; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.033; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.019; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.018; `io.hyperraft.storage.log.LogSegment.append` 0.012; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 8.F2 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 88.260 → 90.090 | 1.831 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.363; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.105; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.094; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.060; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.049; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.034; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.031; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.023; `io.hyperraft.storage.log.LogSegment.append` 0.023; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.017; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.016; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.006; `io.hyperraft.storage.log.FileLogStorage.publish` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |

提交观察顺序：`CALLBACK_BEFORE_APPLY`；回执−Apply = -5.173 ms，持久化标记−Apply = -6.218 ms。正值表示该观察晚于业务开始，不计为当前请求等待。第12项由 `['10.1', '11.1', '12.3', '12.4']` 分区，完整11.1仍单列。


| 准入的另一种分区视图 | Mean ms |
|---|---:|
| batchDrainToReserved | 3.400 |
| driverToRuntime | 42.595 |
| offerToBatchDrain | 4.007 |
| serverToOffer | 2.216 |
| 观察标记偏移（不可重复相加） | 0.059 |

5.5/5.6 的显式操作视图与上面 self 表是替代分区，不得重复相加。UNOBSERVED 表示该操作探针没有覆盖，不能据此认定整段没执行。

| 子区间 | 操作 | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 40.153 |
| 1.1 | `WRITE_RESULT_RESERVE` | 2.441 |
| 5.5 | `UNOBSERVED` | 0.800 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.982 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.242 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.002 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 0.025 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 1.048 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.005 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.006 |
| 5.6 | `UNOBSERVED` | 5.164 |

### HYPERRAFT / 3

每行标出起止含义与相对请求开始的真实时间。资源图标表示该区间涉及的工作，不按方法名推断瓶颈。这里只能在同一父区间内相加；9.2等于8，8.F是并行对端视图，12.2出现时是完整11.1在请求等待内的替代视图，禁止重复相加。

| 子区间 / 起止与资源 | 开始→结束（相对请求 ms） | 墙钟耗时 ms | 方法自身观察耗时（扣除已观察子调用，ms） |
|---|---:|---:|---|
| 1.1 🧵🧠 驱动开始→运行时入口 | 0.000 → 68.788 | 68.788 | `io.hyperraft.server.write.GroupWrites.accept` 49.900; `io.hyperraft.server.write.GroupWrites.receipt` 9.963; `UNOBSERVED` 5.291; `io.hyperraft.benchmark.account.AccountCodec.encode` 1.583; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 0.777; `io.hyperraft.server.write.WriteCompletionTracker.submit` 0.547; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.372; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.214; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.037; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.027; `io.hyperraft.server.write.PendingWrites.admit` 0.025; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.022; `io.hyperraft.server.write.WriteResultStripe.accept` 0.019; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.008; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.004 |
| 1.2 🧵🧠 运行时入口→调用入队方法 | 68.788 → 69.530 | 0.742 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 0.714; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.029 |
| 1.3 🧵 调用入队→逐请求出队标记（旧边界） | 69.530 → 75.096 | 5.566 | `UNOBSERVED` 5.566 |
| 1.4 🧵🧠 逐请求出队标记→索引预留 | 75.096 → 79.525 | 4.429 | `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 3.755; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.423; `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.150; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.039; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.028; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.019; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.014 |
| 3.1 🧮🧠 业务计算开始→计算结束 | 125.228 → 131.979 | 6.751 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 6.734; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.010; `io.hyperraft.benchmark.account.AccountComputation.result` 0.005; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.002 |
| 4.1 🧠 计算完成→状态安装完成 | 131.979 → 132.734 | 0.754 | `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.182; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.178; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.172; `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.128; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.078; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.013; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.003 |
| 5.1 🧠 状态安装完成→Apply完成标记 | 132.734 → 137.091 | 4.358 | `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 2.240; `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 1.984; `io.hyperraft.runtime.state.WriteApplication.applied` 0.038; `UNOBSERVED` 0.037; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.024; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.021; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.011; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.003 |
| 5.2 🧵🧠 Apply完成→结果发布 | 137.091 → 137.138 | 0.046 | `UNOBSERVED` 0.046 |
| 5.3 🧵 结果发布→结果线程消费 | 137.138 → 137.343 | 0.205 | `UNOBSERVED` 0.205 |
| 5.4 🧵🧠 结果线程消费→响应决定 | 137.343 → 137.414 | 0.071 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.061; `io.hyperraft.server.write.PendingWrites.drain` 0.005; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.003; `io.hyperraft.server.write.WriteNotice.consumed` 0.002 |
| 5.5 🧵🧠 响应决定→派发开始（含收条清理） | 137.414 → 138.117 | 0.703 | `io.hyperraft.server.write.WriteReceipt.delivery` 0.254; `io.hyperraft.server.write.PendingWrites.finish` 0.161; `io.hyperraft.server.write.WriteReceipt.outcome` 0.134; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.028; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.024; `io.hyperraft.server.write.WriteDeadlines.remove` 0.018; `io.hyperraft.server.write.PendingWrites.drain` 0.015; `io.hyperraft.runtime.state.WriteApplication.close` 0.014; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.012; `io.hyperraft.server.write.WriteReceipt.close` 0.012; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.009; `io.hyperraft.server.write.WriteResultStripe.drain` 0.006; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.005; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.005; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.003; `io.hyperraft.server.write.WriteNotice.close` 0.002 |
| 5.6 🧵🧠 派发开始→调用方观察结果 | 138.117 → 139.907 | 1.790 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 1.273; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.174; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.167; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.047; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.039; `io.hyperraft.observability.metric.ClientObservation.completed` 0.032; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.023; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.017; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.014; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.003 |
| 6.1 🧵 接纳→日志存储开始 | 79.525 → 107.793 | 28.268 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 14.792; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 4.251; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 2.306; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 2.283; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 1.330; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 1.091; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.542; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.460; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.382; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.315; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.113; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.072; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.053; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.039; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.035; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.032; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.032; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.021; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.018; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.016; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.015; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.012; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.010; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.007; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.006; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.006; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.005; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.005; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.004; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.002 |
| 7.1 💾🧵 日志存储开始→持久化标记 | 107.793 → 114.167 | 6.374 | `io.hyperraft.storage.file.DurableFileIo$1.force` 5.742; `io.hyperraft.runtime.replica.StorageWrite$Append.execute` 0.291; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.115; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.058; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.038; `io.hyperraft.storage.log.FileLogStorage.append` 0.031; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.030; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.018; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.017; `io.hyperraft.storage.log.LogSegment.append` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.006; `io.hyperraft.storage.log.FileLogStorage.publish` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 9.1 🧵🧠 接纳→首次发送 | 79.525 → 105.404 | 25.878 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 14.792; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 4.251; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 2.306; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 2.261; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 1.330; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.289; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.191; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.113; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.053; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.046; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.039; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.035; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.032; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.021; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.018; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.016; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.015; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.010; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.008; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.007; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.006; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.006; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.005; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.005; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.004; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.002; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 9.2 🌐💾 首次发送→首 ACK（同第8项） | 105.404 → 117.211 | 11.807 | `UNOBSERVED` 11.807 |
| 9.3 🧵💾 首 ACK→提交派发 | 117.211 → 117.309 | 0.098 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.059; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.029; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.001; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 8.1 🌐 首次发送标记→对端处理入口 | 105.404 → 107.149 | 1.745 | `UNOBSERVED` 1.745 |
| 8.2 🧵 对端处理入口→存储开始 | 107.149 → 107.792 | 0.643 | `UNOBSERVED` 0.643 |
| 8.3 💾🧵 对端存储开始→持久化标记 | 107.792 → 114.032 | 6.239 | `io.hyperraft.storage.file.DurableFileIo$1.force` 4.527; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 1.051; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.354; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.083; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.080; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.048; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.023; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.023; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.017; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.011; `io.hyperraft.storage.log.LogSegment.append` 0.010; `io.hyperraft.storage.log.FileLogStorage.publish` 0.005; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.4 🧵 对端持久化标记→ACK发送 | 114.032 → 114.182 | 0.151 | `UNOBSERVED` 0.151 |
| 8.5 🌐🧵 ACK发送→Leader处理ACK | 114.182 → 117.211 | 3.028 | `UNOBSERVED` 3.028 |
| 10.1 🧵 提交派发→提交任务执行开始 | 117.309 → 117.909 | 0.600 | `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.216; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.150; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.058; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.023; `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 0.015; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.012; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.010; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.010; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.009; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.009; `UNOBSERVED` 0.008; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.007; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.007; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.006; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.006; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.006; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.005; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.004; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.004; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.004; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.004; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.004; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003 |
| 11.1 💾🧠 提交任务执行开始→持久化标记（完整11） | 117.909 → 119.097 | 1.188 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.036; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.052; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.051; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.017; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.runtime.replica.StorageWrite$Commit.execute` 0.009; `io.hyperraft.storage.log.FileLogStorage.commit` 0.005; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 12.3 🧵 持久化标记→Apply之前的回执分界 | 119.097 → 119.236 | 0.139 | `UNOBSERVED` 0.082; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.024; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.006; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.004; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$6` 0.003; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002 |
| 12.4 🧵 最后相关标记→业务开始（可能未等本次回执） | 119.236 → 125.228 | 5.993 | `io.hyperraft.benchmark.account.AccountCodec.decode` 5.350; `UNOBSERVED` 0.616; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.011; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.011; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.004 |
| 8.F1 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 107.792 → 114.032 | 6.239 | `io.hyperraft.storage.file.DurableFileIo$1.force` 4.527; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 1.051; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.354; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.083; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.080; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.048; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.023; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.023; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.017; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.011; `io.hyperraft.storage.log.LogSegment.append` 0.010; `io.hyperraft.storage.log.FileLogStorage.publish` 0.005; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.F2 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 109.603 → 114.032 | 4.429 | `io.hyperraft.storage.file.DurableFileIo$1.write` 3.466; `io.hyperraft.storage.file.DurableFileIo$1.force` 0.708; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.052; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.052; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.033; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.029; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.024; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.019; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.017; `io.hyperraft.storage.log.LogSegment.append` 0.011; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |

提交观察顺序：`CALLBACK_BEFORE_APPLY`；回执−Apply = -5.993 ms，持久化标记−Apply = -6.131 ms。正值表示该观察晚于业务开始，不计为当前请求等待。第12项由 `['10.1', '11.1', '12.3', '12.4']` 分区，完整11.1仍单列。


| 准入的另一种分区视图 | Mean ms |
|---|---:|
| batchDrainToReserved | 4.487 |
| driverToRuntime | 68.788 |
| offerToBatchDrain | 5.508 |
| serverToOffer | 0.742 |
| 观察标记偏移（不可重复相加） | 0.058 |

5.5/5.6 的显式操作视图与上面 self 表是替代分区，不得重复相加。UNOBSERVED 表示该操作探针没有覆盖，不能据此认定整段没执行。

| 子区间 | 操作 | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 66.230 |
| 1.1 | `WRITE_RESULT_RESERVE` | 2.558 |
| 5.5 | `UNOBSERVED` | 0.289 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.037 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.064 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.002 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 0.023 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 0.279 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.005 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.004 |
| 5.6 | `UNOBSERVED` | 1.790 |

### JRAFT / 3

每行标出起止含义与相对请求开始的真实时间。资源图标表示该区间涉及的工作，不按方法名推断瓶颈。这里只能在同一父区间内相加；9.2等于8，8.F是并行对端视图，12.2出现时是完整11.1在请求等待内的替代视图，禁止重复相加。

| 子区间 / 起止与资源 | 开始→结束（相对请求 ms） | 墙钟耗时 ms | 方法自身观察耗时（扣除已观察子调用，ms） |
|---|---:|---:|---|
| 1.1 🧵🧠 调用开始→apply返回或提前接纳 | 0.000 → 4.535 | 4.535 | `UNOBSERVED` 1.546; `io.hyperraft.benchmark.JraftAccountReplica.append` 1.197; `com.alipay.sofa.jraft.core.NodeImpl.apply` 0.888; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.580; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.113; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.107; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.070; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.020; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.013 |
| 1.2 🧵 apply调用后→日志管理器接纳 | 4.535 → 4.535 | 0.000 |  |
| 3.1 🧮🧠 业务计算开始→计算结束 | 26.978 → 27.624 | 0.646 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.588; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.024; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.020; `io.hyperraft.benchmark.account.AccountComputation.result` 0.015 |
| 4.1 🧠 计算完成→状态安装完成 | 27.624 → 30.372 | 2.749 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 1.557; `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.583; `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.504; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.044; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.026; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.020; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.016 |
| 5.1 🧵🧠 安装完成→调用方观察结果（完整5） | 30.372 → 34.457 | 4.084 | `io.hyperraft.benchmark.account.AccountCodec.writeResult` 2.155; `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 0.558; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.430; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.258; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.231; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.216; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.105; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.027; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.027; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.022; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.022; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.020; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.012 |
| 6.1 🧵 接纳→日志存储开始 | 4.535 → 8.533 | 3.998 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 3.772; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.192; `UNOBSERVED` 0.019; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.009; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 7.1 💾🧵 日志存储开始→持久化标记 | 8.533 → 11.141 | 2.608 | `org.rocksdb.RocksDB.write` 1.455; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.945; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.106; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.052; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.037; `UNOBSERVED` 0.013 |
| 9.1 🧵🧠 接纳→首次发送 | 4.535 → 11.630 | 7.096 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 3.772; `UNOBSERVED` 3.116; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.192; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.009; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 9.2 🌐💾 首次发送→首 ACK（同第8项） | 11.630 → 23.052 | 11.422 | `UNOBSERVED` 11.422 |
| 9.3 🧵💾 首 ACK→提交派发 | 23.052 → 23.108 | 0.056 | `UNOBSERVED` 0.056 |
| 8.1 🌐💾 首次发送→首ACK（完整8） | 11.630 → 23.052 | 11.422 | `UNOBSERVED` 11.422 |
| 12.1 🧵 提交派发→FSM业务计算（完整12） | 23.108 → 26.978 | 3.869 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 1.978; `io.hyperraft.benchmark.account.AccountCodec.decode` 1.385; `UNOBSERVED` 0.448; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.038; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.014; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.006 |
| 8.F1 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 21.417 → 21.907 | 0.490 | `org.rocksdb.RocksDB.write` 0.301; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.060; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.045; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.041; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.029; `UNOBSERVED` 0.014 |
| 8.F2 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 20.142 → 22.303 | 2.162 | `org.rocksdb.RocksDB.write` 1.968; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.085; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.037; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.032; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.029; `UNOBSERVED` 0.011 |

5.5/5.6 的显式操作视图与上面 self 表是替代分区，不得重复相加。UNOBSERVED 表示该操作探针没有覆盖，不能据此认定整段没执行。

| 子区间 | 操作 | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 4.535 |

所有原始调用、CPU 与 JVM 重叠保留在 single-summary.json。JVM 同时发生是相关证据，不可加到总耗时，也不能自动当作根因。

## 结论边界与系统性下一步

1、6、9、12 不是四个互不相关的慢函数：接纳更早会改变存储队列和发送批次，提交又依赖持久化投票，State 还依赖可恢复的提交进度。因此先用本次单变量验证真实入口的进展缺陷，再按同一请求关联前序存储任务、发送窗口和提交/State 条件。不要同时重写所有组件后失去归因。零拷贝与直接缓冲只减少部分复制/分配，不能消除这些依赖；本次结果既不能证明设计不可能超过 J，也不能保证最终达到两倍。超越 J 与达到一半延迟是不同门槛。专机、多机、长期容量和额外低负载公平性计时为 NOT RUN。

[Acceptance](acceptance.json) · [Trial increments](stage-increments.json) · [Evidence](evidence.md)
