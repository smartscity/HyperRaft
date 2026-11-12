# 五阶段写入优化：整体、逐步骤与根因

<!-- publication-summary:start -->

## 本轮结论：有小幅改善，还没有超过 JRaft

五个结构改动均已实施；Actions 的 63 组持续负载、12 组冷首笔完成，完整原始包已独立复算。保留旧报告；以下比较均来自本轮同一主机的控制组。

报告日期：2026-11-13（Asia/Singapore）；测量日期：2026-11-12 UTC。生产阶段终点 `64754ff`，测量与共同 Benchmark 为 `2d6bd06`。当前生产、构建和 Benchmark Java 输入一致；后续发布修正只涉及报告与离线工具，工作区原有的无关历史文档修改未参与测量。

| 负载 / 指标 | 改造前 H | 当前 H | JRaft | 当前 H 对改造前 | 当前 H 对 J |
|---|---:|---:|---:|---:|---:|
| fixed-default · Mean (ms) | 20.077 | 19.379 | 12.439 | -3.48% | +55.79% |
| fixed-default · P99 (ms) | 61.032 | 56.489 | 30.054 | -7.44% | +87.96% |
| fixed-default · CPU (ms/request) | 0.646 | 0.641 | 0.403 | -0.76% | +59.19% |
| fixed-default · Heap (KiB/request) | 19.723 | 19.343 | 15.717 | -1.92% | +23.07% |
| fixed-history · Mean (ms) | 12.829 | 12.586 | 7.453 | -1.90% | +68.88% |
| fixed-history · P99 (ms) | 23.637 | 26.712 | 15.623 | +13.01% | +70.98% |
| fixed-history · CPU (ms/request) | 0.400 | 0.392 | 0.241 | -2.03% | +62.84% |
| fixed-history · Heap (KiB/request) | 19.555 | 19.054 | 15.717 | -2.56% | +21.23% |

**不能说五项都提速。** S1 降低了提交排队，但没有兑现整体提速；S2 较一致地改善均值。S3 有负载间取舍。S4 堆分配只减少约 0.36 / 0.46 KiB/请求，普通负载均值几乎不变。S5 普通负载有收益，历史负载的合并均值和 P99 反而变差。完整相邻阶段及三次方向在下文，不能把累积改造当成独立消融。

**第 10 项已经明显改善。** 诊断均值 2.181→0.915 ms，P99 18.178→4.329 ms；逐请求 10+11 也从 3.011→2.084 ms，因此不只是探针把时间移到第 11 项。第 1 项从调用入队到整批被取走仍需 4.003 ms，含入队/取出工作。第 9 项的主要差额在首次发送前：H 7.970、J 2.939 ms。

**但不能把第 9 项当成全程唯一问题。** 诊断中 9 多 6.001 ms，12 少 5.957 ms，接纳到业务开始只差 0.043 ms。诊断全程净差 26.643 ms，其中结果返回的第 5 项差 22.763 ms，约占 85.44%。这定位了带探针运行的差额；不能把它直接分摊到无 agent 全程差 6.940 ms。

![诊断全程的互斥顺序分区](sequential.zh-CN.svg)

[本轮逐点根因、物理次数与下一步](findings.zh-CN.md) · [最终验收与图形证据](publication/qualification.json)

下面保留全部 1～12、子步骤和冷首笔调用明细。CPU/堆分配是全进程指标；本轮不是跨机器容量或生产 SLA，也没有证明 zero-copy / zero-GC。

<!-- publication-summary:end -->

本报告来自同一轮 63 组持续负载和 12 组冷首笔。完整运行状态、源码与原始记录见证据；报告生成本身不是又一次测量。

三副本在同一 JVM，使用共享 GitHub Actions 主机。两边从嵌入式入口提交相同账户业务并等待真实 Apply 结果；复制为 Aeron 与 Bolt/TCP。这是实现对比，不能视为专机容量、跨机器 RTT 或生产 SLA。

文中的“协议线程”指负责推进 Raft 的线程：接纳请求、处理 ACK 和存储完成回执、检查能否提交。“状态机线程”执行提交后的业务计算；“存储线程”执行日志与提交信息的持久化。

[GitHub Actions](https://github.com/smartscity/HyperRaft/actions/runs/43258599799) · [Evidence](evidence.md) · [Raw pooled stages](pooled-stages.json) · [Raw fixed work](pooled-fixed.json)

| Checkpoint | Source commit |
|---|---|
| before | `814266c02da33b738078fe6ee0e929b190d058f4` |
| r5 | `2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa` |
| s1 | `a33b9bc95529cc23acc1649ca4722711421b7592` |
| s2 | `ac5871fad94f87af3911dc49787e1b423773b645` |
| s3 | `3a8def2266e4d31fa7cd2ddae7021e495fcb9d83` |
| s4 | `5ac24970817dc5b032bfdbf5994fbddc0b92acf7` |

参数：1 Group / 3 副本；W1；32 条/批；49,152 bytes/RPC；JRaft 1.4.1 applyBatch=32、pipeline=true、sync=true、syncMeta=true、Disruptor=4096。每个版本、负载重复 3 次，轮换运行次序。

## 总：先看无 agent 的全程和资源成本

每个负载合并 3 × 4096 条原始请求，512 条预热；history 另有 4096 条历史数据。P99/P99.9 从合并请求重新计算；TPS = 总请求 / 三轮实际时长。CPU 与分配是整个进程的增量除以请求数，包括驱动、三副本和后台线程，不能分摊成某个步骤。GC 是计数/累计时间；零次不等于零分配，也不证明 zero GC。

固定负载没有 Java agent 或阶段探针，但 `benchmark.observe=true` 的生产观测计数仍开启，结果包含这部分成本。512 条预热使用同一 JVM 内的独立 fleet，计时 fleet 会重建；history 的 4096 条历史在物理/资源计数基线前写入，不能据此说 JIT、GC 或新 fleet 的初始化影响已被预热完全消除。

`allocatedBytes` 来自 JVM ThreadMXBean 的线程累计堆分配计数；不包含保留的 direct buffer、native 内存或 mmap。S4 的堆分配即使下降，也不能据此宣称总内存零分配或 zero GC；应另看直接内存与映射资源生命周期。

| Workload | Variant | TPS | Mean / P99 ms | P99.9 ms | CPU ms/request | Allocated KiB/request | GC count / ms |
|---|---|---:|---:|---:|---:|---:|---:|
| fixed-default | H_BEFORE | 2944.1 | 20.077 / 61.032 | 95.435 | 0.646 | 19.723 | 6.000 / 176.000 |
| fixed-default | H_AFTER | 2983.3 | 19.379 / 56.489 | 70.032 | 0.641 | 19.343 | 6.000 / 137.000 |
| fixed-default | JRAFT | 4815.0 | 12.439 / 30.054 | 47.307 | 0.403 | 15.717 | 6.000 / 64.000 |

**fixed-default：** 当前 H 对旧 H：Mean -0.698 ms / -3.48%，P99 -4.543 ms / -7.44%；当前 H 对 J：Mean +6.940 ms / +55.79%，P99 +26.435 ms / +87.96%。

| Workload | Variant | TPS | Mean / P99 ms | P99.9 ms | CPU ms/request | Allocated KiB/request | GC count / ms |
|---|---|---:|---:|---:|---:|---:|---:|
| fixed-history | H_BEFORE | 4741.1 | 12.829 / 23.637 | 26.053 | 0.400 | 19.555 | 6.000 / 32.000 |
| fixed-history | H_AFTER | 4810.6 | 12.586 / 26.712 | 34.131 | 0.392 | 19.054 | 6.000 / 37.000 |
| fixed-history | JRAFT | 8014.1 | 7.453 / 15.623 | 27.587 | 0.241 | 15.717 | 3.000 / 19.000 |

**fixed-history：** 当前 H 对旧 H：Mean -0.244 ms / -1.90%，P99 +3.075 ms / +13.01%；当前 H 对 J：Mean +5.133 ms / +68.88%，P99 +11.089 ms / +70.98%。

### 逐次重复，保留波动

| Workload | Variant | Trial | TPS | Mean / P99 ms |
|---|---|---:|---:|---:|
| fixed-default | H_BEFORE | 1 | 2994.4 | 19.815 / 51.978 |
| fixed-default | H_S1 | 1 | 2898.6 | 20.849 / 68.957 |
| fixed-default | H_S2 | 1 | 3041.2 | 20.050 / 66.436 |
| fixed-default | H_S3 | 1 | 3112.1 | 19.026 / 59.958 |
| fixed-default | H_S4 | 1 | 2984.0 | 19.907 / 62.308 |
| fixed-default | H_AFTER | 1 | 3122.4 | 19.149 / 54.139 |
| fixed-default | JRAFT | 1 | 5460.7 | 10.871 / 27.531 |
| fixed-default | H_S4 | 2 | 3163.8 | 18.992 / 51.600 |
| fixed-default | JRAFT | 2 | 4451.1 | 13.717 / 31.143 |
| fixed-default | H_S3 | 2 | 2952.4 | 20.348 / 60.207 |
| fixed-default | H_BEFORE | 2 | 3089.9 | 19.196 / 85.827 |
| fixed-default | H_AFTER | 2 | 2999.8 | 18.976 / 67.087 |
| fixed-default | H_S1 | 2 | 2903.8 | 20.563 / 80.704 |
| fixed-default | H_S2 | 2 | 2999.4 | 19.593 / 84.588 |
| fixed-default | H_AFTER | 3 | 2841.0 | 20.011 / 53.638 |
| fixed-default | H_S2 | 3 | 3085.6 | 19.205 / 55.448 |
| fixed-default | JRAFT | 3 | 4645.6 | 12.729 / 39.435 |
| fixed-default | H_S1 | 3 | 3097.1 | 19.101 / 58.453 |
| fixed-default | H_S3 | 3 | 2817.6 | 21.028 / 69.690 |
| fixed-default | H_S4 | 3 | 2778.0 | 21.476 / 61.658 |
| fixed-default | H_BEFORE | 3 | 2767.0 | 21.220 / 58.946 |
| fixed-history | H_BEFORE | 1 | 5279.3 | 11.710 / 19.842 |
| fixed-history | H_S1 | 1 | 4612.6 | 13.314 / 25.802 |
| fixed-history | H_S2 | 1 | 4740.8 | 12.995 / 24.122 |
| fixed-history | H_S3 | 1 | 4997.6 | 12.329 / 23.295 |
| fixed-history | H_S4 | 1 | 4830.6 | 12.584 / 23.521 |
| fixed-history | H_AFTER | 1 | 4923.1 | 12.445 / 27.965 |
| fixed-history | JRAFT | 1 | 7657.0 | 7.816 / 22.822 |
| fixed-history | H_S4 | 2 | 5259.2 | 11.604 / 19.635 |
| fixed-history | JRAFT | 2 | 7922.6 | 7.528 / 15.671 |
| fixed-history | H_S3 | 2 | 4694.5 | 13.029 / 25.218 |
| fixed-history | H_BEFORE | 2 | 4545.7 | 13.490 / 24.674 |
| fixed-history | H_AFTER | 2 | 4698.5 | 12.682 / 23.684 |
| fixed-history | H_S1 | 2 | 4768.9 | 12.565 / 24.148 |
| fixed-history | H_S2 | 2 | 4630.2 | 13.128 / 21.677 |
| fixed-history | H_AFTER | 3 | 4815.5 | 12.630 / 22.267 |
| fixed-history | H_S2 | 3 | 4624.7 | 13.081 / 24.214 |
| fixed-history | JRAFT | 3 | 8509.4 | 7.013 / 12.849 |
| fixed-history | H_S1 | 3 | 4499.5 | 13.649 / 25.791 |
| fixed-history | H_S3 | 3 | 4691.0 | 12.957 / 25.613 |
| fixed-history | H_S4 | 3 | 4645.1 | 13.107 / 30.982 |
| fixed-history | H_BEFORE | 3 | 4477.1 | 13.288 / 24.035 |

## 五个阶段：哪一步改善，哪一步退步

这是依次累积的改造：改造前 → S1 → S2 → S3 → S4 → 最终版。每行比较相邻两个版本，负的延迟/CPU/分配差额表示减少，正的 TPS 差额表示增加。它能说明“在已有改造上加这一阶段”的效果；不是各改动单独开关的消融，交互与其他顺序的效果仍 UNKNOWN。三次重复不能证明任意负载都成立。

“下降次数”按相同负载、相同重复编号比较相邻版本，保留 3 次 JVM 运行的方向，避免只看合并均值就认定稳定受益。它不是显著性检验；6144/12288 条请求共享批次、线程和同一次 JVM，不能当作同样数量的独立实验。逐次差额见 [stage-increments.json](stage-increments.json)。

S3 同时修正每轮实际上限：旧实现先处理普通收件队列，可接纳 1 批，随后循环再接纳最多 4 批，合计可达 5 批；新预算总上限是 4 批。处理混合队列时，即使只取出对端消息或控制命令，也保守消耗一次写入接纳机会，不回补。这是有限公平调度的结构变化，不能声称所有参数完全没变；请结合下方实际批大小、1/9 及无 agent CPU 判断收益或退步。

S3 另有一个计时分类修正：S2 先在存储线程重新检查任期与本地日志位置，检查完才记录“开始执行提交任务”（`COMMIT_IO_BEGIN`），所以检查耗时被放进第 10 项。S3 把标记前移到任务开始，这段检查耗时从 10 移到 11，工作并没有消失。基线版本没有这次重复检查。比较 S2→S3 时，要同时看每个请求的 10+11 总耗时与无 agent 全程，不能只看 10 下降或 11 上升；下表的合计分位数也从逐请求总耗时重新计算。

S4 把一部分编码工作交给网络线程。H 的 `SENT` 标记在 `peers.replicate` 返回后记录：旧实现先同步完成外层编码；S4 先准备并入队，由网络线程 poll 执行 `writeTo`。部分成本可能从 9A 移入 8.1；网络线程也可能抢先执行，因此不是全部或固定比例的搬移。比较 S3→S4，要同时看 8.1、第 9 项整体，以及无 agent 的全程、CPU 和堆分配，不能只凭 9A 下降认定收益。

S5 有两种合并：多个尚未开始执行、同任期且递增的提交目标可一起持久化最高位置；若旁边还有兼容的后续日志写入，可把这批日志与已落盘前缀的提交位置一起发布。开始执行后不再升级目标；没有后续日志也会独立完成提交。每个原请求仍保留独立回执并按原顺序收取。一个较早的回执可能唤醒状态机，让它先处理已经持久化的最高位置，因此“业务先执行，自己的提交回执稍后收取”是合法顺序，新的第12子项会单独标明。

| Stage | Change | Workload | Δ Mean ms | Δ P99 ms | Mean / P99 下降次数 | Δ TPS | Δ CPU ms/request | Δ allocated KiB/request |
|---|---|---|---:|---:|---:|---:|---:|---:|
| S1 H_BEFORE → H_S1 | 立即启动空闲提交消费者 | fixed-default | +0.094 | +14.880 | 1/3 · 2/3 | +19.6 | -0.003 | +0.013 |
| S1 H_BEFORE → H_S1 | 立即启动空闲提交消费者 | fixed-history | +0.347 | +2.101 | 1/3 · 1/3 | -116.7 | +0.009 | +0.033 |
| S2 H_S1 → H_S2 | 磁盘进度与提交回执回收解耦 | fixed-default | -0.555 | -7.385 | 2/3 · 2/3 | +78.0 | -0.006 | -0.325 |
| S2 H_S1 → H_S2 | 磁盘进度与提交回执回收解耦 | fixed-history | -0.108 | -2.196 | 2/3 · 3/3 | +40.2 | -0.002 | +0.047 |
| S3 H_S2 → H_S3 | 分配每轮推进机会并主动唤醒 | fixed-default | +0.518 | -5.409 | 1/3 · 2/3 | -85.8 | +0.012 | +0.326 |
| S3 H_S2 → H_S3 | 分配每轮推进机会并主动唤醒 | fixed-history | -0.297 | +1.416 | 3/3 · 1/3 | +125.5 | -0.011 | -0.175 |
| S4 H_S3 → H_S4 | 复用传输编码缓冲 | fixed-default | -0.009 | -2.187 | 1/3 · 2/3 | +11.0 | -0.006 | -0.359 |
| S4 H_S3 → H_S4 | 复用传输编码缓冲 | fixed-history | -0.340 | -1.464 | 1/3 · 1/3 | +108.3 | -0.010 | -0.455 |
| S5 H_S4 → H_AFTER | 合并待提交位置，并复用兼容日志持久化 | fixed-default | -0.746 | -4.442 | 3/3 · 2/3 | +16.4 | -0.002 | -0.035 |
| S5 H_S4 → H_AFTER | 合并待提交位置，并复用兼容日志持久化 | fixed-history | +0.154 | +3.217 | 2/3 · 1/3 | -87.8 | +0.006 | +0.049 |

下面是诊断请求的阶段差额，含 agent 成本；不能用它替代无 agent 全程效果。

| Stage | Δ 1 Mean / P99 ms | Δ 9 Mean / P99 ms | Δ 10 Mean / P99 ms | Δ 10+11 Mean / P99 ms | Δ 12 Mean / P99 ms |
|---|---:|---:|---:|---:|---:|
| S1 | +0.054 / -12.876 | +0.131 / -0.764 | -0.826 / -11.425 | -0.781 / -11.785 | -0.970 / -14.095 |
| S2 | -0.201 / +2.941 | -1.187 / -8.626 | -0.094 / -0.449 | -0.191 / +0.796 | -1.026 / -11.180 |
| S3 | -1.238 / -7.446 | -0.452 / +0.734 | -0.044 / +0.987 | -0.001 / -0.579 | -0.083 / +4.288 |
| S4 | +0.975 / +8.929 | +1.855 / +2.256 | +0.306 / +0.226 | +0.298 / +0.624 | +1.023 / -9.851 |
| S5 | -0.358 / +8.833 | -1.447 / +4.967 | -0.608 / -3.187 | -0.252 / -1.660 | -0.631 / +10.324 |

## 总：核心资源位置的左右对照

![核心资源位置耗时](overview.zh-CN.svg)

上述图来自每个版本 3 × 2048 条诊断请求。每项标出自己的 Mean/P99，不能相加分位数。1～5 是全程的顺序分区，等价路径仍为 1→9→12→3→4→5；2 = 9 + 12；9 包含 8 并与 6/7 重叠。12 只计 10/11 在请求等待内的部分：若 Apply 早于持久化完成标记，完整 11 的尾部会延伸到 12 之后；晚到标记单列，不能算成请求还在等待。完整 10/11 与父 12 的原始计时都保留。最终版融合存储命令时，7 与 11 也可能覆盖同一物理工作，禁止把它们相加当磁盘总耗时。J 的 10/11 是结构性 N/A，不是零。🧵=线程交接/排队，💾=持久化，🌐=传输及对端，🧠=内存，🧮=计算；JVM 尖峰需要具体同线程停顿证据，图标不是归因证明。

```mermaid
flowchart LR
  subgraph H[HyperRaft]
    direction TB
    H1["1. 🧵 接纳与排队<br/>5.099 ms Mean / 44.915 ms P99"]
    H3["3. 🧮 业务计算<br/>0.063 ms Mean / 1.026 ms P99"]
    H4["4. 🧠 安装状态<br/>0.055 ms Mean / 0.865 ms P99"]
    H5["5. 🧵 返回业务结果<br/>22.896 ms Mean / 142.893 ms P99"]
    H6["6. 🧵 日志存储排队<br/>2.619 ms Mean / 13.647 ms P99"]
    H7["7. 💾 日志持久化<br/>2.515 ms Mean / 12.632 ms P99"]
    H8["8. 🌐 对端排队、落盘与 ACK<br/>11.958 ms Mean / 38.178 ms P99"]
    H9["9. 🧵 发送与持久化多数派<br/>20.713 ms Mean / 54.319 ms P99"]
    H10["10. 🧵 提交存储排队<br/>0.915 ms Mean / 4.329 ms P99"]
    H11["11. 💾 提交持久化<br/>1.169 ms Mean / 5.110 ms P99<br/>完整11；晚标记尾部可超出12"]
    H12["12. 🧵 提交派发至业务开始<br/>9.951 ms Mean / 52.083 ms P99"]
    H1 --> H9 --> H12 --> H3 --> H4 --> H5
    H9 -. "包含" .-> H8
    H9 -. "重叠" .-> H6 --> H7
    H12 -. "仅请求等待内的部分" .-> H10 --> H11
    H7 -. "融合任务可重叠；不可相加" .-> H11
  end
  subgraph J[JRaft]
    direction TB
    J1["1. 🧵 接纳与排队<br/>1.194 ms Mean / 7.963 ms P99"]
    J3["3. 🧮 业务计算<br/>0.106 ms Mean / 3.488 ms P99"]
    J4["4. 🧠 安装状态<br/>0.079 ms Mean / 2.434 ms P99"]
    J5["5. 🧵 返回业务结果<br/>0.134 ms Mean / 3.527 ms P99"]
    J6["6. 🧵 日志存储排队<br/>0.885 ms Mean / 8.199 ms P99"]
    J7["7. 💾 日志持久化<br/>1.488 ms Mean / 6.487 ms P99"]
    J8["8. 🌐 对端排队、落盘与 ACK<br/>11.684 ms Mean / 31.211 ms P99"]
    J9["9. 🧵 发送与持久化多数派<br/>14.712 ms Mean / 39.866 ms P99"]
    J10["10. 🧵 提交存储排队<br/>N/A"]
    J11["11. 💾 提交持久化<br/>N/A"]
    J12["12. 🧵 提交派发至业务开始<br/>15.908 ms Mean / 67.768 ms P99"]
    J1 --> J9 --> J12 --> J3 --> J4 --> J5
    J9 -. "包含" .-> J8
    J9 -. "重叠" .-> J6 --> J7
  end
  H ~~~ J
```

[Mermaid source](flow.zh-CN.mmd) · [SVG](flow.zh-CN.svg)

## 分：1～12 每个位置

### 1. 准入等待

<!-- position-evidence:1:start -->
**本轮实测重点。** 修正后的“调用入队→整批取出”仍为 4.003 ms，占父项 78.51%，但包含入队/取出执行，不能全叫纯排队。观察标记偏移仅 0.172 ms。当前已取消单 APPEND 限制；需要改的是实际准入机会与 ACK/控制消息的竞争，不是再加空唤醒。详见逐点归因。
<!-- position-evidence:1:end -->

**请求在做什么、等谁。** 请求从调用方进入有界队列，再等协议线程取走这一批、检查请求并预留日志索引。

| H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms | H final − J Mean | H final − before Mean |
|---:|---:|---:|---:|---:|
| 5.867 / 44.533 | 5.099 / 44.915 | 1.194 / 7.963 | +3.905 ms / +327.02% | -0.768 ms / -13.09% |

**哪里好、哪里不好。** 当前均值比旧版降低，P99 比旧版增加。与 J 相比，均值增加；差额包含下述口径限制。

**为什么。** 请求先入有界队列，再由唯一协议线程 检查并预留索引。这个线程 还负责 ACK、存储回执和提交检查，接纳机会要与这些工作共享。J 的 Apply 消费者也攒批，但复制器和磁盘消费者独立推进；它仍有锁、队列容量和调度等待。J 第 1 项结束在日志管理器入口，比 H 的索引预留终点更早，因此不能把全部差额归为协议线程忙。H 已能在前批落盘期间接纳后批，旧的“只能有一个 APPEND”解释不适用。

**证据状态。** 上述机制来自源码；它对本项跨引擎差额的独立贡献仍未完全隔离。

**下一步怎么改。** 看新版入队→共同出队与出队→预留两段。若前者仍高，关联已入队 ACK/APPEND、每轮机会和控制屏障；若后者高，拆索引预留与探针循环。增加预算必须同时检查其他 Group 公平性。

**已尝试与排除范围。** S3 实施每类工作保留机会、交替小批与主动唤醒；实际增量见 S2→S3。schema 2 只修正出队观察，不是生产优化。旧版“单独唤醒没有稳定收益”不能排除这次组合；更大轮次预算未独立测试。

[源码或计时归属](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java) · [raw](pooled-stages.json) · `admission`

### 2. 接纳至 Apply（9+12）

<!-- position-evidence:2:start -->
**本轮实测重点。** 9 比 J 多 6.001 ms，但 12 少 5.957 ms；本项仅多 0.043 ms。不能把第 9 项单独的差额当成整个共识加 Apply 等待的差额。
<!-- position-evidence:2:end -->

**请求在做什么、等谁。** 日志已经接纳，业务还没开始；请求在等复制、持久化以及业务执行线程接手。

| H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms | H final − J Mean | H final − before Mean |
|---:|---:|---:|---:|---:|
| 33.452 / 124.278 | 30.664 / 96.692 | 30.620 / 90.869 | +0.043 ms / +0.14% | -2.789 ms / -8.34% |

**哪里好、哪里不好。** 当前均值比旧版降低，P99 比旧版降低。与 J 相比，均值增加；差额包含下述口径限制。

**为什么。** 这不是单独干活的步骤，而是从接纳到 Apply 的总等待；它恰好被第 9 和第 12 项分开。

**证据状态。** 计时关系已确认。

**下一步怎么改。** 优先解决 9 与 12 中最大的独占分区，避免把等待移到另一项后宣称提速。

**已尝试与排除范围。** 本轮通过 9 和 12 的五阶段顺序改造改变该总区间；没有单独“优化第 2 项”的操作。相邻增量可测，交互仍 UNKNOWN。

[源码或计时归属](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/scripts/benchmark/normal_stage_analysis.py) · [raw](pooled-stages.json) · `consensus_apply`

### 3. 业务计算

<!-- position-evidence:3:start -->
**本轮实测重点。** 当前 H 为 0.063 ms，J 为 0.106 ms；本轮没有修改账户算法。H 在这组诊断里更快，但究竟是 CPU、缓存、JIT 还是暂停差异，仍 UNKNOWN，不能给网络改造记业务算法收益。
<!-- position-evidence:3:end -->

**请求在做什么、等谁。** 状态机线程正在执行这笔账户业务的计算。

| H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms | H final − J Mean | H final − before Mean |
|---:|---:|---:|---:|---:|
| 0.068 / 1.036 | 0.063 / 1.026 | 0.106 / 3.488 | -0.044 ms / -40.98% | -0.005 ms / -7.70% |

**哪里好、哪里不好。** 当前均值比旧版降低，P99 比旧版降低。与 J 相比，均值降低；差额包含下述口径限制。

**为什么。** 两边执行同一账户算法；墙钟差额没有独立区分 CPU、缓存、JIT、分配和暂停。

**证据状态。** 差额根因 UNKNOWN；不能从墙钟直接认定 CPU 或 GC。

**下一步怎么改。** 先用完整调用 CPU/分配与 JIT 证据定位，再考虑业务数据结构；普通写入仍在提交后计算。

**已尝试与排除范围。** 本轮没有换账户算法或把计算挪到提交前。阶段间这里的变化只能先记为运行上下文变化，不能说算法加速或退步。业务算法专门消融为 NOT_RUN。

[源码或计时归属](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountComputation.java) · [raw](pooled-stages.json) · `compute`

### 4. 状态安装

<!-- position-evidence:4:start -->
**本轮实测重点。** H 比 J 快，但 H 自身均值从 0.048 增到 0.055 ms。改动没有增加账户状态安装工作；这点微小变化尚未独立归因，不据此提出新的状态结构改造。
<!-- position-evidence:4:end -->

**请求在做什么、等谁。** 计算已经完成，状态机正在把结果安装为新的内存业务状态。

| H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms | H final − J Mean | H final − before Mean |
|---:|---:|---:|---:|---:|
| 0.048 / 0.837 | 0.055 / 0.865 | 0.079 / 2.434 | -0.025 ms / -31.11% | +0.007 ms / +13.74% |

**哪里好、哪里不好。** 当前均值比旧版增加，P99 比旧版增加。与 J 相比，均值降低；差额包含下述口径限制。

**为什么。** 两边安装相同业务状态。短方法里出现长尾不等于业务变复杂，需要同线程与具体分配证据。

**证据状态。** 差额根因 UNKNOWN；不能从墙钟直接认定 CPU 或 GC。

**下一步怎么改。** 只在发现重复复制或分配时更改状态结构；同时验证快照一致性和历史大小。

**已尝试与排除范围。** 本轮没有简化账户历史或跳过状态安装。单独更换业务状态结构为 NOT_RUN；已有结果不能排除缓存、JIT 或暂停。

[源码或计时归属](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountStateMachine.java) · [raw](pooled-stages.json) · `install`

### 5. 结果交付

<!-- position-evidence:5:start -->
**本轮实测重点。** 诊断差额 22.763 ms 占该样本全程净差的 85.44%。源码仍有“整批 Apply 后通知”和“本轮收条准备完才派发”两道门槛；各自份额未单独测到。J 本次适配器逐条完成结果，会把更多前序业务工作放进下一请求的 12；两边都返回真实结果。见结果依赖图，不能把 85.44% 套到无 agent 全程。
<!-- position-evidence:5:end -->

**请求在做什么、等谁。** 业务已经 Apply 完成，但调用方还没收到结果；这里等通知、收条清理和结果派发。

| H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms | H final − J Mean | H final − before Mean |
|---:|---:|---:|---:|---:|
| 26.755 / 165.407 | 22.896 / 142.893 | 0.134 / 3.527 | +22.763 ms / +17031.85% | -3.859 ms / -14.42% |

**哪里好、哪里不好。** 当前均值比旧版降低，P99 比旧版降低。与 J 相比，均值增加；差额包含下述口径限制。

**为什么。** 两边都返回真实计算结果。H 在 Apply 后通知结果分区，再做收条清理与派发；J 在 FSM 回调里完成 Future。H 多了有意隔离业务回调的线程交接，已不轮询提交/Apply。

**证据状态。** 上述机制来自源码；它对本项跨引擎差额的独立贡献仍未完全隔离。

**下一步怎么改。** 用冷首笔 5.1～5.6 区分通知、等待消费、清理和派发。只优化最大的独占段，保留超时、失败和任期检查。

**已尝试与排除范围。** 主动 Apply 通知和结果分区已在 基线版本中，不是 S1～S5 的新增收益。此次未删除收条清理、超时或失败回执；更换业务回调线程策略为 NOT_RUN。

[源码或计时归属](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-server/src/main/java/io/hyperraft/server/write/WriteResultStripe.java) · [raw](pooled-stages.json) · `delivery`

### 6. 存储任务排队

<!-- position-evidence:6:start -->
**本轮实测重点。** H 2.619 ms、J 0.885 ms，差 1.734 ms。这里是日志任务开始前的窗口，并非磁盘服务。H 仍共享 FIFO 物理存储消费者；后续工作可能排在 APPEND 或 COMMIT 后面。S5 没有取消这条串行执行链，各命令造成的排队份额尚未独立统计。
<!-- position-evidence:6:end -->

**请求在做什么、等谁。** 日志已经接纳，但存储线程还没开始这批写入；这里等存储任务准备和队列里的前序工作。

| H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms | H final − J Mean | H final − before Mean |
|---:|---:|---:|---:|---:|
| 2.708 / 16.268 | 2.619 / 13.647 | 0.885 / 8.199 | +1.734 ms / +196.04% | -0.089 ms / -3.30% |

**哪里好、哪里不好。** 当前均值比旧版降低，P99 比旧版降低。与 J 相比，均值增加；差额包含下述口径限制。

**为什么。** 接纳后还可能有旧存储任务在前面；自主消费者按 FIFO 执行，不能越过依赖。J 也有日志落盘队列。

**证据状态。** 上述机制来自源码；它对本项跨引擎差额的独立贡献仍未完全隔离。

**下一步怎么改。** 对照真实物理批大小、队列深度与 I/O 服务；合批有上限且需检查低负载尾部。

**已尝试与排除范围。** S1 让空闲 COMMIT 立即启动，S3 改变协议线程取工作的节奏，S5 合并兼容任务；它们都可能改变后续 APPEND 的队列。按实际批大小和相邻增量评价，不能把移到此处的等待算成消失。

[源码或计时归属](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/OrderedStorageQueue.java) · [raw](pooled-stages.json) · `storage_queue`

### 7. Leader 日志持久化

<!-- position-evidence:7:start -->
**本轮实测重点。** H 的数据 force 后还有恢复元数据发布，J 使用同步 RocksDB WriteBatch。S5 的真实三副本总 force 仅减少 2.41% / 4.12%，DATA force 没有减少。已有收益是部分元数据次数下降，不能解释成整个日志写盘被消除；J 没有等价物理次数计数，保留 N/A。
<!-- position-evidence:7:end -->

**请求在做什么、等谁。** 存储线程正在写这一批日志，并把恢复所需的信息强制持久化。

| H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms | H final − J Mean | H final − before Mean |
|---:|---:|---:|---:|---:|
| 2.918 / 12.351 | 2.515 / 12.632 | 1.488 / 6.487 | +1.027 ms / +68.99% | -0.404 ms / -13.84% |

**哪里好、哪里不好。** 当前均值比旧版降低，P99 比旧版增加。与 J 相比，均值增加；差额包含下述口径限制。

**为什么。** H 先同步日志数据，再发布可恢复的元数据；J 同步 RocksDB WriteBatch。零拷贝或换传输不能消除 force。最终兼容融合只共享可共享的元数据发布，不允许业务在持久化前成功。

**证据状态。** 上述机制来自源码；它对本项跨引擎差额的独立贡献仍未完全隔离。

**下一步怎么改。** 对照每批数据/元数据 force 次数与恢复门禁，不能用关闭同步换数字。

**已尝试与排除范围。** 活跃句柄和元数据 journal 已在 基线版本中。此次 S5 才新增兼容发布合并；它的增量是 S4→最终版。关闭 force、放松恢复约定都未实施，也不是可接受的提速方案。

[源码或计时归属](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java) · [raw](pooled-stages.json) · `storage_io`

### 8. 首次发送至 ACK

<!-- position-evidence:8:start -->
**本轮实测重点。** 整段 H/J 仅差 0.274 ms。H 内部 5.280 ms 在 ACK 回程及 Leader 消费、2.947 ms 在首 ACK 对端持久化、2.929 ms 在出站到接收；这些是完整路径中的位置，不是纯网络 RTT。J 缺少同口径首 ACK 子项，不能宣称哪一种网络协议独占解释差距。
<!-- position-evidence:8:end -->

**请求在做什么、等谁。** Leader 已经首次发送，正在等对端接收、落盘、返回 ACK，并处理这个 ACK。

| H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms | H final − J Mean | H final − before Mean |
|---:|---:|---:|---:|---:|
| 11.836 / 34.588 | 11.958 / 38.178 | 11.684 / 31.211 | +0.274 ms / +2.35% | +0.122 ms / +1.03% |

**哪里好、哪里不好。** 当前均值比旧版增加，P99 比旧版增加。与 J 相比，均值增加；差额包含下述口径限制。

**为什么。** 这段含网络、对端排队/落盘、ACK 回程和 Leader 消费；不是纯网络 RTT。首 ACK 来自哪个对端必须由身份关联确认，不能拿所有对端均值替代。

**证据状态。** 上述机制来自源码；它对本项跨引擎差额的独立贡献仍未完全隔离。

**下一步怎么改。** 先按首 ACK 路径分解，再改占比最大的对端排队、落盘或 ACK 消费；缺少身份时保留 UNKNOWN。

**已尝试与排除范围。** S4 改编码/发送缓冲，S3 也影响对端与 ACK 处理，S5 影响存储。相邻版本可观察增量，但不能从整个 8 的变化独占归因给网络；单独换网络协议为 NOT_RUN。

[源码或计时归属](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/scripts/benchmark/normal_path_breakdown.py) · [raw](pooled-stages.json) · `replication`

### 9. 接纳至提交派发

<!-- position-evidence:9:start -->
**本轮实测重点。** 本项差额的 83.85% 在首次发送前。落盘标记后还有 3.862 ms，其中协议线程活跃区间重叠 3.474 ms；不是单纯“线程没调度”。互斥记账中，上一批 ACK 已入队未被消费有 0.840 ms。优先验证有效 ACK 后先推进已有待发批次，同时检查 1、12 和无 agent 全程。
<!-- position-evidence:9:end -->

**请求在做什么、等谁。** 请求已接纳；先等首次发送，再等持久化多数派，最后等提交任务被派发。

| H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms | H final − J Mean | H final − before Mean |
|---:|---:|---:|---:|---:|
| 21.814 / 55.753 | 20.713 / 54.319 | 14.712 / 39.866 | +6.001 ms / +40.79% | -1.101 ms / -5.05% |

**哪里好、哪里不好。** 当前均值比旧版降低，P99 比旧版降低。与 J 相比，均值增加；差额包含下述口径限制。

**为什么。** H 与 J 都能从已接纳的内存日志发复制。H 提交仍要求 Leader 本地持久化及多数派；J 按各副本持久化投票，三副本中两个 Follower 可构成多数派，不要求每次都含 Leader 本地磁盘票。两边都要执行 Apply 并返回真实结果。慢可以发生在发前、等 ACK 或 ACK 回来后到提交派发三个不同位置；9A/9B/9C 必须分别看。H 的 `SENT` 在复制调用返回后记录，S4 将外层编码交给网络线程，部分成本可能从 9A 转入 8.1；网络线程可抢先执行，转移量并不固定。因此 S3→S4 的 9A 降低要与 8.1、整个 9 及无 agent 全程、CPU、堆分配一起判断。

**证据状态。** 上述机制来自源码；它对本项跨引擎差额的独立贡献仍未完全隔离。

**下一步怎么改。** 9A 查窗口与发送准备，9B 查首 ACK 路径，9C 查本地持久化/多数派条件及提交信用。不得把所有未执行时间笼统叫调度。

**已尝试与排除范围。** 内存前缀复制已在 基线版本中。S2 去掉“旧提交回执未收取就不能继续提交”的耦合，S3 分配协议线程的处理机会，S4 改发送准备；分别检查 9C、9A/9C 和 9A。没有提前多数派或放宽持久化条件。

[源码或计时归属](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java) · [raw](pooled-stages.json) · `commit_ready`

### 10. commit 任务排队

<!-- position-evidence:10:start -->
**本轮实测重点。** 均值已经下降 58.04%，P99 从 18.178 降到 4.329 ms。S5 相邻增量让本项少 0.608 ms，但 11 多 0.356 ms，合计净少 0.252 ms。空闲 COMMIT 现在立即启动；剩余等待不能再归因于“故意等 owner 整轮结束”。
<!-- position-evidence:10:end -->

**请求在做什么、等谁。** H 的提交任务已经派发，正在排队等存储线程开始执行；J 没有同口径的独立任务。

| H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms | H final − J Mean | H final − before Mean |
|---:|---:|---:|---:|---:|
| 2.181 / 18.178 | 0.915 / 4.329 | N/A | N/A | -1.266 ms / -58.04% |

**哪里好、哪里不好。** 当前均值比旧版降低，P99 比旧版降低。J 没有等价步骤，不能直接计算快慢差额。

**为什么。** H 把提交进度持久化，必须排在所依赖的日志之后；J 普通路径没有对应的独立提交位置写盘任务。H 队列里的等待是真实工作依赖及消费者调度，不是 J 漏测。

**证据状态。** 额外持久化约定已确认；具体排队来源仍需逐任务关联。

**下一步怎么改。** 检查提交入队到真正执行，以及前面的 APPEND 服务；单独看 S1 启动、S2 回执、S5 合并的相邻增量，保留空闲独立 flush。

**已尝试与排除范围。** S1 单独移除空闲 COMMIT 对协议线程结束合批的等待；S2 再把磁盘进度与回执回收分开；S5 再合并兼容发布。按三个相邻版本的 10 与全程变化判断，不把少排队等同于省掉持久化。

[源码或计时归属](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/CommitProgress.java) · [raw](pooled-stages.json) · `commit_queue`

**跨版本边界提醒。** S3 把 存储线程的任期与本地日志位置校验从 10 移到 11，未减少这项工作的真实耗时；S2→S3 必须结合逐请求 10+11 和全程判断。7 与 11 的融合重叠是另一种关系，不能把 7+11 当作总耗时。

### 11. commit 元数据持久化

<!-- position-evidence:11:start -->
**本轮实测重点。** 均值 0.829→1.169 ms 不能直接当成纯磁盘退步：S3 修正了执行起点，S5 的融合命令又可覆盖共享 APPEND 工作。完整 10+11 已从 3.011 降到 2.084 ms。实际 Leader metadata force 确有下降，但每种负载都只有 2/3 次下降。
<!-- position-evidence:11:end -->

**请求在做什么、等谁。** H 的存储线程正在执行提交任务，把已提交位置变成崩溃后可恢复的信息；J 没有这个独立步骤。

| H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms | H final − J Mean | H final − before Mean |
|---:|---:|---:|---:|---:|
| 0.829 / 3.790 | 1.169 / 5.110 | N/A | N/A | +0.340 ms / +41.00% |

**哪里好、哪里不好。** 当前均值比旧版增加，P99 比旧版增加。J 没有等价步骤，不能直接计算快慢差额。

**为什么。** H 在已提交位置可恢复后才允许 Apply，J 无此独立任务。这里还包括存储线程的任期与本地位置校验；任期查询查的是内存索引，不是额外读盘，所以 11 并非纯磁盘服务时间。兼容融合可能让提交同步与后续 APPEND 共用元数据发布，11 仍是该提交的服务区间，可与 7 重叠。

**证据状态。** 额外持久化约定已确认；具体排队来源仍需逐任务关联。

**下一步怎么改。** 按实际命令统计共享发布与独立发布，分别验证日志数据先 force、提交再发布，以及失败时所有请求的回执。

**已尝试与排除范围。** S5 既合并多个尚未执行的提交目标，也允许与兼容日志写入共享元数据发布；无后续日志时仍独立提交。原回执数不等于实际强制持久化次数。与 7 的重叠不能算两次收益；实际减少多少次强制持久化，要看物理记录，不能由源码能力直接推断。

[源码或计时归属](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/StorageWrite.java) · [raw](pooled-stages.json) · `commit_io`

**跨版本边界提醒。** S3 把 存储线程的任期与本地日志位置校验从 10 移到 11，未减少这项工作的真实耗时；S2→S3 必须结合逐请求 10+11 和全程判断。7 与 11 的融合重叠是另一种关系，不能把 7+11 当作总耗时。

### 12. 提交派发至 Apply

<!-- position-evidence:12:start -->
**本轮实测重点。** 本项已比 J 少 5.957 ms。H 的发布后到业务开始仍有 7.866 ms；它包含 owner 工作、State 前序业务和交接，不能全叫操作系统调度。566/6144 请求在自身 owner 提交标记之前已开始 Apply，因此这张收条不是每个请求的前置条件。
<!-- position-evidence:12:end -->

**请求在做什么、等谁。** 提交已派发，但业务还没开始；H 等提交持久化和状态机线程接手，J 等 FSM 执行到这笔请求。

| H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms | H final − J Mean | H final − before Mean |
|---:|---:|---:|---:|---:|
| 11.638 / 72.597 | 9.951 / 52.083 | 15.908 / 67.768 | -5.957 ms / -37.45% | -1.687 ms / -14.50% |

**哪里好、哪里不好。** 当前均值比旧版降低，P99 比旧版降低。与 J 相比，均值降低；差额包含下述口径限制。

**为什么。** H 包括提交排队、持久化、协议线程收取和 State 开始工作；J 是 FSM 通知/取日志及前序请求。已在运行的 State 能先看见持久化发布，因此不能强行说所有请求都等协议线程收取回执。

**证据状态。** 上述机制来自源码；它对本项跨引擎差额的独立贡献仍未完全隔离。

**下一步怎么改。** 分别看 12.1～12.4。减少落盘后协议线程收取回执或 State 等待时，不能让 Apply 读到未强制持久化的提交位置。

**已尝试与排除范围。** 主动唤醒 State 已在 基线版本中。此次 S2/S3 改进完成回执推进，S5 改持久化服务；应分别反映在 12 的对应子段。让 Apply 越过未落盘提交从未实施。

[源码或计时归属](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/StateStripe.java) · [raw](pooled-stages.json) · `apply_dispatch`

## 子步骤：把等待拆到可判断的位置

准入 schema 2 在一整批已取出时先记共同时间，再逐条发原有标记。原 1～12 和旧 1.3/1.4 均保留。新版 1.1+1.2+1.3v2+1.4v2 与旧版四段各自等于第 1 项；不要把两种视图相加。观察偏移是记时边界差异，不能直接当成生产可节省时间。入队标记在 offer 方法开始时记录，共同出队在 drain 返回之后，因此 1.3v2 也包含入队/取出操作、观察成本和线程停顿，不是纯排队。J 无这组 H 专用标记，细项为 UNKNOWN。

### 第 1 项：修正后与旧边界并列

| 子区间 | H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms |
|---|---:|---:|---:|
| 1.1 驱动→运行时入口 🧵 | 0.282 / 3.776 | 0.321 / 4.771 | UNKNOWN |
| 1.2 入口→入队观察 🧠 | 0.075 / 1.765 | 0.087 / 1.808 | UNKNOWN |
| 1.3v2 入队→整批共同出队 🧵 | 4.635 / 36.825 | 4.003 / 37.588 | UNKNOWN |
| 1.4v2 整批出队→预留索引 🧠 | 0.875 / 7.975 | 0.688 / 8.193 | UNKNOWN |
| 1.3旧 入队→逐条出队标记（另一视图） | 4.898 / 38.877 | 4.175 / 39.171 | UNKNOWN |
| 1.4旧 逐条出队标记→预留（另一视图） | 0.612 / 6.100 | 0.516 / 5.404 | UNKNOWN |
| 观察偏移：共同出队→逐条标记（不可重复相加） | 0.263 / 3.323 | 0.172 / 2.658 | UNKNOWN |

### 实际日志批大小：检查是不是小批次增加了工作

下面按 Leader DURABLE 的真实批次计数，覆盖每个版本全部 6144 条诊断请求。批次数不等于 fsync 次数，不能把这个表和无 agent 物理指标混算；J 没有同口径批次标记，保留 UNKNOWN。

| Variant | Entries | Durable append batches | Mean entries/batch |
|---|---:|---:|---:|
| H_BEFORE | 6144 | 664 | 9.253 |
| H_S1 | 6144 | 638 | 9.630 |
| H_S2 | 6144 | 629 | 9.768 |
| H_S3 | 6144 | 713 | 8.617 |
| H_S4 | 6144 | 648 | 9.481 |
| H_AFTER | 6144 | 760 | 8.084 |
| JRAFT | UNKNOWN | UNKNOWN | UNKNOWN |

### 第 12 项：等提交、等落盘、等收取、等 State

| 子区间 | H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms |
|---|---:|---:|---:|
| 12.1 等提交记录开始执行 🧵 | 2.181 / 18.178 | 0.915 / 4.329 | UNKNOWN |
| 12.2 执行/发布观察窗口 💾🧵 | 0.829 / 3.790 | 1.169 / 5.110 | UNKNOWN |
| 12.3 Apply 之前出现的回执分界 🧵 | 2.667 / 22.206 | 2.901 / 21.003 | UNKNOWN |
| 12.4 已发布进度→状态机开始计算 🧵 | 5.961 / 52.489 | 4.965 / 36.353 | UNKNOWN |

schema 2 明确保留三种实际顺序。回执在 Apply 前：沿用原四段。持久化标记≤Apply<回执：12.3 为 0，12.4 是持久化标记到 Apply，晚到回执单独记录，不能说请求还在等它。若 Apply 甚至早于持久化完成标记：12.2 只表示执行开始到 Apply 的观察窗口，真实 force/发布分界 UNKNOWN。标记在持久化发布之后记录，晚标记不代表提前 Apply。原始时刻、带正负号的偏移与旧交集视图均保留；父 10/11 的完整服务区间不变，父 12 精确闭合。

| Variant | Apply before owner callback / requests | Apply before durable marker / requests |
|---|---:|---:|
| H_BEFORE | 379 / 6144 | 0 / 6144 |
| H_S1 | 506 / 6144 | 0 / 6144 |
| H_S2 | 792 / 6144 | 0 / 6144 |
| H_S3 | 668 / 6144 | 0 / 6144 |
| H_S4 | 586 / 6144 | 0 / 6144 |
| H_AFTER | 566 / 6144 | 0 / 6144 |
| JRAFT | N/A | N/A |

### 第 8/9 项：发前、对端与回执

| 子区间 | H before Mean / P99 ms | H final Mean / P99 ms | J Mean / P99 ms |
|---|---:|---:|---:|
| 9A 接纳→首次发送 🧵 | 8.230 / 22.401 | 7.970 / 29.359 | 2.939 / 14.404 |
| 9B 首次发送→ACK（第 8 项）🌐💾 | 11.836 / 34.588 | 11.958 / 38.178 | 11.684 / 31.211 |
| 9C ACK→提交派发 🧵 | 1.747 / 18.248 | 0.784 / 6.611 | 0.090 / 1.957 |
| 8.1 发出→对端入口 🌐 | 2.948 / 8.945 | 2.929 / 9.084 | UNKNOWN |
| 8.2 首 ACK 对端排队 🧵 | 0.586 / 3.359 | 0.560 / 3.234 | UNKNOWN |
| 8.3 首 ACK 对端落盘 💾 | 3.088 / 13.821 | 2.947 / 11.212 | UNKNOWN |
| 8.4 对端落盘→回 ACK 🧵 | 0.255 / 2.034 | 0.242 / 1.956 | UNKNOWN |
| 8.5 ACK 回程→Leader 消费 🌐🧵 | 4.960 / 18.157 | 5.280 / 25.525 | UNKNOWN |
| 8.3.1 首 ACK 对端强制持久化日志数据 💾 | 1.069 / 4.566 | 1.086 / 4.541 | UNKNOWN |
| 8.3.2 首 ACK 对端强制持久化元数据 💾 | 0.590 / 2.573 | 0.649 / 3.607 | UNKNOWN |
| 8.3.3 首 ACK 对端强制持久化目录 💾 | 0.000 / 0.000 | 0.000 / 0.000 | UNKNOWN |
| 8.3.4 对端持久化内未单列工作 🧵🧠 | 1.429 / 11.347 | 1.212 / 6.000 | UNKNOWN |
| 所有对端排队（独立样本组） | 0.593 / 3.039 | 0.584 / 3.350 | 1.264 / 8.783 |
| 所有对端持久化（独立样本组） | 3.271 / 11.191 | 3.166 / 11.212 | 2.044 / 6.961 |
| 12 等待内的前序业务重叠 | 2.055 / 21.886 | 1.631 / 9.381 | 6.308 / 26.341 |
| 12 其余等待 | 9.583 / 57.014 | 8.319 / 41.965 | 9.600 / 48.210 |

9A+9B+9C 按同一请求等于 9；9C 仍可能包含等待本地持久化，不全是提交派发调度。所有对端样本不能加入首 ACK 路径。重发后若不能识别具体尝试，相关全量子项为 UNKNOWN，保留父项和已知子集，不能删掉慢请求。

| Variant | Unknown first-ACK attempt / requests |
|---|---:|
| H_BEFORE | 0 / 6144 |
| H_S1 | 0 / 6144 |
| H_S2 | 0 / 6144 |
| H_S3 | 0 / 6144 |
| H_S4 | 0 / 6144 |
| H_AFTER | 0 / 6144 |
| JRAFT | 0 / 6144 |

### 9A：本地持久化标记之后，还在做什么

这里只分解 max(首次发送−本地持久化标记, 0)，不是整个 9A；提前发送的请求贡献 0，全部保留。窗口占用与协议线程工作可能同时发生，按既定优先级分配成互斥区间；分类是观察到的工作，不是独占根因。标记晚于持久化发布，所以“早于标记发送”不能直接证明早于物理 force。

| Variant | Sent before marker / requests | Post-marker Mean / P99 ms |
|---|---:|---:|
| H_BEFORE | 1241 / 6144 | 3.886 / 15.617 |
| H_S1 | 1328 / 6144 | 3.623 / 16.978 |
| H_S2 | 1066 / 6144 | 3.938 / 13.469 |
| H_S3 | 1276 / 6144 | 4.070 / 15.693 |
| H_S4 | 1632 / 6144 | 3.928 / 16.701 |
| H_AFTER | 1420 / 6144 | 3.862 / 16.550 |
| JRAFT | 2866 / 6144 | 1.353 / 8.497 |

| Variant | Observed partition | Mean / P99 ms |
|---|---|---:|
| H_BEFORE | 上一批占窗口：ACK 尚未到 Leader (`PREVIOUS_ACK_BEFORE_RECEIVE`) | 0.947 / 5.841 |
| H_BEFORE | 复制调度内其余工作 (`PUMP_OTHER`) | 0.435 / 3.660 |
| H_BEFORE | 检查本地持久化、多数派和提交条件 (`COMMIT_CHECK`) | 0.220 / 2.344 |
| H_BEFORE | 上一批占窗口：发送到对端入口 (`PREVIOUS_OUTBOUND`) | 0.199 / 3.337 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时协议线程 内其余工作 (`PREVIOUS_ACK_INBOX_WAIT_OWNER_OTHER`) | 0.190 / 1.909 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时协议线程 收取存储完成回执 (`PREVIOUS_ACK_INBOX_WAIT_STORAGE_COMPLETION`) | 0.177 / 3.177 |
| H_BEFORE | 上一批占窗口：对端存储内其余工作 (`PREVIOUS_FOLLOWER_IO_OTHER`) | 0.172 / 3.847 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时检查本地持久化、多数派和提交条件 (`PREVIOUS_ACK_INBOX_WAIT_COMMIT_CHECK`) | 0.168 / 1.657 |
| H_BEFORE | 为当前批次取日志和组包 (`CURRENT_PREPARATION`) | 0.167 / 1.466 |
| H_BEFORE | 提交当前批次到传输层 (`CURRENT_PUBLICATION`) | 0.148 / 1.177 |
| H_BEFORE | 上一批占窗口：同步恢复元数据 (`PREVIOUS_FOLLOWER_FORCE_METADATA`) | 0.131 / 1.490 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时协议线程 接纳追加请求 (`PREVIOUS_ACK_INBOX_WAIT_INBOX_APPEND`) | 0.130 / 2.029 |
| H_BEFORE | 上一批占窗口：同步日志数据 (`PREVIOUS_FOLLOWER_FORCE_DATA`) | 0.128 / 1.662 |
| H_BEFORE | 上一批占窗口：协议线程 处理 ACK (`PREVIOUS_ACK_PROCESSING`) | 0.124 / 2.086 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时协议线程 未执行 (`PREVIOUS_ACK_INBOX_WAIT_OUTSIDE_OWNER`) | 0.090 / 2.028 |
| H_BEFORE | 协议线程 处理 ACK (`INBOX_ACK`) | 0.074 / 1.362 |
| H_BEFORE | 发送窗口转换 (`WINDOW_TRANSITION`) | 0.067 / 1.191 |
| H_BEFORE | 上一批占窗口：落盘后准备 ACK (`PREVIOUS_FOLLOWER_COMPLETION`) | 0.056 / 0.844 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时协议线程 处理 ACK (`PREVIOUS_ACK_INBOX_WAIT_INBOX_ACK`) | 0.048 / 1.174 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时复制调度内其余工作 (`PREVIOUS_ACK_INBOX_WAIT_PUMP_OTHER`) | 0.042 / 1.091 |
| H_BEFORE | 上一批占窗口：对端等待开始写 (`PREVIOUS_FOLLOWER_QUEUE`) | 0.037 / 0.693 |
| H_BEFORE | 上一批占窗口：ACK 等待进入收件队列 (`PREVIOUS_ACK_ADMISSION_WAIT`) | 0.033 / 1.197 |
| H_BEFORE | 为其他批次取日志和组包 (`OTHER_PREPARATION`) | 0.026 / 0.611 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时协议线程 处理收件队列 (`PREVIOUS_ACK_INBOX_WAIT_INBOX_BATCH`) | 0.020 / 0.492 |
| H_BEFORE | 协议线程 内其余工作 (`OWNER_OTHER`) | 0.020 / 0.407 |
| H_BEFORE | 协议线程 接纳追加请求 (`INBOX_APPEND`) | 0.010 / 0.003 |
| H_BEFORE | 上一批占窗口：ACK 入队工作 (`PREVIOUS_ACK_ADMISSION_WORK`) | 0.009 / 0.058 |
| H_BEFORE | 协议线程 处理收件队列 (`INBOX_BATCH`) | 0.007 / 0.211 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时PREPARATION (`PREVIOUS_ACK_INBOX_WAIT_PREPARATION`) | 0.003 / 0.059 |
| H_BEFORE | 协议线程 收取存储完成回执 (`STORAGE_COMPLETION`) | 0.003 / 0.176 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时PUBLICATION (`PREVIOUS_ACK_INBOX_WAIT_PUBLICATION`) | 0.003 / 0.152 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时进入协议线程 (`PREVIOUS_ACK_INBOX_WAIT_OWNER_ENTRY`) | 0.001 / 0.016 |
| H_BEFORE | 提交其他批次到传输层 (`OTHER_PUBLICATION`) | 0.000 / 0.000 |
| H_BEFORE | 上一批 ACK 已入队但未处理；此时处理心跳 (`PREVIOUS_ACK_INBOX_WAIT_HEARTBEAT`) | 0.000 / 0.000 |
| H_BEFORE | 发送已排队，协议线程 未执行 (`OUTSIDE_OWNER_QUEUED`) | 0.000 / 0.002 |
| H_BEFORE | 进入协议线程 (`OWNER_ENTRY`) | 0.000 / 0.002 |
| H_AFTER | 上一批占窗口：ACK 尚未到 Leader (`PREVIOUS_ACK_BEFORE_RECEIVE`) | 0.844 / 5.510 |
| H_AFTER | 协议线程 接纳追加请求 (`INBOX_APPEND`) | 0.383 / 4.264 |
| H_AFTER | 复制调度内其余工作 (`PUMP_OTHER`) | 0.300 / 2.199 |
| H_AFTER | 检查本地持久化、多数派和提交条件 (`COMMIT_CHECK`) | 0.276 / 2.513 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时协议线程 内其余工作 (`PREVIOUS_ACK_INBOX_WAIT_OWNER_OTHER`) | 0.190 / 3.081 |
| H_AFTER | 为当前批次取日志和组包 (`CURRENT_PREPARATION`) | 0.170 / 1.467 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时协议线程 收取存储完成回执 (`PREVIOUS_ACK_INBOX_WAIT_STORAGE_COMPLETION`) | 0.147 / 1.789 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时检查本地持久化、多数派和提交条件 (`PREVIOUS_ACK_INBOX_WAIT_COMMIT_CHECK`) | 0.133 / 1.724 |
| H_AFTER | 提交当前批次到传输层 (`CURRENT_PUBLICATION`) | 0.131 / 1.572 |
| H_AFTER | 上一批占窗口：对端存储内其余工作 (`PREVIOUS_FOLLOWER_IO_OTHER`) | 0.129 / 2.136 |
| H_AFTER | 上一批占窗口：同步日志数据 (`PREVIOUS_FOLLOWER_FORCE_DATA`) | 0.126 / 1.978 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时协议线程 接纳追加请求 (`PREVIOUS_ACK_INBOX_WAIT_INBOX_APPEND`) | 0.120 / 2.751 |
| H_AFTER | 上一批占窗口：同步恢复元数据 (`PREVIOUS_FOLLOWER_FORCE_METADATA`) | 0.104 / 1.859 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时复制调度内其余工作 (`PREVIOUS_ACK_INBOX_WAIT_PUMP_OTHER`) | 0.103 / 1.220 |
| H_AFTER | 上一批占窗口：协议线程 处理 ACK (`PREVIOUS_ACK_PROCESSING`) | 0.101 / 1.362 |
| H_AFTER | 上一批占窗口：发送到对端入口 (`PREVIOUS_OUTBOUND`) | 0.097 / 2.195 |
| H_AFTER | 协议线程 处理 ACK (`INBOX_ACK`) | 0.069 / 1.182 |
| H_AFTER | 发送窗口转换 (`WINDOW_TRANSITION`) | 0.065 / 0.785 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时协议线程 处理 ACK (`PREVIOUS_ACK_INBOX_WAIT_INBOX_ACK`) | 0.056 / 1.294 |
| H_AFTER | 为其他批次取日志和组包 (`OTHER_PREPARATION`) | 0.053 / 1.059 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时协议线程 未执行 (`PREVIOUS_ACK_INBOX_WAIT_OUTSIDE_OWNER`) | 0.052 / 1.150 |
| H_AFTER | 上一批占窗口：落盘后准备 ACK (`PREVIOUS_FOLLOWER_COMPLETION`) | 0.045 / 0.669 |
| H_AFTER | 上一批占窗口：对端等待开始写 (`PREVIOUS_FOLLOWER_QUEUE`) | 0.042 / 0.902 |
| H_AFTER | 协议线程 内其余工作 (`OWNER_OTHER`) | 0.031 / 0.562 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时协议线程 处理收件队列 (`PREVIOUS_ACK_INBOX_WAIT_INBOX_BATCH`) | 0.026 / 1.679 |
| H_AFTER | 协议线程 处理收件队列 (`INBOX_BATCH`) | 0.021 / 0.190 |
| H_AFTER | 上一批占窗口：ACK 等待进入收件队列 (`PREVIOUS_ACK_ADMISSION_WAIT`) | 0.019 / 0.581 |
| H_AFTER | 上一批占窗口：ACK 入队工作 (`PREVIOUS_ACK_ADMISSION_WORK`) | 0.011 / 0.104 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时进入协议线程 (`PREVIOUS_ACK_INBOX_WAIT_OWNER_ENTRY`) | 0.006 / 0.156 |
| H_AFTER | 协议线程 收取存储完成回执 (`STORAGE_COMPLETION`) | 0.005 / 0.055 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时PUBLICATION (`PREVIOUS_ACK_INBOX_WAIT_PUBLICATION`) | 0.004 / 0.152 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时PREPARATION (`PREVIOUS_ACK_INBOX_WAIT_PREPARATION`) | 0.002 / 0.054 |
| H_AFTER | 上一批 ACK 已入队但未处理；此时处理心跳 (`PREVIOUS_ACK_INBOX_WAIT_HEARTBEAT`) | 0.001 / 0.016 |
| H_AFTER | 提交其他批次到传输层 (`OTHER_PUBLICATION`) | 0.000 / 0.000 |
| H_AFTER | 进入协议线程 (`OWNER_ENTRY`) | 0.000 / 0.001 |
| H_AFTER | 发送已排队，协议线程 未执行 (`OUTSIDE_OWNER_QUEUED`) | 0.000 / 0.002 |
| H_AFTER | 处理心跳 (`HEARTBEAT`) | 0.000 / 0.000 |
| JRAFT | J 进入发送准备调用之前 (`J_BEFORE_PREPARATION`) | 0.966 / 7.785 |
| JRAFT | J 当前发送调用内的准备 (`J_SEND_PREPARATION`) | 0.387 / 5.220 |

[Complete partition definitions and all checkpoints](pipeline-deep-summary.json)

## 冷首笔与更细子步骤

每个引擎、每个探针配置 3 次新 JVM 首笔；没有前一笔业务，但有选主和 NO_OP。仅 3 次，P99/TPS 为 N/A，不与持续负载混算。表中方法 self 排除了已观测子调用，仍包含未打点调用、observer 和线程停顿，不是 CPU 指令级“原子”。

旧/新内部类只在存在并实际被调用时记录。例如旧 PeerProtocolCodec.encode 与新 Encoding.writeTo 是不同实现路径；缺少某个方法不等于零耗时，不能用方法行的消失作为提速证据。共有的父区间与无 agent 全程仍是比较依据。

| Profile | Engine | Trial | E2E ms |
|---|---|---:|---:|
| probe-free | HYPERRAFT | 1 | 33.238 |
| probe-free | JRAFT | 1 | 14.792 |
| probe-free | JRAFT | 2 | 15.048 |
| probe-free | HYPERRAFT | 2 | 48.459 |
| probe-free | HYPERRAFT | 3 | 54.092 |
| probe-free | JRAFT | 3 | 17.820 |
| diagnostic | HYPERRAFT | 1 | 152.759 |
| diagnostic | JRAFT | 1 | 34.815 |
| diagnostic | JRAFT | 2 | 29.379 |
| diagnostic | HYPERRAFT | 2 | 85.832 |
| diagnostic | HYPERRAFT | 3 | 110.842 |
| diagnostic | JRAFT | 3 | 36.261 |

### HYPERRAFT / 1

每行标出起止含义与相对请求开始的真实时间。资源图标表示该区间涉及的工作，不按方法名推断瓶颈。这里只能在同一父区间内相加；9.2等于8，8.F是并行对端视图，12.2出现时是完整11.1在请求等待内的替代视图，禁止重复相加。

| Child / 起止与资源 | 开始→结束（相对请求 ms） | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵🧠 驱动开始→运行时入口 | 0.000 → 50.016 | 50.016 | `io.hyperraft.server.write.GroupWrites.accept` 35.736; `io.hyperraft.server.write.GroupWrites.receipt` 5.684; `UNOBSERVED` 2.849; `io.hyperraft.benchmark.account.AccountCodec.encode` 2.224; `io.hyperraft.server.write.WriteCompletionTracker.submit` 1.403; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 1.169; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.282; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.248; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.205; `io.hyperraft.server.write.WriteResultStripe.accept` 0.095; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.068; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.025; `io.hyperraft.server.write.PendingWrites.admit` 0.018; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.007; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.003 |
| 1.2 🧵🧠 运行时入口→调用入队方法 | 50.016 → 51.368 | 1.352 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 1.322; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.030 |
| 1.3 🧵 调用入队→逐请求出队标记（旧边界） | 51.368 → 53.826 | 2.458 | `UNOBSERVED` 2.458 |
| 1.4 🧵🧠 逐请求出队标记→索引预留 | 53.826 → 56.091 | 2.264 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 1.342; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.483; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.314; `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.070; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.027; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.020; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.008 |
| 3.1 🧮🧠 业务计算开始→计算结束 | 119.093 → 123.001 | 3.909 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 3.122; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.765; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.017; `io.hyperraft.benchmark.account.AccountComputation.result` 0.005 |
| 4.1 🧠 计算完成→状态安装完成 | 123.001 → 132.457 | 9.456 | `io.hyperraft.benchmark.account.ReceiptHistory.add` 4.120; `io.hyperraft.benchmark.account.AccountStateMachine.install` 2.931; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 2.391; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.005; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.004; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.003; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.002 |
| 5.1 🧠 状态安装完成→Apply完成标记 | 132.457 → 141.653 | 9.196 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 7.718; `UNOBSERVED` 0.646; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.575; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.193; `io.hyperraft.runtime.state.WriteApplication.applied` 0.035; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.018; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.008; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.004 |
| 5.2 🧵🧠 Apply完成→结果发布 | 141.653 → 142.589 | 0.936 | `UNOBSERVED` 0.936 |
| 5.3 🧵 结果发布→结果线程消费 | 142.589 → 143.649 | 1.060 | `UNOBSERVED` 1.060 |
| 5.4 🧵🧠 结果线程消费→响应决定 | 143.649 → 143.806 | 0.157 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.147; `io.hyperraft.server.write.PendingWrites.drain` 0.004; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.003; `io.hyperraft.server.write.WriteNotice.consumed` 0.002 |
| 5.5 🧵🧠 响应决定→派发开始（含收条清理） | 143.806 → 147.556 | 3.750 | `io.hyperraft.server.write.WriteDeadlines.remove` 1.824; `io.hyperraft.server.write.WriteReceipt.outcome` 1.352; `io.hyperraft.server.write.WriteReceipt.delivery` 0.316; `io.hyperraft.server.write.PendingWrites.finish` 0.129; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.022; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.020; `io.hyperraft.server.write.WriteReceipt.close` 0.015; `io.hyperraft.server.write.PendingWrites.drain` 0.015; `io.hyperraft.runtime.state.WriteApplication.close` 0.012; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.011; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.010; `io.hyperraft.server.write.WriteResultStripe.drain` 0.008; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.005; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.004; `io.hyperraft.server.write.WriteNotice.close` 0.002; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.002 |
| 5.6 🧵🧠 派发开始→调用方观察结果 | 147.556 → 152.759 | 5.203 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 4.661; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.188; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.174; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.056; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.044; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.023; `io.hyperraft.observability.metric.ClientObservation.completed` 0.021; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.016; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.015; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.004 |
| 6.1 🧵 接纳→日志存储开始 | 56.091 → 97.707 | 41.616 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 21.775; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 5.909; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 4.399; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 3.523; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 2.345; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 1.235; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.923; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.809; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.247; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.192; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.058; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.053; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.022; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.019; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.013; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.012; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.012; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.011; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.008; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.006; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.005; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.005; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.005; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.005; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.003; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002 |
| 7.1 💾🧵 日志存储开始→持久化标记 | 97.707 → 100.588 | 2.882 | `io.hyperraft.storage.file.DurableFileIo$1.force` 2.533; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.100; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.053; `io.hyperraft.runtime.replica.StorageWrite$Append.execute` 0.043; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.036; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.032; `io.hyperraft.storage.log.FileLogStorage.append` 0.024; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.016; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.015; `io.hyperraft.storage.log.LogSegment.append` 0.011; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 9.1 🧵🧠 接纳→首次发送 | 56.091 → 89.058 | 32.968 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 21.775; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 4.399; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 3.514; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 1.235; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.923; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.809; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.192; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.034; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.019; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.013; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.012; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.012; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.010; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.006; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.005; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.005; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.004 |
| 9.2 🌐💾 首次发送→首 ACK（同第8项） | 89.058 → 104.493 | 15.435 | `UNOBSERVED` 15.435 |
| 9.3 🧵💾 首 ACK→提交派发 | 104.493 → 104.732 | 0.239 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.119; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.110; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.002 |
| 8.1 🌐 首次发送标记→对端处理入口 | 89.058 → 89.508 | 0.450 | `UNOBSERVED` 0.450 |
| 8.2 🧵 对端处理入口→存储开始 | 89.508 → 89.927 | 0.419 | `UNOBSERVED` 0.419 |
| 8.3 💾🧵 对端存储开始→持久化标记 | 89.927 → 91.613 | 1.686 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.796; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.345; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.225; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.102; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.095; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.032; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.022; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.016; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.016; `io.hyperraft.storage.log.LogSegment.append` 0.012; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.FileLogStorage.publish` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.4 🧵 对端持久化标记→ACK发送 | 91.613 → 91.802 | 0.188 | `UNOBSERVED` 0.188 |
| 8.5 🌐🧵 ACK发送→Leader处理ACK | 91.802 → 104.493 | 12.691 | `UNOBSERVED` 12.691 |
| 10.1 🧵 提交派发→提交任务执行开始 | 104.732 → 105.098 | 0.366 | `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.289; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.035; `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 0.016; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.012; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.008; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.001 |
| 11.1 💾🧠 提交任务执行开始→持久化标记（完整11） | 105.098 → 105.688 | 0.590 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.463; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.032; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.031; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.030; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.runtime.replica.StorageWrite$Commit.execute` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.commit` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 12.3 🧵 持久化标记→Apply之前的回执分界 | 105.688 → 108.742 | 3.054 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 1.442; `io.hyperraft.server.write.WriteNotice.signal` 0.364; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.310; `io.hyperraft.server.write.GroupWrites.lambda$new$0` 0.299; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.200; `io.hyperraft.runtime.replica.AcceptedLeaderLog.durable` 0.191; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$2` 0.046; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.037; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.025; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.025; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.015; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.011; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.009; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 0.007; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.006; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.006; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.006; `io.hyperraft.runtime.replica.LeaderReplicationFlow.appendDurable` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.005; `io.hyperraft.server.write.WriteReceipt.lambda$subscribe$0` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$7` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.003; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.002; `UNOBSERVED` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002 |
| 12.4 🧵 最后相关标记→业务开始（可能未等本次回执） | 108.742 → 119.093 | 10.351 | `io.hyperraft.benchmark.account.AccountCodec.decode` 8.970; `UNOBSERVED` 0.897; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.474; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.007; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.002 |
| 8.F1 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 92.542 → 93.852 | 1.310 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.915; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.080; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.058; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.056; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.054; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.036; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.032; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.023; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.020; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.015; `io.hyperraft.storage.log.LogSegment.append` 0.011; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.006; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.F2 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 89.927 → 91.613 | 1.686 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.796; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.345; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.225; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.102; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.095; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.032; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.022; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.016; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.016; `io.hyperraft.storage.log.LogSegment.append` 0.012; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.FileLogStorage.publish` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |

提交观察顺序：`CALLBACK_BEFORE_APPLY`；回执−Apply = -10.351 ms，持久化标记−Apply = -13.405 ms。正值表示该观察晚于业务开始，不计为当前请求等待。第12项由 `['10.1', '11.1', '12.3', '12.4']` 分区，完整11.1仍单列。


| Admission alternative view | Mean ms |
|---|---:|
| batchDrainToReserved | 2.558 |
| driverToRuntime | 50.016 |
| offerToBatchDrain | 2.164 |
| serverToOffer | 1.352 |
| Observer marker lag (not additive) | 0.294 |

5.5/5.6 的显式操作视图与上面 self 表是替代分区，不得重复相加。UNOBSERVED 表示该操作探针没有覆盖，不能据此认定整段没执行。

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 46.669 |
| 1.1 | `WRITE_RESULT_RESERVE` | 3.347 |
| 5.5 | `UNOBSERVED` | 1.494 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.035 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.058 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.002 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 1.829 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 0.324 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.004 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.003 |
| 5.6 | `UNOBSERVED` | 5.203 |

### JRAFT / 1

每行标出起止含义与相对请求开始的真实时间。资源图标表示该区间涉及的工作，不按方法名推断瓶颈。这里只能在同一父区间内相加；9.2等于8，8.F是并行对端视图，12.2出现时是完整11.1在请求等待内的替代视图，禁止重复相加。

| Child / 起止与资源 | 开始→结束（相对请求 ms） | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵🧠 调用开始→apply返回或提前接纳 | 0.000 → 4.793 | 4.793 | `UNOBSERVED` 1.708; `io.hyperraft.benchmark.JraftAccountReplica.append` 1.129; `io.hyperraft.benchmark.account.AccountCodec.encode` 1.093; `com.alipay.sofa.jraft.core.NodeImpl.apply` 0.561; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.123; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.102; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.052; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.017; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.008 |
| 1.2 🧵 apply调用后→日志管理器接纳 | 4.793 → 4.975 | 0.181 | `UNOBSERVED` 0.113; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.068 |
| 3.1 🧮🧠 业务计算开始→计算结束 | 21.980 → 23.200 | 1.220 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.871; `io.hyperraft.benchmark.account.AccountComputation.result` 0.304; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.023; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.022 |
| 4.1 🧠 计算完成→状态安装完成 | 23.200 → 28.276 | 5.076 | `io.hyperraft.benchmark.account.AccountStateMachine.install` 2.003; `io.hyperraft.benchmark.account.ReceiptHistory.add` 1.487; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.775; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.763; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.020; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.017; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.012 |
| 5.1 🧵🧠 安装完成→调用方观察结果（完整5） | 28.276 → 34.815 | 6.539 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 1.857; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 1.312; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 1.093; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.922; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.897; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.310; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.029; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.025; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.021; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.021; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.020; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.019; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.014 |
| 6.1 🧵 接纳→日志存储开始 | 4.975 → 11.929 | 6.954 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 3.529; `UNOBSERVED` 3.286; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.125; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.007; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 7.1 💾🧵 日志存储开始→持久化标记 | 11.929 → 12.907 | 0.978 | `org.rocksdb.RocksDB.write` 0.800; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.065; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.045; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.037; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.021; `UNOBSERVED` 0.011 |
| 9.1 🧵🧠 接纳→首次发送 | 4.975 → 10.302 | 5.327 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 3.529; `UNOBSERVED` 1.659; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.125; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.007; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 9.2 🌐💾 首次发送→首 ACK（同第8项） | 10.302 → 20.575 | 10.273 | `UNOBSERVED` 10.273 |
| 9.3 🧵💾 首 ACK→提交派发 | 20.575 → 20.616 | 0.040 | `UNOBSERVED` 0.040 |
| 8.1 🌐💾 首次发送→首ACK（完整8） | 10.302 → 20.575 | 10.273 | `UNOBSERVED` 10.273 |
| 12.1 🧵 提交派发→FSM业务计算（完整12） | 20.616 → 21.980 | 1.365 | `io.hyperraft.benchmark.account.AccountCodec.decode` 0.626; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.615; `UNOBSERVED` 0.070; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.033; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.016; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.005 |
| 8.F1 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 18.069 → 18.659 | 0.590 | `org.rocksdb.RocksDB.write` 0.440; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.052; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.034; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.031; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.024; `UNOBSERVED` 0.009 |
| 8.F2 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 17.846 → 18.856 | 1.011 | `org.rocksdb.RocksDB.write` 0.898; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.034; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.029; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.025; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.016; `UNOBSERVED` 0.008 |

5.5/5.6 的显式操作视图与上面 self 表是替代分区，不得重复相加。UNOBSERVED 表示该操作探针没有覆盖，不能据此认定整段没执行。

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 4.793 |

### JRAFT / 2

每行标出起止含义与相对请求开始的真实时间。资源图标表示该区间涉及的工作，不按方法名推断瓶颈。这里只能在同一父区间内相加；9.2等于8，8.F是并行对端视图，12.2出现时是完整11.1在请求等待内的替代视图，禁止重复相加。

| Child / 起止与资源 | 开始→结束（相对请求 ms） | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵🧠 调用开始→apply返回或提前接纳 | 0.000 → 6.434 | 6.434 | `UNOBSERVED` 2.235; `io.hyperraft.benchmark.account.AccountCodec.encode` 1.224; `io.hyperraft.benchmark.JraftAccountReplica.append` 1.050; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.800; `com.alipay.sofa.jraft.core.NodeImpl.apply` 0.653; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.270; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.137; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.057; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.008 |
| 1.2 🧵 apply调用后→日志管理器接纳 | 6.434 → 6.434 | 0.000 |  |
| 3.1 🧮🧠 业务计算开始→计算结束 | 24.746 → 25.414 | 0.668 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.599; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.025; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.024; `io.hyperraft.benchmark.account.AccountComputation.result` 0.019 |
| 4.1 🧠 计算完成→状态安装完成 | 25.414 → 27.370 | 1.957 | `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.578; `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.560; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.390; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.323; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.063; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.021; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.021 |
| 5.1 🧵🧠 安装完成→调用方观察结果（完整5） | 27.370 → 29.379 | 2.008 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 0.461; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.391; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.287; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.235; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.226; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.222; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.069; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.023; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.022; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.021; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.018; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.018; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.015 |
| 6.1 🧵 接纳→日志存储开始 | 6.434 → 11.896 | 5.462 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 3.357; `UNOBSERVED` 1.982; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.106; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.009; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 7.1 💾🧵 日志存储开始→持久化标记 | 11.896 → 12.536 | 0.641 | `org.rocksdb.RocksDB.write` 0.448; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.063; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.041; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.039; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.037; `UNOBSERVED` 0.012 |
| 9.1 🧵🧠 接纳→首次发送 | 6.434 → 14.191 | 7.757 | `UNOBSERVED` 4.278; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 3.357; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.106; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.009; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 9.2 🌐💾 首次发送→首 ACK（同第8项） | 14.191 → 22.712 | 8.521 | `UNOBSERVED` 8.521 |
| 9.3 🧵💾 首 ACK→提交派发 | 22.712 → 22.756 | 0.044 | `UNOBSERVED` 0.044 |
| 8.1 🌐💾 首次发送→首ACK（完整8） | 14.191 → 22.712 | 8.521 | `UNOBSERVED` 8.521 |
| 12.1 🧵 提交派发→FSM业务计算（完整12） | 22.756 → 24.746 | 1.989 | `io.hyperraft.benchmark.account.AccountCodec.decode` 1.180; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.687; `UNOBSERVED` 0.069; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.030; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.016; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.006 |
| 8.F1 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 22.068 → 24.140 | 2.072 | `org.rocksdb.RocksDB.write` 1.929; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.054; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.033; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.031; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.017; `UNOBSERVED` 0.009 |
| 8.F2 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 20.763 → 21.196 | 0.433 | `org.rocksdb.RocksDB.write` 0.303; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.042; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.037; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.021; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.020; `UNOBSERVED` 0.010 |

5.5/5.6 的显式操作视图与上面 self 表是替代分区，不得重复相加。UNOBSERVED 表示该操作探针没有覆盖，不能据此认定整段没执行。

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 6.434 |

### HYPERRAFT / 2

每行标出起止含义与相对请求开始的真实时间。资源图标表示该区间涉及的工作，不按方法名推断瓶颈。这里只能在同一父区间内相加；9.2等于8，8.F是并行对端视图，12.2出现时是完整11.1在请求等待内的替代视图，禁止重复相加。

| Child / 起止与资源 | 开始→结束（相对请求 ms） | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵🧠 驱动开始→运行时入口 | 0.000 → 30.532 | 30.532 | `io.hyperraft.server.write.GroupWrites.accept` 24.728; `UNOBSERVED` 1.951; `io.hyperraft.server.write.GroupWrites.receipt` 1.818; `io.hyperraft.server.write.WriteCompletionTracker.submit` 0.783; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.568; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 0.376; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.078; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.053; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.053; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.034; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.024; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.020; `io.hyperraft.server.write.PendingWrites.admit` 0.020; `io.hyperraft.server.write.WriteResultStripe.accept` 0.020; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.003 |
| 1.2 🧵🧠 运行时入口→调用入队方法 | 30.532 → 31.420 | 0.887 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 0.676; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.211 |
| 1.3 🧵 调用入队→逐请求出队标记（旧边界） | 31.420 → 33.672 | 2.252 | `UNOBSERVED` 2.252 |
| 1.4 🧵🧠 逐请求出队标记→索引预留 | 33.672 → 36.482 | 2.811 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 2.161; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.469; `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.083; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.061; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.018; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.009; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.009 |
| 3.1 🧮🧠 业务计算开始→计算结束 | 76.846 → 80.158 | 3.312 | `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 2.038; `io.hyperraft.benchmark.account.AccountComputation.prepare` 1.246; `io.hyperraft.benchmark.account.AccountComputation.result` 0.015; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.013 |
| 4.1 🧠 计算完成→状态安装完成 | 80.158 → 80.787 | 0.629 | `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.588; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.015; `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.012; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.006; `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.004; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.003; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.002 |
| 5.1 🧠 状态安装完成→Apply完成标记 | 80.787 → 83.794 | 3.007 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 1.649; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.586; `UNOBSERVED` 0.369; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.239; `io.hyperraft.runtime.state.WriteApplication.applied` 0.131; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.020; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.008; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.004 |
| 5.2 🧵🧠 Apply完成→结果发布 | 83.794 → 84.184 | 0.391 | `UNOBSERVED` 0.391 |
| 5.3 🧵 结果发布→结果线程消费 | 84.184 → 84.346 | 0.161 | `UNOBSERVED` 0.161 |
| 5.4 🧵🧠 结果线程消费→响应决定 | 84.346 → 84.398 | 0.052 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.043; `io.hyperraft.server.write.PendingWrites.drain` 0.004; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.003; `io.hyperraft.server.write.WriteNotice.consumed` 0.002 |
| 5.5 🧵🧠 响应决定→派发开始（含收条清理） | 84.398 → 84.986 | 0.588 | `io.hyperraft.server.write.WriteReceipt.delivery` 0.217; `io.hyperraft.server.write.PendingWrites.finish` 0.121; `io.hyperraft.server.write.WriteReceipt.outcome` 0.120; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.022; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.019; `io.hyperraft.server.write.WriteDeadlines.remove` 0.016; `io.hyperraft.server.write.PendingWrites.drain` 0.012; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.012; `io.hyperraft.runtime.state.WriteApplication.close` 0.011; `io.hyperraft.server.write.WriteReceipt.close` 0.009; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.008; `io.hyperraft.server.write.WriteResultStripe.drain` 0.007; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.006; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.004; `io.hyperraft.server.write.WriteNotice.close` 0.002; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.002 |
| 5.6 🧵🧠 派发开始→调用方观察结果 | 84.986 → 85.832 | 0.845 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.353; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.169; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.162; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.048; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.038; `io.hyperraft.observability.metric.ClientObservation.completed` 0.023; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.020; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.015; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.013; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.003 |
| 6.1 🧵 接纳→日志存储开始 | 36.482 → 68.598 | 32.116 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 13.656; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 5.087; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 4.908; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 1.850; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 1.471; `io.hyperraft.runtime.replica.ReplicaAgent.step` 1.276; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 1.110; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 1.105; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 1.005; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.192; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.126; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.106; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.048; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.034; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.021; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.020; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.016; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.015; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.013; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.008; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.006; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.006; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.005; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.005; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.004; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.004; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.003; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.003 |
| 7.1 💾🧵 日志存储开始→持久化标记 | 68.598 → 70.203 | 1.606 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.790; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.427; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.150; `io.hyperraft.runtime.replica.StorageWrite$Append.execute` 0.106; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.034; `io.hyperraft.storage.log.FileLogStorage.append` 0.022; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.019; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.014; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.012; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogSegment.append` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 9.1 🧵🧠 接纳→首次发送 | 36.482 → 63.710 | 27.228 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 13.656; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 5.087; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 4.898; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 1.850; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 1.110; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.282; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.123; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.101; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.034; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.020; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.014; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.013; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.013; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.010; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.008; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.006; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.005 |
| 9.2 🌐💾 首次发送→首 ACK（同第8项） | 63.710 → 71.292 | 7.582 | `UNOBSERVED` 7.582 |
| 9.3 🧵💾 首 ACK→提交派发 | 71.292 → 72.605 | 1.314 | `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.771; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.283; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.194; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.018; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.013; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.012; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.005; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.005; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 0.004; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 8.1 🌐 首次发送标记→对端处理入口 | 63.710 → 65.052 | 1.342 | `UNOBSERVED` 1.342 |
| 8.2 🧵 对端处理入口→存储开始 | 65.052 → 65.398 | 0.345 | `UNOBSERVED` 0.345 |
| 8.3 💾🧵 对端存储开始→持久化标记 | 65.398 → 67.290 | 1.893 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.394; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.120; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.107; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.078; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.037; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.035; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.034; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.031; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.019; `io.hyperraft.storage.log.LogSegment.append` 0.012; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.011; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.4 🧵 对端持久化标记→ACK发送 | 67.290 → 67.428 | 0.137 | `UNOBSERVED` 0.137 |
| 8.5 🌐🧵 ACK发送→Leader处理ACK | 67.428 → 71.292 | 3.864 | `UNOBSERVED` 3.864 |
| 10.1 🧵 提交派发→提交任务执行开始 | 72.605 → 73.428 | 0.822 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.235; `UNOBSERVED` 0.224; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.059; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.043; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.023; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.023; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.020; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.018; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.017; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.017; `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 0.013; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.012; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.011; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.011; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.010; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.009; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.009; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.008; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.008; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.008; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.007; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.007; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.006; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.006; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.005; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.005; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.003 |
| 11.1 💾🧠 提交任务执行开始→持久化标记（完整11） | 73.428 → 74.269 | 0.841 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.393; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.364; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.033; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.018; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.011; `io.hyperraft.runtime.replica.StorageWrite$Commit.execute` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.commit` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 12.3 🧵 持久化标记→Apply之前的回执分界 | 74.269 → 74.583 | 0.314 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.101; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.098; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.058; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.007; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.005; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.004; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$7` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.003; `UNOBSERVED` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.002 |
| 12.4 🧵 最后相关标记→业务开始（可能未等本次回执） | 74.583 → 76.846 | 2.263 | `io.hyperraft.benchmark.account.AccountCodec.decode` 1.900; `UNOBSERVED` 0.281; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.059; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.017; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.006 |
| 8.F1 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 65.398 → 67.290 | 1.893 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.394; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.120; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.107; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.078; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.037; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.035; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.034; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.031; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.019; `io.hyperraft.storage.log.LogSegment.append` 0.012; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.011; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.F2 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 65.948 → 67.742 | 1.794 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.078; `io.hyperraft.storage.log.LogSegment.append` 0.353; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.143; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.067; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.038; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.032; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.019; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.017; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.014; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.014; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |

提交观察顺序：`CALLBACK_BEFORE_APPLY`；回执−Apply = -2.263 ms，持久化标记−Apply = -2.577 ms。正值表示该观察晚于业务开始，不计为当前请求等待。第12项由 `['10.1', '11.1', '12.3', '12.4']` 分区，完整11.1仍单列。


| Admission alternative view | Mean ms |
|---|---:|
| batchDrainToReserved | 2.951 |
| driverToRuntime | 30.532 |
| offerToBatchDrain | 2.111 |
| serverToOffer | 0.887 |
| Observer marker lag (not additive) | 0.141 |

5.5/5.6 的显式操作视图与上面 self 表是替代分区，不得重复相加。UNOBSERVED 表示该操作探针没有覆盖，不能据此认定整段没执行。

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 29.959 |
| 1.1 | `WRITE_RESULT_RESERVE` | 0.573 |
| 5.5 | `UNOBSERVED` | 0.245 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.037 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.049 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.002 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 0.020 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 0.222 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.004 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.010 |
| 5.6 | `UNOBSERVED` | 0.845 |

### HYPERRAFT / 3

每行标出起止含义与相对请求开始的真实时间。资源图标表示该区间涉及的工作，不按方法名推断瓶颈。这里只能在同一父区间内相加；9.2等于8，8.F是并行对端视图，12.2出现时是完整11.1在请求等待内的替代视图，禁止重复相加。

| Child / 起止与资源 | 开始→结束（相对请求 ms） | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵🧠 驱动开始→运行时入口 | 0.000 → 26.514 | 26.514 | `io.hyperraft.server.write.GroupWrites.accept` 19.276; `io.hyperraft.server.write.GroupWrites.receipt` 4.021; `UNOBSERVED` 1.546; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.893; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 0.349; `io.hyperraft.server.write.WriteCompletionTracker.submit` 0.211; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.055; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.036; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.029; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.028; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.023; `io.hyperraft.server.write.WriteResultStripe.accept` 0.021; `io.hyperraft.server.write.PendingWrites.admit` 0.019; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.007; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.003 |
| 1.2 🧵🧠 运行时入口→调用入队方法 | 26.514 → 26.769 | 0.255 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 0.219; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.036 |
| 1.3 🧵 调用入队→逐请求出队标记（旧边界） | 26.769 → 28.821 | 2.052 | `UNOBSERVED` 2.052 |
| 1.4 🧵🧠 逐请求出队标记→索引预留 | 28.821 → 30.726 | 1.905 | `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.875; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.666; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.307; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.023; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.018; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.009; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.008 |
| 3.1 🧮🧠 业务计算开始→计算结束 | 91.713 → 92.162 | 0.449 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.391; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.023; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.021; `io.hyperraft.benchmark.account.AccountComputation.result` 0.015 |
| 4.1 🧠 计算完成→状态安装完成 | 92.162 → 100.590 | 8.428 | `io.hyperraft.benchmark.account.ReceiptHistory.add` 6.533; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 1.121; `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.404; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.341; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.018; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.009; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.003 |
| 5.1 🧠 状态安装完成→Apply完成标记 | 100.590 → 104.726 | 4.136 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 1.924; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 1.059; `io.hyperraft.runtime.state.WriteApplication.applied` 0.480; `UNOBSERVED` 0.368; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.271; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.021; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.007; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.004 |
| 5.2 🧵🧠 Apply完成→结果发布 | 104.726 → 104.866 | 0.140 | `UNOBSERVED` 0.140 |
| 5.3 🧵 结果发布→结果线程消费 | 104.866 → 105.342 | 0.476 | `UNOBSERVED` 0.476 |
| 5.4 🧵🧠 结果线程消费→响应决定 | 105.342 → 105.394 | 0.051 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.042; `io.hyperraft.server.write.PendingWrites.drain` 0.004; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.003; `io.hyperraft.server.write.WriteNotice.consumed` 0.002 |
| 5.5 🧵🧠 响应决定→派发开始（含收条清理） | 105.394 → 107.167 | 1.773 | `io.hyperraft.server.write.WriteReceipt.delivery` 0.634; `io.hyperraft.server.write.PendingWrites.finish` 0.404; `io.hyperraft.server.write.WriteReceipt.outcome` 0.338; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.108; `io.hyperraft.server.write.WriteDeadlines.remove` 0.107; `io.hyperraft.server.write.WriteResultStripe.drain` 0.049; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.046; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.021; `io.hyperraft.server.write.PendingWrites.drain` 0.014; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.013; `io.hyperraft.runtime.state.WriteApplication.close` 0.012; `io.hyperraft.server.write.WriteReceipt.close` 0.011; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.010; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.004; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.002; `io.hyperraft.server.write.WriteNotice.close` 0.002 |
| 5.6 🧵🧠 派发开始→调用方观察结果 | 107.167 → 110.842 | 3.675 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 1.874; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.619; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.426; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.244; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.232; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.144; `io.hyperraft.observability.metric.ClientObservation.completed` 0.106; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.014; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.013; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.003 |
| 6.1 🧵 接纳→日志存储开始 | 30.726 → 77.774 | 47.048 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 28.252; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 6.686; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 4.802; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 1.991; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 1.302; `io.hyperraft.runtime.replica.ReplicaAgent.step` 1.116; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 1.095; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.850; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.308; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.298; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.095; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.057; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.036; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.022; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.020; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.016; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.015; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.015; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.013; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.010; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.007; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.006; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.006; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.004; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.004; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.003; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.acknowledgementLimit` 0.002 |
| 7.1 💾🧵 日志存储开始→持久化标记 | 77.774 → 80.028 | 2.253 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.031; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.678; `io.hyperraft.runtime.replica.StorageWrite$Append.execute` 0.309; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.085; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.032; `io.hyperraft.storage.log.FileLogStorage.append` 0.021; `io.hyperraft.storage.log.FileLogStorage.publish` 0.020; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.019; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.016; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.014; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.012; `io.hyperraft.storage.log.LogSegment.append` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 9.1 🧵🧠 接纳→首次发送 | 30.726 → 70.574 | 39.847 | `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 28.252; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 4.802; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 4.438; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 0.850; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.482; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.317; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.308; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.298; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.020; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.015; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.013; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.013; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.012; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.009; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.007; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.006; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.005 |
| 9.2 🌐💾 首次发送→首 ACK（同第8项） | 70.574 → 84.988 | 14.414 | `UNOBSERVED` 14.414 |
| 9.3 🧵💾 首 ACK→提交派发 | 84.988 → 85.501 | 0.513 | `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.373; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.049; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.029; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.018; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.014; `io.hyperraft.transport.aeron.peer.AeronPeerOutbound.send` 0.007; `io.hyperraft.transport.peer.PeerProtocolCodec.prepare` 0.005; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 0.005; `io.hyperraft.transport.aeron.peer.AeronPeerTransport.send` 0.004; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 8.1 🌐 首次发送标记→对端处理入口 | 70.574 → 73.369 | 2.795 | `UNOBSERVED` 2.795 |
| 8.2 🧵 对端处理入口→存储开始 | 73.369 → 73.723 | 0.354 | `UNOBSERVED` 0.354 |
| 8.3 💾🧵 对端存储开始→持久化标记 | 73.723 → 75.493 | 1.770 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.393; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.077; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.057; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.053; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.040; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.033; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.032; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.027; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.023; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.015; `io.hyperraft.storage.log.LogSegment.append` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.4 🧵 对端持久化标记→ACK发送 | 75.493 → 75.662 | 0.170 | `UNOBSERVED` 0.170 |
| 8.5 🌐🧵 ACK发送→Leader处理ACK | 75.662 → 84.988 | 9.326 | `UNOBSERVED` 9.326 |
| 10.1 🧵 提交派发→提交任务执行开始 | 85.501 → 88.072 | 2.571 | `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 2.112; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.241; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.110; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.058; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.009; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.008; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.004; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.004; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002; `UNOBSERVED` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.001; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001 |
| 11.1 💾🧠 提交任务执行开始→持久化标记（完整11） | 88.072 → 89.522 | 1.450 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.678; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.671; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.047; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.021; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.010; `io.hyperraft.runtime.replica.StorageWrite$Commit.execute` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.commit` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 12.3 🧵 持久化标记→Apply之前的回执分界 | 89.522 → 90.177 | 0.655 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.316; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.210; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.045; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.019; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.006; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.006; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.005; `io.hyperraft.runtime.replica.ReplicaTurnBudget.nextRound` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.004; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$7` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.003; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.003; `io.hyperraft.runtime.replica.ReplicaTurnBudget.completionLimit` 0.002; `UNOBSERVED` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.appendOpportunity` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaReadySignal.observeOwner` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.begin` 0.002; `io.hyperraft.runtime.replica.ReplicaTurnBudget.deadline` 0.002 |
| 12.4 🧵 最后相关标记→业务开始（可能未等本次回执） | 90.177 → 91.713 | 1.535 | `UNOBSERVED` 0.943; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.553; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.018; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.014; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.008 |
| 8.F1 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 73.723 → 75.493 | 1.770 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.393; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.077; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.057; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.053; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.040; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.033; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.032; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.027; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.023; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.015; `io.hyperraft.storage.log.LogSegment.append` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.F2 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 72.769 → 76.293 | 3.523 | `io.hyperraft.storage.file.DurableFileIo$1.force` 2.774; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.341; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.112; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.085; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.076; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.039; `io.hyperraft.storage.log.FileLogStorage.replaceSuffix` 0.027; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.018; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.018; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.011; `io.hyperraft.storage.log.LogSegment.append` 0.011; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |

提交观察顺序：`CALLBACK_BEFORE_APPLY`；回执−Apply = -1.535 ms，持久化标记−Apply = -2.190 ms。正值表示该观察晚于业务开始，不计为当前请求等待。第12项由 `['10.1', '11.1', '12.3', '12.4']` 分区，完整11.1仍单列。


| Admission alternative view | Mean ms |
|---|---:|
| batchDrainToReserved | 1.953 |
| driverToRuntime | 26.514 |
| offerToBatchDrain | 2.004 |
| serverToOffer | 0.255 |
| Observer marker lag (not additive) | 0.048 |

5.5/5.6 的显式操作视图与上面 self 表是替代分区，不得重复相加。UNOBSERVED 表示该操作探针没有覆盖，不能据此认定整段没执行。

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 25.432 |
| 1.1 | `WRITE_RESULT_RESERVE` | 1.083 |
| 5.5 | `UNOBSERVED` | 0.707 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.136 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.079 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.002 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 0.112 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 0.728 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.005 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.004 |
| 5.6 | `UNOBSERVED` | 3.675 |

### JRAFT / 3

每行标出起止含义与相对请求开始的真实时间。资源图标表示该区间涉及的工作，不按方法名推断瓶颈。这里只能在同一父区间内相加；9.2等于8，8.F是并行对端视图，12.2出现时是完整11.1在请求等待内的替代视图，禁止重复相加。

| Child / 起止与资源 | 开始→结束（相对请求 ms） | Wall ms | Exclusive observed methods (ms) |
|---|---:|---:|---|
| 1.1 🧵🧠 调用开始→apply返回或提前接纳 | 0.000 → 3.360 | 3.360 | `UNOBSERVED` 0.968; `io.hyperraft.benchmark.JraftAccountReplica.append` 0.952; `com.alipay.sofa.jraft.core.NodeImpl.apply` 0.615; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.537; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.108; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.098; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.055; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.019; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.009 |
| 1.2 🧵 apply调用后→日志管理器接纳 | 3.360 → 3.502 | 0.142 | `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.073; `UNOBSERVED` 0.069 |
| 3.1 🧮🧠 业务计算开始→计算结束 | 23.745 → 25.139 | 1.394 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.769; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.584; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.025; `io.hyperraft.benchmark.account.AccountComputation.result` 0.016 |
| 4.1 🧠 计算完成→状态安装完成 | 25.139 → 31.106 | 5.967 | `io.hyperraft.benchmark.account.ReceiptHistory.add` 2.416; `io.hyperraft.benchmark.account.AccountStateMachine.install` 2.125; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 1.099; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.260; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.029; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.023; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.014 |
| 5.1 🧵🧠 安装完成→调用方观察结果（完整5） | 31.106 → 36.261 | 5.155 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 1.564; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 1.200; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.718; `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 0.507; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.483; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.293; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.240; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.029; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.027; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.026; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.025; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.022; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.020 |
| 6.1 🧵 接纳→日志存储开始 | 3.502 → 10.390 | 6.888 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 5.834; `UNOBSERVED` 0.918; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.120; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.009; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 7.1 💾🧵 日志存储开始→持久化标记 | 10.390 → 12.294 | 1.904 | `org.rocksdb.RocksDB.write` 1.718; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.060; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.046; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.046; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.024; `UNOBSERVED` 0.010 |
| 9.1 🧵🧠 接纳→首次发送 | 3.502 → 13.073 | 9.572 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 5.834; `UNOBSERVED` 3.602; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.120; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.009; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 9.2 🌐💾 首次发送→首 ACK（同第8项） | 13.073 → 22.041 | 8.967 | `UNOBSERVED` 8.967 |
| 9.3 🧵💾 首 ACK→提交派发 | 22.041 → 22.087 | 0.046 | `UNOBSERVED` 0.046 |
| 8.1 🌐💾 首次发送→首ACK（完整8） | 13.073 → 22.041 | 8.967 | `UNOBSERVED` 8.967 |
| 12.1 🧵 提交派发→FSM业务计算（完整12） | 22.087 → 23.745 | 1.659 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.602; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.551; `UNOBSERVED` 0.448; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.036; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.016; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.006 |
| 8.F1 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 18.918 → 19.395 | 0.478 | `org.rocksdb.RocksDB.write` 0.359; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.040; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.036; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.019; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.016; `UNOBSERVED` 0.008 |
| 8.F2 💾🧵 对端独立存储视图；与第8项重叠，不相加 | 19.184 → 20.148 | 0.964 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.449; `org.rocksdb.RocksDB.write` 0.360; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.106; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.026; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.015; `UNOBSERVED` 0.007 |

5.5/5.6 的显式操作视图与上面 self 表是替代分区，不得重复相加。UNOBSERVED 表示该操作探针没有覆盖，不能据此认定整段没执行。

| Child | Operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 3.360 |

所有原始调用、CPU 与 JVM 重叠保留在 single-summary.json。JVM 同时发生是相关证据，不可加到总耗时，也不能自动当作根因。

## 验收边界与已尝试方案

S1～S5 的实际增量只按本轮相邻版本报告；对没有观察到稳定收益的阶段，不能说已根治。未测试的顺序、单独消融、大窗口、大批次、多机与长时间负载均为 NOT_RUN。旧报告继续保留，不覆盖，不把本轮 schema 修正当成生产加速。

下一项改造同时验收目标等待、无 agent E2E、P99、CPU/分配、低负载和跨 Group 公平性；提交、Apply、任期、失败及恢复语义不变。具体源码门禁与 Actions 状态见 evidence.md，绿色流程不能代替原始数据资格检查。

[Previous pipeline report](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/docs/benchmark/analysis/2026-11-12-write-pipeline/README.zh-CN.md) · [Historical autonomous storage](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/docs/benchmark/analysis/2026-11-07-autonomous-storage/final-report.zh-CN.md) · [Historical delivery detail](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/docs/benchmark/analysis/2026-11-08-delivery-detail/README.zh-CN.md)
