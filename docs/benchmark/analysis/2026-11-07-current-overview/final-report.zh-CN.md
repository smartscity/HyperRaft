# 当前普通写入性能：总览 → 十二步骤

整理日期 2026-11-07。HEAD f934ced；实测源码 7a8dd64，测量日期 2026-11-05。提交与工作区核对确认：生产源码、构建、harness 一致，只有文档变化。本次沿用对应当前代码的实测，未重跑 Benchmark。当前默认为组合 W1；W2 与 COMMIT_ONLY 是对照，不能冒充默认。

[Actions 42042523520 · attempt 2](https://github.com/smartscity/HyperRaft/actions/runs/42042523520)

## 一、总：全程与资源核心位置

当前 W1 无探针均值约为 JRaft 的 2 倍。执行校验 PASS；组合整体性能收益 NOT_MET。主要诊断差距在准入与提交前推进，尚不能单独归因为网络或磁盘。

| Load / window | HyperRaft Mean / P99 / P99.9 ms | JRaft Mean / P99 / P99.9 ms | H Mean Δ |
|---|---:|---:|---:|
| fixed-default / W1 | 20.198 / 56.407 / 77.637 | 9.949 / 24.711 / 30.653 | +103.02% |
| fixed-default / W2 | 18.642 / 49.990 / 67.445 | 11.094 / 26.243 / 36.803 | +68.04% |
| fixed-history / W1 | 14.697 / 24.445 / 29.752 | 7.499 / 15.672 / 27.861 | +95.98% |
| fixed-history / W2 | 13.276 / 25.647 / 36.575 | 6.801 / 16.845 / 20.257 | +95.21% |

| Load / window | HyperRaft TPS | JRaft TPS |
|---|---:|---:|
| fixed-default / W1 | 3091.0 | 5955.7 |
| fixed-default / W2 | 3332.7 | 5325.1 |
| fixed-history / W1 | 4290.4 | 8036.0 |
| fixed-history / W2 | 4744.8 | 8647.8 |

吞吐按三轮成功请求总数 / 测量区间总时长计算，不是峰值容量。

核心位置为独立诊断样本的 Mean / P99 ms，**不是可相加的资源账单**。网络项包含 Follower 落盘及 ACK 消费，磁盘项包含软件路径；纯 RTT、纯设备服务、JVM/GC/抢占独占时间均 UNKNOWN。

| 核心位置 | 步骤 | HyperRaft | JRaft |
|---|---:|---:|---:|
| 内存队列 / 准入 | 1 | 8.905 / 55.844 | 1.172 / 7.467 |
| 共享 I/O 排队 | 6 | 1.715 / 9.908 | 0.725 / 4.260 |
| Leader 磁盘持久化 | 7 | 4.274 / 9.502 | 1.416 / 5.058 |
| 网络 + Follower 落盘 + ACK | 8 | 12.849 / 28.171 | 9.446 / 22.535 |
| 接纳至提交派发（复合区间） | 9 | 25.692 / 48.357 | 11.846 / 27.058 |
| commit 任务排队 | 10 | 0.577 / 2.984 | N/A |
| commit 元数据落盘 | 11 | 2.286 / 6.511 | N/A |
| 提交派发至 Apply（复合区间） | 12 | 12.537 / 76.518 | 12.134 / 48.810 |
| CPU 业务计算 | 3 | 0.083 / 1.429 | 0.077 / 2.047 |
| 内存状态安装 | 4 | 0.055 / 1.009 | 0.065 / 1.906 |
| 结果完成 / 驱动观察 | 5 | 2.018 / 11.263 | 0.122 / 3.320 |

![Overview](overview.zh-CN.svg)

诊断全程 H 49.291 / 132.162 ms、J 25.415 / 69.102 ms。顺序路径 1→9→12→3→4→5 的同请求均值可加，2=9+12。全程均值差约 23.876 ms，其中 1/9 差 7.733/13.846 ms，合计约 90.4%。这是位置分解，不是独占资源归因。6/7/8 嵌于 9，10/11 嵌于 12，不能重复累加；P99 不可相加。诊断与无探针不同样本，不可互相相减。

```mermaid
flowchart LR
  subgraph H["HyperRaft COMMIT + wake + order"]
    direction TB
    H1["1. 准入等待<br/>8.905 / 55.844 ms<br/>调度 / 内存"]
    H9["9. 接纳至提交派发<br/>25.692 / 48.357 ms<br/>调度 + 磁盘 + 复制"]
    H12["12. 提交派发至 Apply<br/>12.537 / 76.518 ms<br/>提交持久化 / Apply 调度"]
    H3["3. 业务计算<br/>0.083 / 1.429 ms<br/>CPU"]
    H4["4. 状态安装<br/>0.055 / 1.009 ms<br/>CPU / 堆分配"]
    H5["5. 结果交付<br/>2.018 / 11.263 ms<br/>调度 / 内存"]
    H1 --> H9 --> H12 --> H3 --> H4 --> H5
  end
  subgraph J["JRaft SHARED"]
    direction TB
    J1["1. 准入等待<br/>1.172 / 7.467 ms<br/>调度 / 内存"]
    J9["9. 接纳至提交派发<br/>11.846 / 27.058 ms<br/>调度 + 磁盘 + 复制"]
    J12["12. 提交派发至 Apply<br/>12.134 / 48.810 ms<br/>前序 Apply / 调度"]
    J3["3. 业务计算<br/>0.077 / 2.047 ms<br/>CPU"]
    J4["4. 状态安装<br/>0.065 / 1.906 ms<br/>CPU / 堆分配"]
    J5["5. 结果交付<br/>0.122 / 3.320 ms<br/>调度 / 内存"]
    J1 --> J9 --> J12 --> J3 --> J4 --> J5
  end
  H ~~~ J
  classDef hyper fill:#edf5ff,stroke:#2075bc,color:#18334a
  classDef jraft fill:#fff4e8,stroke:#ca7632,color:#513313
  classDef focus fill:#fff0ef,stroke:#c84d42,color:#6e211c
  class H12,H3,H4,H5 hyper
  class J1,J9,J12,J3,J4,J5 jraft
  class H1,H9 focus
```

[Rendered flow](flow.zh-CN.svg)


[Boundary definitions and reducers](../../../../scripts/benchmark/normal_stage_analysis.py) · [Raw per-position statistics](../2026-11-05-commit-wakeup/review-data.json)

## 二、分：十二步骤根因、方案与排除记录

“部分确认”不是完整根因。UNKNOWN 明示尚未识别；N/A 是无同义测量，不是零。**本配置未奏效不等于永久排除**；T 编号见第三部分。

### 1. 准入等待

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 8.905 / 55.844 | 1.172 / 7.467 | +7.733 ms / +659.99% |

- **根因状态与证据**：部分确认：普通 append 等唯一 storage 槽；队列驻留 7.909 ms，占 88.81%；APPEND/COMMIT 槽交集 2.797/2.395 ms。源码解释等待来源，尚不能独占解释跨引擎差额，准入终点也不同。
- **可能方案与验证**：关联批次、slot 释放、future 发布、owner 消费，验证有界合批；流水化前明确索引、term、失败回执所有权，验证低负载尾部及跨 Group 公平性。
- **已尝试 / 排除范围**：T1 单独唤醒 9.502→9.860 ms；T3 均值改善但 P99 退步；T6 不支持把全部驻留归因于锁。

### 2. 接纳至 Apply（9+12）

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 38.230 / 106.513 | 23.980 / 64.071 | +14.250 ms / +59.42% |

- **根因状态与证据**：已确认等于 9+12，主要差距在 9；没有独立于子步骤的新根因，不可重复累计。
- **可能方案与验证**：同请求 9+12、1+9+12 与无探针 E2E 联合验收，检查等待迁移。
- **已尝试 / 排除范围**：T3 相对基线增加 1.446 ms，排除“末段变快代表整体变快”。

### 3. 业务计算

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 0.083 / 1.429 | 0.077 / 2.047 | +0.006 ms / +8.08% |

- **根因状态与证据**：UNKNOWN：均值差仅约 0.006 ms 且 P99 更低。相同 SHARED 业务；无 CPU、编译或暂停归因。
- **可能方案与验证**：相同输入做 CPU/分配剖析，保持余额、回执、outbox 与结果等价。
- **已尝试 / 排除范围**：T1/T2/T3 不是计算算法对照，无已证伪的具体计算方案。

### 4. 状态安装

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 0.055 / 1.009 | 0.065 / 1.906 | -0.010 ms / -15.66% |

- **根因状态与证据**：观测上优于 JRaft；优势的因果 UNKNOWN。结构共享存在，不等于证明跨引擎差额由它造成。
- **可能方案与验证**：保留不可变状态和完整历史，以分配/CPU 证据决定优化，验证旧根不变。
- **已尝试 / 排除范围**：历史 COPY/SHARED 只评估复制成本，不能解释本轮全部差额；无已排除安装方案。

### 5. 结果交付

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 2.018 / 11.263 | 0.122 / 3.320 | +1.896 ms / +1553.58% |

- **根因状态与证据**：UNKNOWN：2.018 对 0.122 ms，包含结果处理、Future、回调、驱动观察。不能全部算网络。
- **可能方案与验证**：拆编码、Future 完成、回调和驱动观察时刻及线程；保持 Apply 后成功。
- **已尝试 / 排除范围**：T3 2.020→2.018 ms 几乎未变；T4 W2 为 2.750 ms；未解决不代表所有 Future 方案无效。

### 6. 存储任务排队

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 1.715 / 9.908 | 0.725 / 4.260 | +0.990 ms / +136.59% |

- **根因状态与证据**：共享 I/O 执行器排队/准备路径已知；批次频率、抢占和探针各占多少 UNKNOWN，不是纯磁盘服务。
- **可能方案与验证**：逐批关联提交、开始、队列深度及实际条目/字节，再评估有界执行器与公平性。
- **已尝试 / 排除范围**：T1 1.642→1.763 ms；T3 为 1.715 ms，不支持更早唤醒必然改善队列。

### 7. Leader 日志持久化

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 4.274 / 9.502 | 1.416 / 5.058 | +2.857 ms / +201.74% |

- **根因状态与证据**：源码：FileLogStorage 日志写入及持久化元数据更新，对方为 RocksDB。H 实际批次 14.91 条；存储协议、批次、系统调用与调度的份额 UNKNOWN。
- **可能方案与验证**：逐批测 WAL/元数据/目录 force、实际大小与服务时间；同同步语义验证合批、专用磁盘和崩溃恢复。
- **已尝试 / 排除范围**：T3 4.754→4.274 ms 有局部收益；T1 批次 14.56 条、该段 5.602 ms。关闭 sync 未试且不是等价优化。

### 8. 首次发送至 ACK

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 12.849 / 28.171 | 9.446 / 22.535 | +3.403 ms / +36.03% |

- **根因状态与证据**：部分已知：传输、Follower 排队/落盘、ACK 回传和 Leader 消费混合。纯 RTT 与各方份额 UNKNOWN，同机结果不证明跨机网络劣势。
- **可能方案与验证**：补发送/接收、Follower durable、ACK 发出/收到/消费，跨机处理时钟偏差后隔离网络与落盘。
- **已尝试 / 排除范围**：T5 参数对齐后仍慢，排除“全部是参数差”；T4 W2 本段 15.490 ms，增窗并非每段都快。

### 9. 接纳至提交派发

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 25.692 / 48.357 | 11.846 / 27.058 | +13.846 ms / +116.89% |

- **根因状态与证据**：已确认分区：接纳→首发 10.226 ms，首发→durable 与 ACK 均已观测 12.849 ms，两者具备→派发 2.618 ms。单槽/窗口约束仍在，末段非精确 future-ready 等待。
- **可能方案与验证**：补 COMMIT_ONLY W2；固定实际批次后实验唤醒/合批，补 future 发布和 owner 消费。保留 quorum、term、durable 资格。
- **已尝试 / 排除范围**：T3 末段省 0.531 ms，前段增加约 0.768 ms，整段增加 0.237 ms；T2 未改善整段；T4 有收益与尾部代价。

### 10. commit 任务排队

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 0.577 / 2.984 | N/A | N/A |

- **根因状态与证据**：N/A：H 有独立 commit I/O 排队标记，J 无同义独立边界。不能定义跨引擎根因；缺失不等于零。
- **可能方案与验证**：H 内检查提交频率、共享队列与合并，保持恢复提交边界与失败行为；跨引擎看上层路径。
- **已尝试 / 排除范围**：T3 H 0.702→0.577 ms 且 P99 改善；不据此对 J 排名。

### 11. commit 元数据持久化

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 2.286 / 6.511 | N/A | N/A |

- **根因状态与证据**：N/A：H 显式 commit 元数据持久化、替换及目录 force；J 无同义标记。恢复策略差异已知，成本差额 UNKNOWN。
- **可能方案与验证**：量化每次 force；合并/格式改动前证明崩溃恢复、提交单调性、成功边界不变。
- **已尝试 / 排除范围**：T3 2.437→2.286 ms 但 P99 上升。删除持久化/关闭 sync 未试且非等价方案。

### 12. 提交派发至 Apply

| H Mean / P99 ms | J Mean / P99 ms | Mean gap / relative gap |
|---:|---:|---:|
| 12.537 / 76.518 | 12.134 / 48.810 | +0.404 ms / +3.33% |

- **根因状态与证据**：部分已知：H 含 commit 持久化及 Apply 推进，J 是自身提交后路径。H 对基线退步主要落在 owner 回调后（7.519→9.062 ms）；排队、前序业务、抢占份额 UNKNOWN。
- **可能方案与验证**：拆提交发布、Apply 入队/开始、读取及前序业务，检查第 9 项等待迁移，保持共享有界执行器。
- **已尝试 / 排除范围**：T3 11.328→12.537 ms；T4 W2 13.572 ms，未解决 Apply 等待；其他 Apply 策略尚未排除。

## 三、试验台账与下一步

| ID | 方案 | 结果 | 处理结论 |
|---|---|---|---|
| T1 | 单独唤醒 | Empty Mean −2.17%; history +4.08%; batch 17.07→14.56 | 不支持全面获益，局部回收收益保留 |
| T2 | 单独提前检查 | History Mean +6.25%, P99 +85.61% | 不推荐单独推广，其他策略未排除 |
| T3 | 组合 W1 | Empty Mean −1.02%, P99.9 +9.23%; history Mean +1.75% | Broad NOT_MET |
| T4 | 组合 W2 | vs COMMIT_BASE Mean −8.65%/−8.10%; vs W1 history P99 +4.92%, P99.9 +22.93% | 有条件保留；缺 COMMIT_ONLY W2 |
| T5 | 对齐 JRaft 参数 | W1/W2, 32 entries, 49152 B | 仍有差距，排除仅参数差解释一切 |
| T6 | 上一轮 ACK 优先 / 缩锁拆分 | ACK+COMMIT empty Mean +15.82%; unlock with continuation +7.18%/+2.53% | 历史内部对照不支持推广；负载相关 |
| T7 | COMMIT_ONLY W2 / bounded coalescing / future-ready probes | NOT RUN | 待验证，不是已排除 |

T1–T5 来自本轮同 runner 对照；T6 是上一轮自己的内部对照，不跨 run 相减绝对耗时。批次变小已测得，但造成多少延迟仍须逐批 force/服务证据。

优先级：P0 补 COMMIT_ONLY W2；P1 关联批次、force、队列及 owner 回收再验证有界合批；P2 拆 5/12。每次只改一个可归因因素，检查相同工作量、三轮方向、Mean/P99/P99.9、正确性。不能放宽持久化/quorum/Apply 成功语义。

## 四、配置与证据

SHARED 账户、inflight 64、29 B；无探针 4096 请求（预装 0/4096）、诊断 2048，每格三轮。三副本与驱动同 JVM，2 vCPU hosted、Java 21、堆 1 GiB。本地 API 不含独立客户端 RPC。双方窗口与批次上限一致，实际批次、编码及原生存储/传输不同；不是专用硬件容量基线。

- [Complete measured report](../2026-11-05-commit-wakeup/final-report.zh-CN.md)
- [Prior isolated trials](../2026-11-05-owner-progress/final-report.zh-CN.md)
- [Evidence / hashes / tests](../../evidence/2026-11-05-commit-wakeup/README.md)
- [ReplicaAgent](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAgent.java) · [LeaderAppendFlow](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderAppendFlow.java) · [FileLogStorage](../../../../hyperraft-storage/src/main/java/io/hyperraft/storage/log/FileLogStorage.java)
- [Report contract](../../../engineering/Performance-Report-Contract.md)

历史验证：764 常规测试（4 跳过、0 失败/错误），6 原生探针、87 分析测试、153 门禁通过；63 样本、215040 测量请求完整。本次仅检查对应性和报告；构建、测试、新 Benchmark 均 NOT RUN。
