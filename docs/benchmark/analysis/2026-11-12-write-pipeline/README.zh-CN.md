# 写入流水线：整体与逐步骤对比

报告版本：2026-11-12；实际测量时间见原始环境记录。

下列源版本是实际测量对象；后续报告提交不代表重新测量。完整构建与依赖摘要在原始 receipt.json，测量日期与主机在 environment.json。

本报告把持续负载与冷首笔分开。旧版与当前版 HyperRaft 及 JRaft 使用同机、同驱动和对齐参数；三副本同 JVM 的共享 Actions 结果不能当成生产容量或 SLA。H_BEFORE 是改造前，H_AFTER 是当前版。两边从嵌入式入口提交同一业务并等待真实结果；复制传输分别为 Aeron 与 Bolt/TCP，差异不是纯 Raft 算法。

Actions: https://github.com/smartscity/HyperRaft/actions/runs/43063882810

H before: `1764471abffad1e983a3ccec899b92bae6cafdc3`; H current / harness: `989cc7df15f33fdeb2849bd3c4efc75d587a6c3e`.

测量完成：27 组持续负载 + 12 组冷首笔，独立数据校验通过。Actions 的最后一步因报告脚本未识别 JRaft 第 10/11 项 N/A 而失败；本报告由同一份原始数据离线修复生成，没有重跑计时。

[Evidence / validation](evidence.md) · [Raw stage statistics](pooled-stages.json) · [Raw E2E statistics](pooled-fixed.json)

[本轮结论与优化优先级](findings.zh-CN.md)

| 对齐条件 | 本轮设置 |
|---|---|
| 拓扑 / 业务 | 1 Group, 3 replicas, same JVM; ordinary account writes, actual Apply result |
| 复制窗口 / 批次上限 | W1; 32 entries; 49,152 bytes/RPC |
| 持久性 | H: data + recovery metadata force, commit metadata before Apply; J: sync=true, syncMeta=true |
| 负载 / 重复 | 4,096 requests, 64 inflight, 512 warmup; 3 trials per variant/workload |
| 历史数据场景 | 4,096 preloaded account operations |
| 诊断 | 2,048 requests/trial, 512 warmup; 6,144 requests/variant |
| JRaft 1.4.1 | applyBatch=32; pipeline=true; disruptorBufferSize=4096 |

## 总览：先看全程

以下是无 Java agent 的固定工作负载结果，保留常规资源观察。每行一个重复，不平均 P99。

| Workload | Variant | Trial | TPS | E2E Mean ms | E2E P99 ms |
|---|---|---:|---:|---:|---:|
| fixed-default | H_BEFORE | 1 | 2265.6 | 27.335 | 76.557 |
| fixed-default | H_AFTER | 1 | 2829.3 | 20.824 | 70.162 |
| fixed-default | JRAFT | 1 | 4983.8 | 11.989 | 29.776 |
| fixed-default | H_AFTER | 2 | 2832.6 | 21.054 | 60.507 |
| fixed-default | JRAFT | 2 | 5108.1 | 11.616 | 25.167 |
| fixed-default | H_BEFORE | 2 | 2216.0 | 27.906 | 92.135 |
| fixed-default | JRAFT | 3 | 4638.7 | 12.821 | 29.301 |
| fixed-default | H_BEFORE | 3 | 2326.5 | 26.626 | 62.826 |
| fixed-default | H_AFTER | 3 | 2995.1 | 20.215 | 64.605 |
| fixed-history | H_BEFORE | 1 | 2945.1 | 21.307 | 42.044 |
| fixed-history | H_AFTER | 1 | 4556.6 | 13.564 | 23.711 |
| fixed-history | JRAFT | 1 | 8008.7 | 7.286 | 14.090 |
| fixed-history | H_AFTER | 2 | 4666.0 | 13.108 | 23.652 |
| fixed-history | JRAFT | 2 | 7284.9 | 8.118 | 15.144 |
| fixed-history | H_BEFORE | 2 | 3556.9 | 17.556 | 27.458 |
| fixed-history | JRAFT | 3 | 8595.5 | 6.716 | 14.934 |
| fixed-history | H_BEFORE | 3 | 3246.2 | 19.203 | 48.665 |
| fixed-history | H_AFTER | 3 | 4621.4 | 13.190 | 22.008 |

合并三个重复的原始请求后：

| Workload | Variant | Total requests / time TPS | Mean ms | P99 ms | P99.9 ms |
|---|---|---:|---:|---:|---:|
| fixed-default | H_BEFORE | 2268.5 | 27.289 | 76.278 | 94.646 |
| fixed-default | H_AFTER | 2883.6 | 20.697 | 64.635 | 87.148 |
| fixed-default | JRAFT | 4902.0 | 12.142 | 29.136 | 33.525 |
| fixed-history | H_BEFORE | 3230.2 | 19.355 | 39.594 | 56.931 |
| fixed-history | H_AFTER | 4614.2 | 13.287 | 23.385 | 26.246 |
| fixed-history | JRAFT | 7926.6 | 7.373 | 14.987 | 17.823 |

**fixed-default：** 当前 H 对比旧 H：Mean -6.592 ms / -24.16%，P99 -11.643 ms / -15.26%；对比 J：Mean +8.556 ms / +70.46%，P99 +35.499 ms / +121.84%。负数表示耗时减少。

**fixed-history：** 当前 H 对比旧 H：Mean -6.068 ms / -31.35%，P99 -16.209 ms / -40.94%；对比 J：Mean +5.914 ms / +80.20%，P99 +8.397 ms / +56.03%。负数表示耗时减少。


## 总览：核心资源位置

![核心位置左右对照](overview.zh-CN.svg)

下图与逐项表来自诊断队列：每个版本 3 × 2048 条请求，分位数从原始请求重新计算。它含探针成本，不能直接替代上面的无 agent 全程数据。第 2 = 9 + 12；第 9 内含第 8，且与 6、7 重叠；第 12 包含 10、11。

| Diagnostic E2E | Mean ms | P99 ms |
|---|---:|---:|
| H_BEFORE | 75.730 | 372.103 |
| H_AFTER | 64.686 | 283.516 |
| JRAFT | 31.558 | 107.281 |

```mermaid
flowchart LR
  subgraph H[HyperRaft]
    direction TB
    H1["1 排队与接纳<br/>5.609 ms Mean / 34.968 ms P99"] --> H9["9 发送与持久化多数派<br/>24.222 ms Mean / 58.355 ms P99"] --> H12["12 提交持久化与 State 交接<br/>10.999 ms Mean / 44.780 ms P99"] --> H3["3 业务计算<br/>0.081 ms Mean / 1.188 ms P99"] --> H4["4 安装状态<br/>0.049 ms Mean / 0.863 ms P99"] --> H5["5 结果分区与回调<br/>23.725 ms Mean / 163.274 ms P99"]
    H9 -. "包含" .-> H8["8 网络、对端落盘与 ACK<br/>12.483 ms Mean / 29.531 ms P99"]
    H9 -. "与发送并行" .-> H6["6 存储排队<br/>2.626 ms Mean / 10.154 ms P99"] --> H7["7 本地日志持久化<br/>2.857 ms Mean / 10.016 ms P99"]
    H12 -. "包含" .-> H10["10 提交队列<br/>2.471 ms Mean / 14.188 ms P99"] --> H11["11 元数据同步<br/>0.963 ms Mean / 4.002 ms P99"]
  end
  subgraph J[JRaft]
    direction TB
    J1["1 Apply 队列<br/>1.042 ms Mean / 5.814 ms P99"] --> J9["9 内存复制与持久化多数派<br/>14.424 ms Mean / 42.170 ms P99"] --> J12["12 状态机队列<br/>15.764 ms Mean / 78.047 ms P99"] --> J3["3 业务计算<br/>0.106 ms Mean / 3.208 ms P99"] --> J4["4 安装状态<br/>0.084 ms Mean / 2.562 ms P99"] --> J5["5 结果回调<br/>0.138 ms Mean / 3.747 ms P99"]
    J9 -. "包含" .-> J8["8 网络、对端落盘与 ACK<br/>11.477 ms Mean / 28.177 ms P99"]
    J9 -. "与发送并行" .-> J6["6 存储排队<br/>0.907 ms Mean / 6.470 ms P99"] --> J7["7 本地日志持久化<br/>1.533 ms Mean / 5.948 ms P99"]
  end
  H ~~~ J
```

[流程图 SVG](flow.zh-CN.svg)

## 分项：哪里好、哪里慢，以及下一步

### 1. 准入等待

| H before Mean / P99 ms | H current Mean / P99 ms | J Mean / P99 ms | H current − J Mean | H current − J P99 | H current − before Mean |
|---:|---:|---:|---:|---:|---:|
| 5.620 / 40.988 | 5.609 / 34.968 | 1.042 / 5.814 | +4.567 ms / +438.15% | +29.155 ms / +501.48% | -0.010 ms / -0.18% |

请求进入队列后，等协议线程接走、检查任期并预留日志索引。当前 H 已能连续接纳多批；J 的结束标记在日志管理器入口，比 H 更早，不能把全部差额解释为队列慢。下一步把入口驻留和线程实际处理分别关联；本轮已实现有界推进，未证明增加轮次预算一定更好。

**根因状态：部分确认。** 上述执行机制可从源码确认，跨引擎差额中各机制的独立贡献尚未隔离。

[源码位置](https://github.com/smartscity/HyperRaft/blob/989cc7df15f33fdeb2849bd3c4efc75d587a6c3e/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java) · [raw stage statistics](pooled-stages.json) · `admission`

**证据边界。** 数值是本轮测量；机制来自当前源码。组合改造没有单项消融，不能把这个位置的变化全算给某一个改动。旧唤醒/锁试验不能直接外推到新流水线；未单独验证的方案保留 NOT_RUN。

### 2. 接纳至 Apply（9+12）

| H before Mean / P99 ms | H current Mean / P99 ms | J Mean / P99 ms | H current − J Mean | H current − J P99 | H current − before Mean |
|---:|---:|---:|---:|---:|---:|
| 42.559 / 123.956 | 35.221 / 97.850 | 30.188 / 103.626 | +5.033 ms / +16.67% | -5.775 ms / -5.57% | -7.338 ms / -17.24% |

这是第 9 与第 12 项的总区间，不是另一个工作步骤。两者的均值可按同一请求分区解释，不能与第 2 项再次相加；优化要落到发送前、ACK、提交持久化和 State 交接。

**根因状态：计时包含关系已确认。** 此项覆盖 9 和 12，本身不是另一项执行开销。

[源码位置](https://github.com/smartscity/HyperRaft/blob/989cc7df15f33fdeb2849bd3c4efc75d587a6c3e/scripts/benchmark/normal_stage_analysis.py) · [raw stage statistics](pooled-stages.json) · `consensus_apply`

**证据边界。** 数值是本轮测量；机制来自当前源码。组合改造没有单项消融，不能把这个位置的变化全算给某一个改动。旧唤醒/锁试验不能直接外推到新流水线；未单独验证的方案保留 NOT_RUN。

### 3. 业务计算

| H before Mean / P99 ms | H current Mean / P99 ms | J Mean / P99 ms | H current − J Mean | H current − J P99 | H current − before Mean |
|---:|---:|---:|---:|---:|---:|
| 0.070 / 1.339 | 0.081 / 1.188 | 0.106 / 3.208 | -0.025 ms / -23.73% | -2.020 ms / -62.96% | +0.010 ms / +14.64% |

两边执行相同的账户计算。流水线改造没有改变业务算法；此处差异可能受运行线程、缓存、JIT 和分配影响，单凭墙钟不能确认其中一种。下一步看完整调用 CPU 与分配证据，不应把计算移到提交之前来改变普通写入语义。

**根因状态：UNKNOWN。** 业务算法一致；当前墙钟证据不能确认差额来自缓存、分配、JIT 还是线程停顿。

[源码位置](https://github.com/smartscity/HyperRaft/blob/989cc7df15f33fdeb2849bd3c4efc75d587a6c3e/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountComputation.java) · [raw stage statistics](pooled-stages.json) · `compute`

**证据边界。** 数值是本轮测量；机制来自当前源码。组合改造没有单项消融，不能把这个位置的变化全算给某一个改动。旧唤醒/锁试验不能直接外推到新流水线；未单独验证的方案保留 NOT_RUN。

### 4. 状态安装

| H before Mean / P99 ms | H current Mean / P99 ms | J Mean / P99 ms | H current − J Mean | H current − J P99 | H current − before Mean |
|---:|---:|---:|---:|---:|---:|
| 0.048 / 1.024 | 0.049 / 0.863 | 0.084 / 2.562 | -0.035 ms / -41.31% | -1.699 ms / -66.30% | +0.001 ms / +2.32% |

把本次计算结果安装成内存状态。两边业务数据相同；这是短内存操作，长尾需要同线程停顿证据。先确认是否有可重复的复制或分配热点，再改数据结构；本轮没有替换业务模型。

**根因状态：UNKNOWN。** 业务算法一致；当前墙钟证据不能确认差额来自缓存、分配、JIT 还是线程停顿。

[源码位置](https://github.com/smartscity/HyperRaft/blob/989cc7df15f33fdeb2849bd3c4efc75d587a6c3e/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountStateMachine.java) · [raw stage statistics](pooled-stages.json) · `install`

**证据边界。** 数值是本轮测量；机制来自当前源码。组合改造没有单项消融，不能把这个位置的变化全算给某一个改动。旧唤醒/锁试验不能直接外推到新流水线；未单独验证的方案保留 NOT_RUN。

### 5. 结果交付

| H before Mean / P99 ms | H current Mean / P99 ms | J Mean / P99 ms | H current − J Mean | H current − J P99 | H current − before Mean |
|---:|---:|---:|---:|---:|---:|
| 27.433 / 192.234 | 23.725 / 163.274 | 0.138 / 3.747 | +23.587 ms / +17105.81% | +159.527 ms / +4257.28% | -3.708 ms / -13.52% |

两边都返回真实业务结果。H 由 Apply 完成通知固定结果分区，清理收条后派发；J 由状态机回调完成 Future。H 多了独立线程交接与收条管理，避免业务回调阻塞 State，但仍可能排队。当前已移除提交/Apply 轮询、全局结果锁和线性 deadline 删除；下一步依据 5.3/5.5/5.6 判断是线程等待还是清理工作，不能直接删除失败与超时检查。

**根因状态：部分确认。** 上述执行机制可从源码确认，跨引擎差额中各机制的独立贡献尚未隔离。

[源码位置](https://github.com/smartscity/HyperRaft/blob/989cc7df15f33fdeb2849bd3c4efc75d587a6c3e/hyperraft-server/src/main/java/io/hyperraft/server/write/WriteResultStripe.java) · [raw stage statistics](pooled-stages.json) · `delivery`

**证据边界。** 数值是本轮测量；机制来自当前源码。组合改造没有单项消融，不能把这个位置的变化全算给某一个改动。旧唤醒/锁试验不能直接外推到新流水线；未单独验证的方案保留 NOT_RUN。

### 6. 存储任务排队

| H before Mean / P99 ms | H current Mean / P99 ms | J Mean / P99 ms | H current − J Mean | H current − J P99 | H current − before Mean |
|---:|---:|---:|---:|---:|---:|
| 2.921 / 12.939 | 2.626 / 10.154 | 0.907 / 6.470 | +1.719 ms / +189.50% | +3.685 ms / +56.95% | -0.295 ms / -10.09% |

日志已接纳，到存储线程真正开始写之间的准备与等待。两边都有存储队列和合批。H 已用自主消费者，并在有界接纳结束后启动空闲消费者；仍须等待队首任务。对照物理写入批大小、队列深度和磁盘服务时间，不能把这段全部说成线程池开销。

**根因状态：部分确认。** 上述执行机制可从源码确认，跨引擎差额中各机制的独立贡献尚未隔离。

[源码位置](https://github.com/smartscity/HyperRaft/blob/989cc7df15f33fdeb2849bd3c4efc75d587a6c3e/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/OrderedStorageQueue.java) · [raw stage statistics](pooled-stages.json) · `storage_queue`

**证据边界。** 数值是本轮测量；机制来自当前源码。组合改造没有单项消融，不能把这个位置的变化全算给某一个改动。旧唤醒/锁试验不能直接外推到新流水线；未单独验证的方案保留 NOT_RUN。

### 7. Leader 日志持久化

| H before Mean / P99 ms | H current Mean / P99 ms | J Mean / P99 ms | H current − J Mean | H current − J P99 | H current − before Mean |
|---:|---:|---:|---:|---:|---:|
| 4.781 / 17.315 | 2.857 / 10.016 | 1.533 / 5.948 | +1.324 ms / +86.40% | +4.068 ms / +68.39% | -1.924 ms / -40.24% |

H 先同步日志数据，再同步恢复所需的元数据记录；J 用同步 RocksDB WriteBatch。H 新增活跃文件句柄复用和追加式元数据日志，日常更新不再逐次替换文件并同步目录，检查点仍会做。结构性工作减少已由源码确认，贡献多少须看本轮实测，不能由总收益倒推。下一步对照 force 次数、批大小及检查点尾部。

**根因状态：部分确认。** 上述执行机制可从源码确认，跨引擎差额中各机制的独立贡献尚未隔离。

[源码位置](https://github.com/smartscity/HyperRaft/blob/989cc7df15f33fdeb2849bd3c4efc75d587a6c3e/hyperraft-storage/src/main/java/io/hyperraft/storage/log/LogMetadataJournal.java) · [raw stage statistics](pooled-stages.json) · `storage_io`

**证据边界。** 数值是本轮测量；机制来自当前源码。组合改造没有单项消融，不能把这个位置的变化全算给某一个改动。旧唤醒/锁试验不能直接外推到新流水线；未单独验证的方案保留 NOT_RUN。

### 8. 首次发送至 ACK

| H before Mean / P99 ms | H current Mean / P99 ms | J Mean / P99 ms | H current − J Mean | H current − J P99 | H current − before Mean |
|---:|---:|---:|---:|---:|---:|
| 14.601 / 36.479 | 12.483 / 29.531 | 11.477 / 28.177 | +1.007 ms / +8.77% | +1.354 ms / +4.81% | -2.118 ms / -14.50% |

这不是纯网络 RTT：包含发送、Follower 排队、落盘、回 ACK 和 Leader 处理。两边都等持久化确认。先看子步骤定位最大的等待，不能看到网络图标就怪网络；本轮存储改造也影响 Follower，需把网络残余与对端存储分开解释。

**根因状态：部分确认。** 上述执行机制可从源码确认，跨引擎差额中各机制的独立贡献尚未隔离。

[源码位置](https://github.com/smartscity/HyperRaft/blob/989cc7df15f33fdeb2849bd3c4efc75d587a6c3e/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/diagnostics/PeerReplicationProbe.java) · [raw stage statistics](pooled-stages.json) · `replication`

**证据边界。** 数值是本轮测量；机制来自当前源码。组合改造没有单项消融，不能把这个位置的变化全算给某一个改动。旧唤醒/锁试验不能直接外推到新流水线；未单独验证的方案保留 NOT_RUN。

### 9. 接纳至提交派发

| H before Mean / P99 ms | H current Mean / P99 ms | J Mean / P99 ms | H current − J Mean | H current − J P99 | H current − before Mean |
|---:|---:|---:|---:|---:|---:|
| 29.747 / 62.989 | 24.222 / 58.355 | 14.424 / 42.170 | +9.798 ms / +67.92% | +16.185 ms / +38.38% | -5.525 ms / -18.57% |

接纳后，先准备并发送，再收 ACK，最后满足本地持久化和多数派条件才派发提交。当前 H 已能复制尚未本地落盘的已接纳内存日志，早到 ACK 可以释放发送窗口，但不能提前提交。J 也从内存日志复制。剩余差距要看发送前分解和本地落盘/ACK 都齐全后的派发等待；旧的“必须等本地落盘才发送”解释已不适用。

**根因状态：部分确认。** 上述执行机制可从源码确认，跨引擎差额中各机制的独立贡献尚未隔离。

[源码位置](https://github.com/smartscity/HyperRaft/blob/989cc7df15f33fdeb2849bd3c4efc75d587a6c3e/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderReplicationFlow.java) · [raw stage statistics](pooled-stages.json) · `commit_ready`

**证据边界。** 数值是本轮测量；机制来自当前源码。组合改造没有单项消融，不能把这个位置的变化全算给某一个改动。旧唤醒/锁试验不能直接外推到新流水线；未单独验证的方案保留 NOT_RUN。

### 10. commit 任务排队

| H before Mean / P99 ms | H current Mean / P99 ms | J Mean / P99 ms | H current − J Mean | H current − J P99 | H current − before Mean |
|---:|---:|---:|---:|---:|---:|
| 2.194 / 11.225 | 2.471 / 14.188 | N/A | N/A | N/A | +0.277 ms / +12.61% |

H 的提交记录排在同一有序存储队列，不能越过依赖的日志写入；J 普通路径没有等价的独立提交位置写盘任务，因此是 N/A。可研究有界合并提交位置更新，但需独立验证恢复边界；本轮没有删除该持久化约定。

**根因状态：结构差异已确认。** H 的独立提交持久化约定增加了这项工作；J 无同名独立步骤，没有可直接相减的同口径值。

[源码位置](https://github.com/smartscity/HyperRaft/blob/989cc7df15f33fdeb2849bd3c4efc75d587a6c3e/hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaStorage.java) · [raw stage statistics](pooled-stages.json) · `commit_queue`

**证据边界。** 数值是本轮测量；机制来自当前源码。组合改造没有单项消融，不能把这个位置的变化全算给某一个改动。旧唤醒/锁试验不能直接外推到新流水线；未单独验证的方案保留 NOT_RUN。

### 11. commit 元数据持久化

| H before Mean / P99 ms | H current Mean / P99 ms | J Mean / P99 ms | H current − J Mean | H current − J P99 | H current − before Mean |
|---:|---:|---:|---:|---:|---:|
| 2.643 / 7.239 | 0.963 / 4.002 | N/A | N/A | N/A | -1.680 ms / -63.57% |

H 把已提交位置同步到元数据日志后才允许 Apply。J 没有这一独立持久化步骤。新日志减少了文件替换和目录同步，但仍有一次同步写；这是持久性约定带来的真实额外工作，不能用 N/A 当作漏测零值，也不能随意关同步。

**根因状态：结构差异已确认。** H 的独立提交持久化约定增加了这项工作；J 无同名独立步骤，没有可直接相减的同口径值。

[源码位置](https://github.com/smartscity/HyperRaft/blob/989cc7df15f33fdeb2849bd3c4efc75d587a6c3e/hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java) · [raw stage statistics](pooled-stages.json) · `commit_io`

**证据边界。** 数值是本轮测量；机制来自当前源码。组合改造没有单项消融，不能把这个位置的变化全算给某一个改动。旧唤醒/锁试验不能直接外推到新流水线；未单独验证的方案保留 NOT_RUN。

### 12. 提交派发至 Apply

| H before Mean / P99 ms | H current Mean / P99 ms | J Mean / P99 ms | H current − J Mean | H current − J P99 | H current − before Mean |
|---:|---:|---:|---:|---:|---:|
| 12.812 / 71.766 | 10.999 / 44.780 | 15.764 / 78.047 | -4.765 ms / -30.23% | -33.267 ms / -42.62% | -1.814 ms / -14.15% |

H 包括 10、11、协议线程收取完成结果、通知 State 及 State 队列等待；J 是提交通知进入 FSM、取日志与前面请求执行。H 已改为发布后主动唤醒 State，并有界收取完成回执；不能把整段叫磁盘时间。下一步分别比较落盘后收取和 State 排队，保留当前请求计算在第 3 项。

**根因状态：部分确认。** 上述执行机制可从源码确认，跨引擎差额中各机制的独立贡献尚未隔离。

[源码位置](https://github.com/smartscity/HyperRaft/blob/989cc7df15f33fdeb2849bd3c4efc75d587a6c3e/hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/StateStripe.java) · [raw stage statistics](pooled-stages.json) · `apply_dispatch`

**证据边界。** 数值是本轮测量；机制来自当前源码。组合改造没有单项消融，不能把这个位置的变化全算给某一个改动。旧唤醒/锁试验不能直接外推到新流水线；未单独验证的方案保留 NOT_RUN。

## 持续负载子步骤：第 1 项

下列四段按请求先后顺序分割第 1 项，不包含接纳后的存储和复制。每行一个重复的 Mean / P99；不能相加 P99。J 没有这组 H 专用边界，不能以 0 代替。

| Variant | Trial | 子步骤 | Mean / P99 ms |
|---|---:|---|---:|
| H_BEFORE | 1 | 1.1 调用驱动到运行时入口 · 线程/内存 | 0.313 / 3.773 |
| H_BEFORE | 1 | 1.2 运行时入口到进入队列 · 内存/锁 | 0.104 / 1.954 |
| H_BEFORE | 1 | 1.3 入队到消费者取走 · 线程等待/合批 | 4.603 / 34.963 |
| H_BEFORE | 1 | 1.4 取走到索引预留 · 线程/内存 | 0.789 / 6.708 |
| H_AFTER | 1 | 1.1 调用驱动到运行时入口 · 线程/内存 | 0.295 / 3.821 |
| H_AFTER | 1 | 1.2 运行时入口到进入队列 · 内存/锁 | 0.088 / 1.770 |
| H_AFTER | 1 | 1.3 入队到消费者取走 · 线程等待/合批 | 4.734 / 18.344 |
| H_AFTER | 1 | 1.4 取走到索引预留 · 线程/内存 | 0.680 / 4.872 |
| H_AFTER | 2 | 1.1 调用驱动到运行时入口 · 线程/内存 | 0.281 / 4.314 |
| H_AFTER | 2 | 1.2 运行时入口到进入队列 · 内存/锁 | 0.101 / 2.481 |
| H_AFTER | 2 | 1.3 入队到消费者取走 · 线程等待/合批 | 5.011 / 41.584 |
| H_AFTER | 2 | 1.4 取走到索引预留 · 线程/内存 | 0.557 / 4.794 |
| H_BEFORE | 2 | 1.1 调用驱动到运行时入口 · 线程/内存 | 0.340 / 3.637 |
| H_BEFORE | 2 | 1.2 运行时入口到进入队列 · 内存/锁 | 0.102 / 1.877 |
| H_BEFORE | 2 | 1.3 入队到消费者取走 · 线程等待/合批 | 4.057 / 24.989 |
| H_BEFORE | 2 | 1.4 取走到索引预留 · 线程/内存 | 0.620 / 5.013 |
| H_BEFORE | 3 | 1.1 调用驱动到运行时入口 · 线程/内存 | 0.385 / 4.011 |
| H_BEFORE | 3 | 1.2 运行时入口到进入队列 · 内存/锁 | 0.122 / 2.091 |
| H_BEFORE | 3 | 1.3 入队到消费者取走 · 线程等待/合批 | 4.640 / 43.438 |
| H_BEFORE | 3 | 1.4 取走到索引预留 · 线程/内存 | 0.783 / 8.774 |
| H_AFTER | 3 | 1.1 调用驱动到运行时入口 · 线程/内存 | 0.430 / 6.347 |
| H_AFTER | 3 | 1.2 运行时入口到进入队列 · 内存/锁 | 0.113 / 2.147 |
| H_AFTER | 3 | 1.3 入队到消费者取走 · 线程等待/合批 | 4.003 / 25.011 |
| H_AFTER | 3 | 1.4 取走到索引预留 · 线程/内存 | 0.534 / 4.820 |

### 12：从提交派发到开始业务计算

H 的四段是与第 12 项相交后的顺序分区，均值之和等于该项均值。它们不是完整 I/O 或回调服务时间；正在运行的 State 可以在协议线程收取回执之前看到已发布的持久化进度，所以最后两段可能为零。J 没有相同提交写盘链路，见下方前序业务与其余时间分区。

| Variant | Trial | 子步骤 | Mean / P99 ms |
|---|---:|---|---:|
| H_BEFORE | 1 | 12.1 等提交记录开始写 · 存储队列 | 2.399 / 12.107 |
| H_BEFORE | 1 | 12.2 等提交记录持久化 · 磁盘 | 3.067 / 9.649 |
| H_BEFORE | 1 | 12.3 已持久化，等待协议线程确认 · 线程 | 2.823 / 21.922 |
| H_BEFORE | 1 | 12.4 已确认，等待 State 开始计算 · 线程 | 4.775 / 77.044 |
| H_AFTER | 1 | 12.1 等提交记录开始写 · 存储队列 | 2.903 / 14.188 |
| H_AFTER | 1 | 12.2 等提交记录持久化 · 磁盘 | 1.058 / 4.002 |
| H_AFTER | 1 | 12.3 已持久化，等待协议线程确认 · 线程 | 3.877 / 14.615 |
| H_AFTER | 1 | 12.4 已确认，等待 State 开始计算 · 线程 | 4.270 / 22.870 |
| H_AFTER | 2 | 12.1 等提交记录开始写 · 存储队列 | 2.158 / 16.916 |
| H_AFTER | 2 | 12.2 等提交记录持久化 · 磁盘 | 0.888 / 5.038 |
| H_AFTER | 2 | 12.3 已持久化，等待协议线程确认 · 线程 | 3.110 / 16.271 |
| H_AFTER | 2 | 12.4 已确认，等待 State 开始计算 · 线程 | 4.245 / 40.496 |
| H_BEFORE | 2 | 12.1 等提交记录开始写 · 存储队列 | 2.543 / 10.855 |
| H_BEFORE | 2 | 12.2 等提交记录持久化 · 磁盘 | 2.586 / 6.872 |
| H_BEFORE | 2 | 12.3 已持久化，等待协议线程确认 · 线程 | 3.597 / 25.287 |
| H_BEFORE | 2 | 12.4 已确认，等待 State 开始计算 · 线程 | 4.856 / 49.396 |
| H_BEFORE | 3 | 12.1 等提交记录开始写 · 存储队列 | 1.640 / 6.358 |
| H_BEFORE | 3 | 12.2 等提交记录持久化 · 磁盘 | 2.276 / 6.380 |
| H_BEFORE | 3 | 12.3 已持久化，等待协议线程确认 · 线程 | 3.482 / 20.898 |
| H_BEFORE | 3 | 12.4 已确认，等待 State 开始计算 · 线程 | 4.393 / 45.961 |
| H_AFTER | 3 | 12.1 等提交记录开始写 · 存储队列 | 2.351 / 11.033 |
| H_AFTER | 3 | 12.2 等提交记录持久化 · 磁盘 | 0.943 / 3.480 |
| H_AFTER | 3 | 12.3 已持久化，等待协议线程确认 · 线程 | 3.177 / 17.777 |
| H_AFTER | 3 | 12.4 已确认，等待 State 开始计算 · 线程 | 4.016 / 21.831 |

## 持续负载子步骤：第 8、9、12 项

所有对端条目是另一组样本，不能加进首 ACK 路径。JRaft 缺少首 ACK 对端的入口关联，因此对应细项 UNKNOWN，不能用所有对端平均替代它。第 12 项的前序业务重叠只是分区，不是独占根因。

| Child | H before Mean ms | H current Mean ms | J Mean ms | H − J |
|---|---:|---:|---:|---:|
| 9A 接纳到首次发送 | 12.874 | 9.181 | 2.880 | +6.301 ms / +218.82% |
| 9B 首次发送到 ACK（即第 8 项） | 14.601 | 12.483 | 11.477 | +1.007 ms / +8.77% |
| 9C ACK 到提交派发 | 2.272 | 2.558 | 0.068 | +2.489 ms / +3655.67% |
| 8 对端入口到 I/O（所有对端条目） | 0.675 | 0.708 | 1.175 | -0.466 ms / -39.70% |
| 8 对端同步存储（所有对端条目） | 5.413 | 3.455 | 1.982 | +1.473 ms / +74.35% |
| 8.1 发送到对端处理入口 | 3.335 | 2.959 | UNKNOWN | N/A |
| 8.2 首 ACK 对端排队 | 0.623 | 0.613 | UNKNOWN | N/A |
| 8.3 首 ACK 对端持久化 | 4.955 | 3.194 | UNKNOWN | N/A |
| 8.4 对端落盘到回 ACK | 0.344 | 0.312 | UNKNOWN | N/A |
| 8.5 ACK 返回与 Leader 消费 | 5.345 | 5.405 | UNKNOWN | N/A |
| 8.3.1 首 ACK 对端同步日志数据 | 1.230 | 1.205 | UNKNOWN | N/A |
| 8.3.2 首 ACK 对端同步元数据 | 1.073 | 0.743 | UNKNOWN | N/A |
| 8.3.3 首 ACK 对端同步目录 | 0.463 | 0.000 | UNKNOWN | N/A |
| 8.3.4 对端持久化其余工作 | 2.189 | 1.246 | UNKNOWN | N/A |
| 12 等待期间前序业务重叠 | 1.894 | 1.756 | 6.230 | -4.474 ms / -71.81% |
| 12 其余提交持久化与调度 | 10.919 | 9.243 | 9.534 | -0.291 ms / -3.05% |

H_BEFORE：0 / 6144 条请求的首 ACK 发生在同一 RPC 重发之后，缺少逐次尝试身份；对应第 8 项细分全量均值为 UNKNOWN。父区间和全部请求保留；已知子集统计及请求 ID 保留在 JSON，不替代全量值。所有对端表采用每条日志的首次处理和存储区间，额外重发操作不包含在这个独立样本组。
H_AFTER：0 / 6144 条请求的首 ACK 发生在同一 RPC 重发之后，缺少逐次尝试身份；对应第 8 项细分全量均值为 UNKNOWN。父区间和全部请求保留；已知子集统计及请求 ID 保留在 JSON，不替代全量值。所有对端表采用每条日志的首次处理和存储区间，额外重发操作不包含在这个独立样本组。

### 9A：是否真的提前发送，以及落盘后仍在等什么

“发送早于持久化标记”按请求计数，H 使用 DURABLE、J 使用 IO 结束标记。标记在持久化发布之后记录，不能把这些数量全部解释为物理落盘前发送；旧 H 也可能出现发布与标记之间的竞争。当前内存前缀复制能力另有源码和原生门禁证明，不能提前提交。下面只分解持久化标记到首次发送的非负剩余区间；提前发送的请求在此记 0，全部请求保留。

| Variant | 发送早于持久化标记 / 请求数 | 标记后到发送 Mean / P99 ms |
|---|---:|---:|
| H_BEFORE | 377 / 6144 | 5.551 / 21.061 |
| H_AFTER | 1038 / 6144 | 4.358 / 18.755 |
| JRAFT | 2823 / 6144 | 1.190 / 12.706 |

各分区的定义和原始计数见 [细分统计](pipeline-deep-summary.json)。同一时刻可能既窗口满、又有协议线程工作；这里按预先声明的优先级分区，不能把分区标签当成唯一根因。J 没有 H 的协议线程循环，因此并非每一行都有同名对应。

| Variant | Observed partition | Mean ms | P99 ms |
|---|---|---:|---:|
| H_BEFORE | 前一批占窗口：ACK 尚未到 Leader (`PREVIOUS_ACK_BEFORE_RECEIVE`) | 1.289 | 8.275 |
| H_BEFORE | 复制调度中的其余工作 (`PUMP_OTHER`) | 0.604 | 4.166 |
| H_BEFORE | 前一批占窗口：对端持久化中未单列的工作 (`PREVIOUS_FOLLOWER_IO_OTHER`) | 0.345 | 3.535 |
| H_BEFORE | 协议线程检查提交条件 (`COMMIT_CHECK`) | 0.301 | 2.754 |
| H_BEFORE | 提交当前批次到传输层 (`CURRENT_PUBLICATION`) | 0.272 | 2.155 |
| H_BEFORE | 前一批 ACK 已入队但未处理；此时协议线程收取存储完成回执 (`PREVIOUS_ACK_INBOX_WAIT_STORAGE_COMPLETION`) | 0.250 | 2.165 |
| H_BEFORE | 前一批占窗口：对端同步恢复元数据 (`PREVIOUS_FOLLOWER_FORCE_METADATA`) | 0.234 | 2.876 |
| H_BEFORE | 为当前批次取日志和组包 (`CURRENT_PREPARATION`) | 0.234 | 1.648 |
| H_BEFORE | 前一批占窗口：发送到对端入口 (`PREVIOUS_OUTBOUND`) | 0.208 | 4.244 |
| H_BEFORE | 前一批 ACK 已入队但未处理；此时协议线程检查提交条件 (`PREVIOUS_ACK_INBOX_WAIT_COMMIT_CHECK`) | 0.196 | 2.549 |
| H_BEFORE | 前一批占窗口：协议线程处理 ACK (`PREVIOUS_ACK_PROCESSING`) | 0.189 | 2.889 |
| H_BEFORE | 前一批占窗口：对端同步日志数据 (`PREVIOUS_FOLLOWER_FORCE_DATA`) | 0.150 | 1.754 |
| H_BEFORE | 协议线程处理 ACK (`INBOX_ACK`) | 0.140 | 1.728 |
| H_BEFORE | 前一批 ACK 已入队但未处理；此时协议线程接纳追加 (`PREVIOUS_ACK_INBOX_WAIT_INBOX_APPEND`) | 0.135 | 2.234 |
| H_BEFORE | 前一批 ACK 已入队但未处理；此时协议线程处理 ACK (`PREVIOUS_ACK_INBOX_WAIT_INBOX_ACK`) | 0.117 | 2.667 |
| H_BEFORE | 前一批占窗口：对端同步目录 (`PREVIOUS_FOLLOWER_FORCE_DIRECTORY`) | 0.112 | 1.284 |
| H_BEFORE | 窗口转换中 (`WINDOW_TRANSITION`) | 0.103 | 1.628 |
| H_BEFORE | 前一批 ACK 已入队但未处理；此时协议线程其他工作 (`PREVIOUS_ACK_INBOX_WAIT_OWNER_OTHER`) | 0.100 | 2.946 |
| H_BEFORE | 前一批占窗口：ACK 等待入队 (`PREVIOUS_ACK_ADMISSION_WAIT`) | 0.099 | 2.304 |
| H_BEFORE | 前一批占窗口：对端已落盘，准备回 ACK (`PREVIOUS_FOLLOWER_COMPLETION`) | 0.078 | 1.037 |
| H_BEFORE | 前一批 ACK 已入队但未处理；此时协议线程未运行 (`PREVIOUS_ACK_INBOX_WAIT_OUTSIDE_OWNER`) | 0.074 | 1.481 |
| H_BEFORE | 协议线程接纳追加 (`INBOX_APPEND`) | 0.070 | 2.641 |
| H_BEFORE | 前一批 ACK 已入队但未处理；此时复制调度中的其余工作 (`PREVIOUS_ACK_INBOX_WAIT_PUMP_OTHER`) | 0.054 | 1.459 |
| H_BEFORE | 前一批占窗口：对端排队 (`PREVIOUS_FOLLOWER_QUEUE`) | 0.046 | 0.984 |
| H_BEFORE | 协议线程其他工作 (`OWNER_OTHER`) | 0.033 | 0.576 |
| H_BEFORE | 协议线程收取存储完成回执 (`STORAGE_COMPLETION`) | 0.031 | 1.029 |
| H_BEFORE | 前一批 ACK 已入队但未处理；此时协议线程处理收件队列 (`PREVIOUS_ACK_INBOX_WAIT_INBOX_BATCH`) | 0.017 | 0.613 |
| H_BEFORE | 前一批 ACK 已入队但未处理；此时PUBLICATION (`PREVIOUS_ACK_INBOX_WAIT_PUBLICATION`) | 0.012 | 0.325 |
| H_BEFORE | 前一批占窗口：ACK 入队工作 (`PREVIOUS_ACK_ADMISSION_WORK`) | 0.011 | 0.062 |
| H_BEFORE | 前一批 ACK 已入队但未处理；此时心跳处理 (`PREVIOUS_ACK_INBOX_WAIT_HEARTBEAT`) | 0.010 | 0.210 |
| H_BEFORE | 协议线程未执行，发送尚未排队 (`OUTSIDE_OWNER_NOT_QUEUED`) | 0.009 | 0.161 |
| H_BEFORE | 协议线程处理收件队列 (`INBOX_BATCH`) | 0.008 | 0.106 |
| H_BEFORE | 为其他批次取日志和组包 (`OTHER_PREPARATION`) | 0.007 | 0.254 |
| H_BEFORE | 发送已排队，协议线程尚未执行 (`OUTSIDE_OWNER_QUEUED`) | 0.004 | 0.029 |
| H_BEFORE | 前一批 ACK 已入队但未处理；此时PREPARATION (`PREVIOUS_ACK_INBOX_WAIT_PREPARATION`) | 0.002 | 0.095 |
| H_BEFORE | 前一批 ACK 已入队但未处理；此时进入协议线程 (`PREVIOUS_ACK_INBOX_WAIT_OWNER_ENTRY`) | 0.002 | 0.013 |
| H_BEFORE | 提交其他批次到传输层 (`OTHER_PUBLICATION`) | 0.002 | 0.000 |
| H_BEFORE | 进入协议线程 (`OWNER_ENTRY`) | 0.001 | 0.014 |
| H_BEFORE | 心跳处理 (`HEARTBEAT`) | 0.001 | 0.000 |
| H_AFTER | 前一批占窗口：ACK 尚未到 Leader (`PREVIOUS_ACK_BEFORE_RECEIVE`) | 1.055 | 6.356 |
| H_AFTER | 复制调度中的其余工作 (`PUMP_OTHER`) | 0.522 | 3.246 |
| H_AFTER | 前一批 ACK 已入队但未处理；此时协议线程其他工作 (`PREVIOUS_ACK_INBOX_WAIT_OWNER_OTHER`) | 0.242 | 2.875 |
| H_AFTER | 提交当前批次到传输层 (`CURRENT_PUBLICATION`) | 0.234 | 2.316 |
| H_AFTER | 协议线程检查提交条件 (`COMMIT_CHECK`) | 0.226 | 2.707 |
| H_AFTER | 为当前批次取日志和组包 (`CURRENT_PREPARATION`) | 0.214 | 1.688 |
| H_AFTER | 前一批 ACK 已入队但未处理；此时协议线程检查提交条件 (`PREVIOUS_ACK_INBOX_WAIT_COMMIT_CHECK`) | 0.213 | 2.530 |
| H_AFTER | 前一批 ACK 已入队但未处理；此时协议线程接纳追加 (`PREVIOUS_ACK_INBOX_WAIT_INBOX_APPEND`) | 0.179 | 3.629 |
| H_AFTER | 前一批 ACK 已入队但未处理；此时协议线程收取存储完成回执 (`PREVIOUS_ACK_INBOX_WAIT_STORAGE_COMPLETION`) | 0.174 | 2.364 |
| H_AFTER | 前一批占窗口：对端同步恢复元数据 (`PREVIOUS_FOLLOWER_FORCE_METADATA`) | 0.133 | 3.066 |
| H_AFTER | 前一批占窗口：协议线程处理 ACK (`PREVIOUS_ACK_PROCESSING`) | 0.124 | 1.552 |
| H_AFTER | 前一批占窗口：对端持久化中未单列的工作 (`PREVIOUS_FOLLOWER_IO_OTHER`) | 0.120 | 2.170 |
| H_AFTER | 前一批占窗口：发送到对端入口 (`PREVIOUS_OUTBOUND`) | 0.117 | 2.867 |
| H_AFTER | 前一批占窗口：对端同步日志数据 (`PREVIOUS_FOLLOWER_FORCE_DATA`) | 0.113 | 1.710 |
| H_AFTER | 前一批 ACK 已入队但未处理；此时协议线程未运行 (`PREVIOUS_ACK_INBOX_WAIT_OUTSIDE_OWNER`) | 0.107 | 2.482 |
| H_AFTER | 协议线程处理 ACK (`INBOX_ACK`) | 0.103 | 1.369 |
| H_AFTER | 前一批 ACK 已入队但未处理；此时复制调度中的其余工作 (`PREVIOUS_ACK_INBOX_WAIT_PUMP_OTHER`) | 0.067 | 1.609 |
| H_AFTER | 窗口转换中 (`WINDOW_TRANSITION`) | 0.066 | 0.845 |
| H_AFTER | 前一批 ACK 已入队但未处理；此时协议线程处理 ACK (`PREVIOUS_ACK_INBOX_WAIT_INBOX_ACK`) | 0.064 | 1.528 |
| H_AFTER | 前一批占窗口：ACK 等待入队 (`PREVIOUS_ACK_ADMISSION_WAIT`) | 0.062 | 1.554 |
| H_AFTER | 前一批占窗口：对端已落盘，准备回 ACK (`PREVIOUS_FOLLOWER_COMPLETION`) | 0.059 | 1.024 |
| H_AFTER | 为其他批次取日志和组包 (`OTHER_PREPARATION`) | 0.042 | 1.261 |
| H_AFTER | 前一批占窗口：对端排队 (`PREVIOUS_FOLLOWER_QUEUE`) | 0.028 | 0.559 |
| H_AFTER | 协议线程其他工作 (`OWNER_OTHER`) | 0.026 | 0.666 |
| H_AFTER | 前一批 ACK 已入队但未处理；此时协议线程处理收件队列 (`PREVIOUS_ACK_INBOX_WAIT_INBOX_BATCH`) | 0.018 | 0.465 |
| H_AFTER | 协议线程处理收件队列 (`INBOX_BATCH`) | 0.014 | 0.260 |
| H_AFTER | 前一批 ACK 已入队但未处理；此时进入协议线程 (`PREVIOUS_ACK_INBOX_WAIT_OWNER_ENTRY`) | 0.011 | 0.023 |
| H_AFTER | 前一批占窗口：ACK 入队工作 (`PREVIOUS_ACK_ADMISSION_WORK`) | 0.009 | 0.048 |
| H_AFTER | 前一批 ACK 已入队但未处理；此时PUBLICATION (`PREVIOUS_ACK_INBOX_WAIT_PUBLICATION`) | 0.004 | 0.093 |
| H_AFTER | 前一批 ACK 已入队但未处理；此时PREPARATION (`PREVIOUS_ACK_INBOX_WAIT_PREPARATION`) | 0.003 | 0.073 |
| H_AFTER | 协议线程接纳追加 (`INBOX_APPEND`) | 0.003 | 0.000 |
| H_AFTER | 协议线程收取存储完成回执 (`STORAGE_COMPLETION`) | 0.002 | 0.000 |
| H_AFTER | 前一批 ACK 已入队但未处理；此时心跳处理 (`PREVIOUS_ACK_INBOX_WAIT_HEARTBEAT`) | 0.001 | 0.019 |
| H_AFTER | 提交其他批次到传输层 (`OTHER_PUBLICATION`) | 0.000 | 0.000 |
| H_AFTER | 心跳处理 (`HEARTBEAT`) | 0.000 | 0.000 |
| H_AFTER | 发送已排队，协议线程尚未执行 (`OUTSIDE_OWNER_QUEUED`) | 0.000 | 0.000 |
| H_AFTER | 进入协议线程 (`OWNER_ENTRY`) | 0.000 | 0.000 |
| JRAFT | 进入发送准备调用之前 (`J_BEFORE_PREPARATION`) | 0.873 | 11.484 |
| JRAFT | 当前发送调用内的准备 (`J_SEND_PREPARATION`) | 0.317 | 3.113 |

## 改动与实验账本

本轮 H_BEFORE→H_AFTER 同时包含内存复制、有界协议推进、存储句柄与元数据日志、State 通知和结果分区。上面的差额只能归因到这个整体组合。各部件独立收益、交互和回退成本均为 UNKNOWN；不能声称五项都提速。

| 方案 | 本轮状态 | 判断范围 |
|---|---|---|
| 组合流水线 | 已测量，见前后对照 | 仅限此窗口、批次和负载；不推断单项贡献 |
| 单独唤醒、缩锁、旧版提交调度 | 本轮 NOT_RUN；旧报告保留 | 旧架构结论不能直接代替新实现的验证 |
| 更大窗口、更大批次、减少持久性要求 | NOT_RUN | 前两项需独立对齐实验；降低持久性不是本轮候选 |

[Historical owner progress](../2026-11-05-owner-progress/final-report.zh-CN.md) · [Historical autonomous storage](../2026-11-07-autonomous-storage/final-report.zh-CN.md) · [Historical first-write detail](../2026-11-08-delivery-detail/README.zh-CN.md)

验收下一项优化时，需同时降低所针对的独占等待和无 agent 全程耗时，并检查 P99、低负载和跨 Group 公平性；若只把等待移到另一个阶段，不算消除了瓶颈。任期、持久化多数派、提交记录与 Apply 成功条件保持不变。

## 冷首笔与原子子步骤

每个引擎、每种探针配置各 3 次新 JVM 首笔。没有上一笔业务；启动仍包括选主与 NO_OP。只有 3 次，P99/TPS 为 N/A。下面的独占子区间只在同一个父区间内部相加；方法 self 包含未打点调用和线程停顿，不是 CPU 指令级原子时间。

H 的 1.1～1.4 与上方准入四段一致。5.1=状态安装到 Apply 标记；5.2=Apply 到结果发布；5.3=发布到结果线程消费；5.4=消费到响应决定；5.5=响应决定到开始派发（含收条清理）；5.6=派发到调用方观察完成。它们分割第 5 项，不包含后续步骤。9.1/9.2/9.3 对应 9A/9B/9C；8.1～8.5 见上方表。10.1/11.1/12.3/12.4 共同分割第 12 项。8.F1/F2 是两个对端的并行存储视图，不能再加到第 8 项。J 的 1.1/1.2 是 apply 调用与后续接纳等待，5.1/8.1/12.1 是其完整父区间，不能与 H 同号细项直接对齐。

| Profile | Engine | Trial | E2E ms |
|---|---|---:|---:|
| probe-free | HYPERRAFT | 1 | 47.981 |
| probe-free | JRAFT | 1 | 18.135 |
| probe-free | JRAFT | 2 | 14.698 |
| probe-free | HYPERRAFT | 2 | 44.521 |
| probe-free | HYPERRAFT | 3 | 52.312 |
| probe-free | JRAFT | 3 | 12.949 |
| diagnostic | HYPERRAFT | 1 | 80.288 |
| diagnostic | JRAFT | 1 | 38.675 |
| diagnostic | JRAFT | 2 | 34.829 |
| diagnostic | HYPERRAFT | 2 | 88.869 |
| diagnostic | HYPERRAFT | 3 | 111.149 |
| diagnostic | JRAFT | 3 | 34.722 |

### HYPERRAFT · 第 1 次诊断首笔

| Child | Wall ms | Exclusive measured methods (ms) |
|---|---:|---|
| 1.1 | 26.927 | `io.hyperraft.server.write.GroupWrites.accept` 19.921; `io.hyperraft.server.write.GroupWrites.receipt` 3.076; `UNOBSERVED` 1.729; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.761; `io.hyperraft.server.write.WriteCompletionTracker.submit` 0.442; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 0.393; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.178; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.125; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.112; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.093; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.047; `io.hyperraft.server.write.WriteResultStripe.accept` 0.019; `io.hyperraft.server.write.PendingWrites.admit` 0.017; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.008; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.004 |
| 1.2 | 0.265 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 0.244; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.021 |
| 1.3 | 2.192 | `UNOBSERVED` 2.192 |
| 1.4 | 3.401 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 1.738; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 1.099; `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.496; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.025; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.020; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.012; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.010 |
| 3.1 | 0.929 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.566; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.331; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.016; `io.hyperraft.benchmark.account.AccountComputation.result` 0.015 |
| 4.1 | 4.306 | `io.hyperraft.benchmark.account.ReceiptHistory.add` 1.746; `io.hyperraft.benchmark.account.AccountStateMachine.install` 1.167; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 1.043; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.303; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.017; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.017; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.015 |
| 5.1 | 3.633 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 2.541; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.971; `io.hyperraft.runtime.state.WriteApplication.applied` 0.033; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.032; `UNOBSERVED` 0.020; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.016; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.016; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.004 |
| 5.2 | 0.548 | `UNOBSERVED` 0.548 |
| 5.3 | 0.367 | `UNOBSERVED` 0.367 |
| 5.4 | 0.064 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.053; `io.hyperraft.server.write.PendingWrites.drain` 0.005; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.004; `io.hyperraft.server.write.WriteNotice.consumed` 0.003 |
| 5.5 | 4.001 | `io.hyperraft.server.write.WriteResultStripe.drain` 1.819; `io.hyperraft.server.write.WriteReceipt.delivery` 0.723; `io.hyperraft.server.write.WriteReceipt.outcome` 0.380; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.304; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.211; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.183; `io.hyperraft.server.write.PendingWrites.drain` 0.159; `io.hyperraft.server.write.PendingWrites.finish` 0.139; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.019; `io.hyperraft.server.write.WriteDeadlines.remove` 0.017; `io.hyperraft.server.write.WriteReceipt.close` 0.015; `io.hyperraft.runtime.state.WriteApplication.close` 0.013; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.012; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.005; `io.hyperraft.server.write.WriteNotice.close` 0.003; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.002 |
| 5.6 | 4.226 | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 1.398; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 1.363; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.957; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.397; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.032; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.022; `io.hyperraft.observability.metric.ClientObservation.completed` 0.022; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.017; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.014; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.003 |
| 6.1 | 17.105 | `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 5.043; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 3.283; `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 1.812; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 1.561; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 1.560; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 1.087; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.944; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.534; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.419; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.417; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.163; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.133; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.072; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.020; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.015; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.007; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.006; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.006; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.005; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.004; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.003; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 7.1 | 2.268 | `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 1.075; `io.hyperraft.storage.file.DurableFileIo$1.force` 0.890; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.090; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.045; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.045; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.030; `io.hyperraft.storage.log.FileLogStorage.append` 0.028; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.017; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.016; `io.hyperraft.storage.log.LogSegment.append` 0.011; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 9.1 | 13.953 | `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 5.043; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 3.273; `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 1.812; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 1.561; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.944; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.534; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.419; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.163; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.095; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.064; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.020; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.012; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.007; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.006 |
| 9.2 | 7.372 | `UNOBSERVED` 7.372 |
| 9.3 | 1.530 | `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 1.058; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.190; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.159; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.065; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.034; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.013; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 0.004; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 8.1 | 3.321 | `UNOBSERVED` 3.321 |
| 8.2 | 0.236 | `UNOBSERVED` 0.236 |
| 8.3 | 1.979 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.607; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.098; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.080; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.078; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.040; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.015; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.014; `io.hyperraft.storage.log.LogSegment.append` 0.014; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.014; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.4 | 0.123 | `UNOBSERVED` 0.123 |
| 8.5 | 1.713 | `UNOBSERVED` 1.713 |
| 10.1 | 0.424 | `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.190; `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 0.162; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.039; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.011; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.010; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.006; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.001; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.000 |
| 11.1 | 0.812 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.419; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.307; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.036; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.020; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.007; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$7` 0.006; `io.hyperraft.storage.log.FileLogStorage.commit` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 12.3 | 1.106 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.859; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.166; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.030; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.006; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.004; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$8` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.003; `io.hyperraft.runtime.replica.OrderedStorageQueue.lambda$canCommit$0` 0.003; `UNOBSERVED` 0.002; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002 |
| 12.4 | 4.234 | `io.hyperraft.benchmark.account.AccountCodec.decode` 2.181; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 1.281; `UNOBSERVED` 0.748; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.017; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.007 |
| 8.F1 | 1.394 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.941; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.170; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.088; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.058; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.029; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.027; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.024; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.016; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.015; `io.hyperraft.storage.log.LogSegment.append` 0.013; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.F2 | 1.979 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.607; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.098; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.080; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.078; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.040; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.015; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.014; `io.hyperraft.storage.log.LogSegment.append` 0.014; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.014; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |

下面是另一种“显式操作”分区，与上面方法 self 表覆盖相同时间，不能重复相加。5.6 没有 WRITE_RETIRE 操作，操作视图全部 UNOBSERVED 是预期结果；其回调、解码和驱动工作见上面方法视图，并非整段完全没测。

| Focus | Exclusive operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 25.776 |
| 1.1 | `WRITE_RESULT_RESERVE` | 1.151 |
| 5.5 | `UNOBSERVED` | 2.698 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.196 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.341 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.002 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 0.020 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 0.734 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.005 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.004 |
| 5.6 | `UNOBSERVED` | 4.226 |

### JRAFT · 第 1 次诊断首笔

| Child | Wall ms | Exclusive measured methods (ms) |
|---|---:|---|
| 1.1 | 4.412 | `UNOBSERVED` 1.299; `io.hyperraft.benchmark.JraftAccountReplica.append` 1.162; `com.alipay.sofa.jraft.core.NodeImpl.apply` 0.942; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.580; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.256; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.092; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.054; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.018; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.008 |
| 1.2 | 0.000 |  |
| 3.1 | 0.714 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.624; `io.hyperraft.benchmark.account.AccountComputation.result` 0.035; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.028; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.027 |
| 4.1 | 5.554 | `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 2.907; `io.hyperraft.benchmark.account.ReceiptHistory.add` 1.964; `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.591; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.035; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.021; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.020; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.016 |
| 5.1 | 6.843 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 2.168; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 1.418; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.848; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.641; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.363; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.332; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.327; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.251; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.242; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.150; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.066; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.020; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.017 |
| 6.1 | 5.357 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 3.291; `UNOBSERVED` 1.922; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.124; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.012; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 7.1 | 3.048 | `org.rocksdb.RocksDB.write` 2.854; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.065; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.050; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.046; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.023; `UNOBSERVED` 0.011 |
| 9.1 | 7.175 | `UNOBSERVED` 3.741; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 3.291; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.124; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.012; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 9.2 | 10.379 | `UNOBSERVED` 10.379 |
| 9.3 | 0.220 | `UNOBSERVED` 0.220 |
| 8.1 | 10.379 | `UNOBSERVED` 10.379 |
| 12.1 | 3.378 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 1.621; `io.hyperraft.benchmark.account.AccountCodec.decode` 1.617; `UNOBSERVED` 0.083; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.032; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.017; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.007 |
| 8.F1 | 1.319 | `org.rocksdb.RocksDB.write` 1.151; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.058; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.041; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.031; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.023; `UNOBSERVED` 0.014 |
| 8.F2 | 2.235 | `org.rocksdb.RocksDB.write` 2.095; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.039; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.038; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.032; `UNOBSERVED` 0.020; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.011 |

下面是另一种“显式操作”分区，与上面方法 self 表覆盖相同时间，不能重复相加。5.6 没有 WRITE_RETIRE 操作，操作视图全部 UNOBSERVED 是预期结果；其回调、解码和驱动工作见上面方法视图，并非整段完全没测。

| Focus | Exclusive operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 4.412 |

### JRAFT · 第 2 次诊断首笔

| Child | Wall ms | Exclusive measured methods (ms) |
|---|---:|---|
| 1.1 | 6.108 | `io.hyperraft.benchmark.JraftAccountReplica.append` 1.888; `UNOBSERVED` 1.607; `com.alipay.sofa.jraft.core.NodeImpl.apply` 1.227; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.598; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.323; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.285; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.120; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.049; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.012 |
| 1.2 | 0.000 |  |
| 3.1 | 0.893 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 0.830; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.026; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.023; `io.hyperraft.benchmark.account.AccountComputation.result` 0.014 |
| 4.1 | 2.965 | `io.hyperraft.benchmark.account.AccountStateMachine.install` 1.921; `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.448; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.338; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.209; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.020; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.017; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.013 |
| 5.1 | 4.550 | `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 2.232; `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 0.759; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.365; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.305; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.280; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.251; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.234; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.026; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.025; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.022; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.021; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.016; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.015 |
| 6.1 | 4.403 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 2.581; `UNOBSERVED` 1.676; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.130; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.008; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 7.1 | 1.309 | `org.rocksdb.RocksDB.write` 1.121; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.072; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.049; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.036; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.021; `UNOBSERVED` 0.010 |
| 9.1 | 7.563 | `UNOBSERVED` 4.837; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 2.581; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.130; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.008; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 9.2 | 10.409 | `UNOBSERVED` 10.409 |
| 9.3 | 0.065 | `UNOBSERVED` 0.065 |
| 8.1 | 10.409 | `UNOBSERVED` 10.409 |
| 12.1 | 2.276 | `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 1.510; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.644; `UNOBSERVED` 0.070; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.030; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.018; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.005 |
| 8.F1 | 1.924 | `org.rocksdb.RocksDB.write` 1.783; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.056; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.045; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.017; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.015; `UNOBSERVED` 0.009 |
| 8.F2 | 2.345 | `org.rocksdb.RocksDB.write` 2.227; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.051; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.026; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.020; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.014; `UNOBSERVED` 0.007 |

下面是另一种“显式操作”分区，与上面方法 self 表覆盖相同时间，不能重复相加。5.6 没有 WRITE_RETIRE 操作，操作视图全部 UNOBSERVED 是预期结果；其回调、解码和驱动工作见上面方法视图，并非整段完全没测。

| Focus | Exclusive operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 6.108 |

### HYPERRAFT · 第 2 次诊断首笔

| Child | Wall ms | Exclusive measured methods (ms) |
|---|---:|---|
| 1.1 | 44.008 | `io.hyperraft.server.write.GroupWrites.accept` 32.782; `io.hyperraft.server.write.GroupWrites.receipt` 4.841; `io.hyperraft.benchmark.account.AccountCodec.encode` 1.651; `UNOBSERVED` 1.553; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 1.208; `io.hyperraft.server.write.WriteCompletionTracker.submit` 1.096; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.348; `io.hyperraft.server.write.WriteResultStripe.accept` 0.215; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.206; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.032; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.024; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.021; `io.hyperraft.server.write.PendingWrites.admit` 0.018; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.008; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.005 |
| 1.2 | 0.620 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 0.596; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.024 |
| 1.3 | 1.871 | `UNOBSERVED` 1.871 |
| 1.4 | 0.640 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.300; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.209; `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.074; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.022; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.017; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.009; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.009 |
| 3.1 | 2.458 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 2.405; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.024; `io.hyperraft.benchmark.account.AccountComputation.result` 0.016; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.013 |
| 4.1 | 1.936 | `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.959; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.602; `io.hyperraft.benchmark.account.ReceiptHistory.add` 0.339; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.016; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.012; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.005; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.003 |
| 5.1 | 2.472 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 1.780; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.445; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.150; `io.hyperraft.runtime.state.WriteApplication.applied` 0.030; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.027; `UNOBSERVED` 0.025; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.011; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.003 |
| 5.2 | 0.107 | `UNOBSERVED` 0.107 |
| 5.3 | 0.175 | `UNOBSERVED` 0.175 |
| 5.4 | 0.049 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.040; `io.hyperraft.server.write.PendingWrites.drain` 0.004; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.003; `io.hyperraft.server.write.WriteNotice.consumed` 0.002 |
| 5.5 | 5.061 | `io.hyperraft.server.write.WriteReceipt.outcome` 4.488; `io.hyperraft.server.write.WriteReceipt.delivery` 0.284; `io.hyperraft.server.write.PendingWrites.finish` 0.129; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.036; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.022; `io.hyperraft.server.write.WriteDeadlines.remove` 0.018; `io.hyperraft.runtime.state.WriteApplication.close` 0.013; `io.hyperraft.server.write.PendingWrites.drain` 0.013; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.013; `io.hyperraft.server.write.WriteReceipt.close` 0.012; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.010; `io.hyperraft.server.write.WriteResultStripe.drain` 0.008; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.005; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.005; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.003; `io.hyperraft.server.write.WriteNotice.close` 0.002 |
| 5.6 | 0.882 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 0.313; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.205; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.188; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.051; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.039; `io.hyperraft.observability.metric.ClientObservation.completed` 0.033; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.022; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.017; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.013; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.003 |
| 6.1 | 21.281 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 7.732; `io.hyperraft.runtime.replica.ReplicaAgent.step` 3.340; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 2.957; `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 2.864; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 1.342; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 1.096; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 1.048; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.352; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.232; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.101; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.060; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.050; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.032; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.016; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.014; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.007; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.006; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.006; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.005; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.004; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.002 |
| 7.1 | 2.116 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.798; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.082; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.059; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.044; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.033; `io.hyperraft.storage.log.FileLogStorage.append` 0.026; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.021; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.013; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.011; `io.hyperraft.storage.log.LogSegment.append` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 9.1 | 14.556 | `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 7.732; `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 2.864; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 1.342; `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 1.088; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 1.048; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.232; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.066; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.062; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.050; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.032; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.016; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.012; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.006; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.006 |
| 9.2 | 7.680 | `UNOBSERVED` 7.680 |
| 9.3 | 2.670 | `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 1.784; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.446; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.104; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.055; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.044; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$2` 0.037; `io.hyperraft.runtime.replica.AcceptedLeaderLog.durable` 0.030; `io.hyperraft.server.write.GroupWrites.lambda$new$0` 0.021; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.019; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.017; `io.hyperraft.runtime.replica.LeaderReplicationFlow.appendDurable` 0.016; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.015; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.013; `io.hyperraft.server.write.WriteNotice.signal` 0.012; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.008; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.008; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.007; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.006; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.004; `io.hyperraft.server.write.WriteReceipt.lambda$subscribe$0` 0.004; `UNOBSERVED` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.003; `io.hyperraft.runtime.replica.OrderedStorageQueue.lambda$canCommit$0` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002 |
| 8.1 | 1.713 | `UNOBSERVED` 1.713 |
| 8.2 | 0.313 | `UNOBSERVED` 0.313 |
| 8.3 | 0.884 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.533; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.075; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.070; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.062; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.036; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.034; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.023; `io.hyperraft.storage.log.LogSegment.append` 0.016; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.015; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.4 | 0.152 | `UNOBSERVED` 0.152 |
| 8.5 | 4.617 | `UNOBSERVED` 4.617 |
| 10.1 | 0.766 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.338; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.070; `UNOBSERVED` 0.059; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.045; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 0.044; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.033; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.030; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.017; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.016; `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 0.012; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.010; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.010; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.010; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.009; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.008; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.007; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.007; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.007; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.007; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.006; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.005; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.005; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.005; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.003; `io.hyperraft.runtime.replica.OrderedStorageQueue.lambda$canCommit$0` 0.002 |
| 11.1 | 0.423 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.311; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.034; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.033; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.018; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.007; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$7` 0.006; `io.hyperraft.storage.log.FileLogStorage.commit` 0.004; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.004; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.002 |
| 12.3 | 1.164 | `UNOBSERVED` 1.121; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.023; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$8` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.002 |
| 12.4 | 1.331 | `UNOBSERVED` 0.664; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.627; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.019; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.014; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.007 |
| 8.F1 | 0.884 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.533; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.075; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.070; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.062; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.036; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.034; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.023; `io.hyperraft.storage.log.LogSegment.append` 0.016; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.015; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.F2 | 1.330 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.924; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.123; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.095; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.058; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.030; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.022; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.019; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.017; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.013; `io.hyperraft.storage.log.LogSegment.append` 0.013; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.008; `io.hyperraft.storage.log.FileLogStorage.publish` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |

下面是另一种“显式操作”分区，与上面方法 self 表覆盖相同时间，不能重复相加。5.6 没有 WRITE_RETIRE 操作，操作视图全部 UNOBSERVED 是预期结果；其回调、解码和驱动工作见上面方法视图，并非整段完全没测。

| Focus | Exclusive operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 42.467 |
| 1.1 | `WRITE_RESULT_RESERVE` | 1.541 |
| 5.5 | `UNOBSERVED` | 4.630 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.034 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.072 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.002 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 0.022 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 0.291 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.005 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.005 |
| 5.6 | `UNOBSERVED` | 0.882 |

### HYPERRAFT · 第 3 次诊断首笔

| Child | Wall ms | Exclusive measured methods (ms) |
|---|---:|---|
| 1.1 | 45.878 | `io.hyperraft.server.write.GroupWrites.accept` 32.271; `io.hyperraft.server.write.GroupWrites.receipt` 6.533; `UNOBSERVED` 3.721; `io.hyperraft.server.write.WriteCompletionTracker.submit` 0.926; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.739; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.563; `io.hyperraft.runtime.state.PendingApplyResults.reserve` 0.367; `io.hyperraft.server.write.PendingWrites.admit` 0.295; `io.hyperraft.benchmark.HyperRaftNormalLane.submit` 0.287; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.055; `io.hyperraft.server.write.WriteResultStripe.accept` 0.044; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.033; `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` 0.030; `io.hyperraft.server.write.GroupWrites.lambda$accept$2` 0.008; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.004 |
| 1.2 | 0.155 | `io.hyperraft.runtime.replica.ReplicaInbox.enqueueOwnedAppend` 0.137; `io.hyperraft.server.write.GroupWrites.lambda$receipt$4` 0.018 |
| 1.3 | 0.984 | `UNOBSERVED` 0.984 |
| 1.4 | 0.608 | `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.297; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.184; `io.hyperraft.runtime.replica.LeaderLogReservations.reserve` 0.065; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.023; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.018; `io.hyperraft.runtime.replica.ReplicaInbox.lambda$appendWork$4` 0.011; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$append$0` 0.008 |
| 3.1 | 2.810 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 2.750; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.026; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.018; `io.hyperraft.benchmark.account.AccountComputation.result` 0.016 |
| 4.1 | 6.992 | `io.hyperraft.benchmark.account.ReceiptHistory.add` 3.897; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 2.226; `io.hyperraft.benchmark.account.AccountStateMachine.install` 0.828; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.018; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.013; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.006; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.005 |
| 5.1 | 1.095 | `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 0.770; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.212; `io.hyperraft.runtime.state.WriteApplication.applied` 0.035; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.025; `UNOBSERVED` 0.024; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.017; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.008; `io.hyperraft.server.write.GroupWrites.lambda$receipt$3` 0.004 |
| 5.2 | 0.597 | `UNOBSERVED` 0.597 |
| 5.3 | 0.326 | `UNOBSERVED` 0.326 |
| 5.4 | 0.203 | `io.hyperraft.server.write.WriteReceipt.outcome` 0.192; `io.hyperraft.server.write.PendingWrites.drain` 0.005; `io.hyperraft.server.write.GroupWrites.lambda$drain$5` 0.003; `io.hyperraft.server.write.WriteNotice.consumed` 0.002 |
| 5.5 | 1.897 | `io.hyperraft.server.write.PendingWrites.finish` 0.550; `io.hyperraft.server.write.WriteReceipt.delivery` 0.494; `io.hyperraft.server.write.WriteResultStripe.deliver` 0.312; `io.hyperraft.server.write.WriteReceipt.outcome` 0.261; `io.hyperraft.server.write.WriteReceipt.close` 0.152; `io.hyperraft.observability.metric.ClientObservation.inflightReleased` 0.024; `io.hyperraft.runtime.state.PendingApplyResults.release` 0.023; `io.hyperraft.server.write.WriteDeadlines.remove` 0.018; `io.hyperraft.server.write.PendingWrites.drain` 0.014; `io.hyperraft.runtime.state.WriteApplication.close` 0.013; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.011; `io.hyperraft.server.write.WriteResultStripe.drain` 0.009; `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` 0.006; `io.hyperraft.runtime.state.WriteApplication.bytes` 0.005; `io.hyperraft.runtime.state.ApplyResultNotification.close` 0.003; `io.hyperraft.server.write.WriteNotice.close` 0.003 |
| 5.6 | 5.133 | `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 1.594; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 1.412; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.693; `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` 0.635; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.622; `io.hyperraft.observability.metric.ClientObservation.completed` 0.094; `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` 0.041; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.026; `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` 0.014; `io.hyperraft.server.write.WriteCompletionTracker.result` 0.003 |
| 6.1 | 19.054 | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 4.679; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 4.018; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 2.067; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 1.850; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 1.396; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 1.194; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.960; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.927; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.638; `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 0.586; `io.hyperraft.runtime.replica.ReplicaInboxWork$Appends.execute` 0.500; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.076; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.068; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.029; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.016; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.015; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.005; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.005; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.003; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 7.1 | 2.459 | `io.hyperraft.storage.file.DurableFileIo$1.force` 2.120; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.094; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.064; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.045; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.040; `io.hyperraft.storage.log.FileLogStorage.append` 0.022; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.018; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.014; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.012; `io.hyperraft.storage.log.LogSegment.append` 0.010; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.004; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 9.1 | 15.115 | `io.hyperraft.runtime.replica.LeaderAppendFlow.persist` 4.671; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 4.018; `io.hyperraft.runtime.replica.LeaderReplicationFlow.prepareAppend` 1.850; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 1.396; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.960; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.927; `io.hyperraft.runtime.replica.ReplicaStorage.submitAppend` 0.586; `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.575; `io.hyperraft.runtime.replica.LeaderReplicationFlow.sendAppend` 0.064; `io.hyperraft.runtime.replica.AcceptedLeaderLog.accept` 0.029; `io.hyperraft.runtime.replica.ReplicaPeerChannel.lambda$peers$0` 0.016; `io.hyperraft.runtime.replica.LeaderAppendFlow.append` 0.012; `io.hyperraft.runtime.replica.LeaderAppendFlow.lambda$persist$1` 0.005; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.005 |
| 9.2 | 8.345 | `UNOBSERVED` 8.345 |
| 9.3 | 1.013 | `io.hyperraft.runtime.replica.ReplicaPeerChannel.replicate` 0.405; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.395; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.134; `io.hyperraft.runtime.replica.LeaderReplicationFlow.acceptedReplication` 0.053; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.nextIndex` 0.013; `io.hyperraft.runtime.replica.AcceptedLeaderLog.next` 0.004; `io.hyperraft.runtime.replica.PendingDurableAcknowledgements.promote` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.001 |
| 8.1 | 1.292 | `UNOBSERVED` 1.292 |
| 8.2 | 0.346 | `UNOBSERVED` 0.346 |
| 8.3 | 1.967 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.480; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.124; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.123; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.089; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.036; `io.hyperraft.storage.log.FileLogStorage.publish` 0.029; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.022; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.017; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.016; `io.hyperraft.storage.log.LogSegment.append` 0.013; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 8.4 | 0.145 | `UNOBSERVED` 0.145 |
| 8.5 | 4.595 | `UNOBSERVED` 4.595 |
| 10.1 | 0.764 | `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.295; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.217; `io.hyperraft.runtime.replica.OrderedStorageQueue.submit` 0.177; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.015; `io.hyperraft.runtime.replica.ReplicaStorage.submitCommit` 0.014; `io.hyperraft.runtime.replica.ReplicaStorage.submit` 0.007; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.005; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.005; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.004; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.003; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.003; `UNOBSERVED` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.001; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.001 |
| 11.1 | 0.874 | `io.hyperraft.storage.file.DurableFileIo$1.force` 0.746; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.047; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.030; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.020; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.006; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$7` 0.005; `io.hyperraft.storage.log.FileLogStorage.commit` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |
| 12.3 | 1.667 | `io.hyperraft.runtime.replica.OrderedStorageQueue.lambda$canCommit$0` 1.527; `io.hyperraft.runtime.replica.ReplicaAgent.progressWhileStoring` 0.066; `io.hyperraft.runtime.replica.ReplicaStorage.complete` 0.021; `io.hyperraft.runtime.replica.LeaderReplicationFlow.advanceCommit` 0.009; `io.hyperraft.runtime.replica.ReplicaAgent.stepOwner` 0.005; `io.hyperraft.runtime.replica.LeaderProgressBatch.flush` 0.004; `io.hyperraft.runtime.replica.ReplicaAgent.step` 0.004; `io.hyperraft.runtime.replica.OrderedStorageQueue.completed` 0.004; `io.hyperraft.runtime.replica.LeaderReplicationFlow.lambda$advanceCommit$8` 0.003; `io.hyperraft.runtime.replica.ReplicaInbox.appendWork` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.finishTurn` 0.003; `io.hyperraft.runtime.replica.LeaderReplicationFlow.finishTurn` 0.003; `io.hyperraft.runtime.replica.ReplicaStorage.beginTurn` 0.003; `io.hyperraft.runtime.replica.LeaderProgressBatch.finish` 0.002; `UNOBSERVED` 0.002; `io.hyperraft.runtime.replica.ReplicaStorage.completeBatch` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.beginOwnerBatch` 0.002; `io.hyperraft.runtime.replica.OrderedStorageQueue.finishOwnerBatch` 0.002; `io.hyperraft.runtime.replica.LeaderReplicationFlow.flushProgress` 0.002 |
| 12.4 | 16.693 | `io.hyperraft.benchmark.account.AccountCodec.decode` 15.992; `UNOBSERVED` 0.658; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.021; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.014; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.007 |
| 8.F1 | 2.206 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.208; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.774; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.062; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.045; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.030; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.021; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.018; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.014; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.011; `io.hyperraft.storage.log.LogSegment.append` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.008; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.FileLogStorage.publish` 0.003 |
| 8.F2 | 1.967 | `io.hyperraft.storage.file.DurableFileIo$1.force` 1.480; `io.hyperraft.storage.file.DurableFileIo$1.write` 0.124; `io.hyperraft.runtime.replica.OrderedStorageQueue.consume` 0.123; `io.hyperraft.storage.log.ActiveSegmentWriter.append` 0.089; `io.hyperraft.storage.log.LogMetadataJournal.force` 0.036; `io.hyperraft.storage.log.FileLogStorage.publish` 0.029; `io.hyperraft.storage.log.LogMetadataJournal.publish` 0.022; `io.hyperraft.storage.log.LogRecordCodec.encode` 0.017; `io.hyperraft.storage.log.ActiveSegmentWriter.bind` 0.016; `io.hyperraft.storage.log.LogSegment.append` 0.013; `io.hyperraft.storage.log.LogMetadataJournalCodec.encodeUpdate` 0.009; `io.hyperraft.storage.log.LogMetadataJournalCodec.checked` 0.005; `io.hyperraft.storage.log.LogMetadataJournal.validateProgress` 0.003 |

下面是另一种“显式操作”分区，与上面方法 self 表覆盖相同时间，不能重复相加。5.6 没有 WRITE_RETIRE 操作，操作视图全部 UNOBSERVED 是预期结果；其回调、解码和驱动工作见上面方法视图，并非整段完全没测。

| Focus | Exclusive operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 42.629 |
| 1.1 | `WRITE_RESULT_RESERVE` | 3.248 |
| 5.5 | `UNOBSERVED` | 0.709 |
| 5.5 | `WRITE_RETIRE_CLIENT_METRIC` | 0.305 |
| 5.5 | `WRITE_RETIRE_CLOSE` | 0.199 |
| 5.5 | `WRITE_RETIRE_CREDIT` | 0.004 |
| 5.5 | `WRITE_RETIRE_DEADLINE` | 0.167 |
| 5.5 | `WRITE_RETIRE_DELIVERY_CREATE` | 0.504 |
| 5.5 | `WRITE_RETIRE_DELIVERY_ENQUEUE` | 0.004 |
| 5.5 | `WRITE_RETIRE_QUEUE_METRIC` | 0.005 |
| 5.6 | `UNOBSERVED` | 5.133 |

### JRAFT · 第 3 次诊断首笔

| Child | Wall ms | Exclusive measured methods (ms) |
|---|---:|---|
| 1.1 | 4.861 | `UNOBSERVED` 1.474; `io.hyperraft.benchmark.JraftAccountReplica.append` 1.322; `com.alipay.sofa.jraft.core.NodeImpl.apply` 0.913; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.617; `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` 0.344; `io.hyperraft.benchmark.account.AccountCodec.writeRequest` 0.107; `io.hyperraft.benchmark.JraftAccountLane.submit` 0.057; `com.alipay.sofa.jraft.core.NodeImpl.lambda$apply$6` 0.020; `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` 0.008 |
| 1.2 | 0.000 |  |
| 3.1 | 2.335 | `io.hyperraft.benchmark.account.AccountComputation.prepare` 2.214; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.081; `io.hyperraft.benchmark.account.AccountComputation.lambda$prepare$0` 0.024; `io.hyperraft.benchmark.account.AccountComputation.result` 0.016 |
| 4.1 | 5.502 | `io.hyperraft.benchmark.account.ReceiptHistory.add` 2.649; `io.hyperraft.benchmark.account.AccountStateMachine.install` 1.968; `io.hyperraft.benchmark.account.AccountHistoryPolicy$2.install` 0.817; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.021; `io.hyperraft.benchmark.account.ReceiptHistory.copyOf` 0.018; `io.hyperraft.benchmark.account.OutboxHistory.copyOf` 0.016; `io.hyperraft.benchmark.account.OutboxHistory.addEvent` 0.013 |
| 5.1 | 4.104 | `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` 1.460; `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` 0.631; `io.hyperraft.benchmark.account.AccountCodec.lambda$encodeResult$4` 0.524; `io.hyperraft.benchmark.account.AccountCodec.decodeResult` 0.482; `io.hyperraft.benchmark.JraftAccountLane.lambda$submit$0` 0.239; `io.hyperraft.benchmark.account.AccountCodec.readResult` 0.233; `io.hyperraft.benchmark.account.AccountCodec.encodeResult` 0.197; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.158; `io.hyperraft.benchmark.account.AccountCodec.writeResult` 0.090; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.032; `io.hyperraft.benchmark.account.AccountCodec.encode` 0.022; `io.hyperraft.benchmark.account.AccountCodec.decode` 0.022; `io.hyperraft.benchmark.JraftAccountReplica.lambda$append$0` 0.014 |
| 6.1 | 3.389 | `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 3.147; `UNOBSERVED` 0.134; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.093; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.008; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 7.1 | 2.047 | `org.rocksdb.RocksDB.write` 1.835; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.083; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.051; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.040; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.025; `UNOBSERVED` 0.013 |
| 9.1 | 7.231 | `UNOBSERVED` 3.976; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.appendEntries` 3.147; `com.alipay.sofa.jraft.core.NodeImpl.executeApplyingTasks` 0.093; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.lambda$appendEntries$4` 0.008; `com.alipay.sofa.jraft.storage.impl.LogManagerImpl.checkAndResolveConflict` 0.007 |
| 9.2 | 9.326 | `UNOBSERVED` 9.326 |
| 9.3 | 0.044 | `UNOBSERVED` 0.044 |
| 8.1 | 9.326 | `UNOBSERVED` 9.326 |
| 12.1 | 1.319 | `io.hyperraft.benchmark.account.AccountCodec.decode` 0.610; `com.alipay.sofa.jraft.core.FSMCallerImpl.doCommitted` 0.590; `UNOBSERVED` 0.064; `io.hyperraft.benchmark.account.AccountCodec.lambda$decode$3` 0.034; `io.hyperraft.benchmark.account.AccountCodec.readRequest` 0.016; `io.hyperraft.benchmark.account.AccountStateMachine.applyRequest` 0.005 |
| 8.F1 | 0.860 | `org.rocksdb.RocksDB.write` 0.755; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.038; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.026; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 0.017; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.014; `UNOBSERVED` 0.009 |
| 8.F2 | 2.259 | `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.lambda$appendEntries$1` 1.846; `org.rocksdb.RocksDB.write` 0.331; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.addDataBatch` 0.035; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.executeBatch` 0.026; `com.alipay.sofa.jraft.storage.impl.RocksDBLogStorage.appendEntries` 0.012; `UNOBSERVED` 0.009 |

下面是另一种“显式操作”分区，与上面方法 self 表覆盖相同时间，不能重复相加。5.6 没有 WRITE_RETIRE 操作，操作视图全部 UNOBSERVED 是预期结果；其回调、解码和驱动工作见上面方法视图，并非整段完全没测。

| Focus | Exclusive operation | ms |
|---|---|---:|
| 1.1 | `UNOBSERVED` | 4.861 |

所有三次完整分区、调用树和 JVM 重叠保存在 `single-summary.json`；JVM 重叠只是同时发生的证据，不能与耗时相加，不能自动认定为根因。
