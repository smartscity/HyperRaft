# Phase A：普通写入测量边界与真实关键路径

状态：代码审计及三轮复现完成，12个样本完整；尚未实施生产优化。

基准源码 `d301fd779fdf8e6f6a351de2ec889f8811866240`；旧实测
[41167409525](https://github.com/smartscity/HyperRaft/actions/runs/41167409525)。
新的 [41171731097](https://github.com/smartscity/HyperRaft/actions/runs/41171731097)
由 `e1c69e3` 工作流编排，测量仍检出原始源码；每轮 H/J/J/H，共三轮。
旧报告保持原样。本报告中的数值在另行标注之前均来自旧实测，**不是优化结果**。

## 先纠正三种容易误读的边界

1. 115.705 ms 是闭环 64 在途、三副本同 JVM 的嵌入式请求端到端延迟，没有 Client RPC。不能将它解释成生产跨机器延迟。
2. 本地 append Future 只证明本地持久化；`HyperRaftAccountTarget.poll()` 另外等待 Leader commit/apply 与对应业务回执后才完成压测请求。JRaft 经 FSM closure 完成。第 5 项包含这两种适配器完成机制的差异。
3. 第 12 项从 **Commit 存储提交** 开始，而非持久 Commit 完成。它覆盖 Commit 发布、可能的 owner 取回和 Apply 排队、前序日志业务执行、自己的读取/解码等。已运行的 Apply 可直接看到持久 metadata，不保证等待本轮 owner 回调；第 10/11 项是独立操作观察，不能强制作为串行子段。79.688 ms 不是每条日志一次读取花了 79 ms。

## 真实时序：磁盘与网络存在重叠

```mermaid
sequenceDiagram
    autonumber
    participant C as 压测调用/轮询线程
    participant O as Leader Replica owner
    participant D as 共享存储执行器
    participant N as Aeron传输与Follower
    participant S as Leader State stripe
    C->>C: 编码请求与复制payload
    C->>O: 有界Disruptor append mailbox
    Note over C,O: 第1项 3.171 / 1.164 / 46.468 ms
    O->>O: drainBatch、校验、预留连续index
    O->>O: prepareAppend：检查peer nextIndex和单在途门禁
    par 本地持久化
        O->>D: submit append(batch)
        D->>D: FileLogStorage监视器内写WAL并force
        D->>D: 发布log.meta：文件force、rename、目录force
        D-->>O: future完成；owner后续step取回
    and 可用peer快速发送
        O->>N: sendAppend(不可变batch)
        N->>N: Follower持久化后ACK
        N-->>O: ACK进入owner inbox
    end
    Note over O,D: storage busy时不消费普通inbox；ACK可先到但不能先提交
    O->>O: 处理匹配term/requestId的ACK、计算quorum
    O->>D: COMMIT_SUBMITTED：持久化commitIndex
    Note over O,D: 第9项止点；第12项起点
    D->>D: 同一FileLogStorage监视器内原子发布元数据
    opt State stripe没有运行中的Apply任务
        D-->>O: COMMIT_DURABLE后，owner取回完成
        O->>S: 合并的CommittedApply任务
    end
    Note over D,S: 已运行的Apply可看到新durable commitIndex并继续，不必等本轮owner回调
    Note over D,S: 早先已提交条目的Apply读取可等待后续append/commit的同一把锁
    loop 每次最多maxEntries，按index顺序
        S->>D: 同步log.entry(next)：实际在State线程读取文件
        D-->>S: CRC验证、重建不可变LogEntry
        S->>S: payload复制、业务解码、计算、不可变状态安装
        S->>S: 发布appliedIndex
    end
    C->>C: poll校验commit/apply/receipt，观察完成
```

图中的 `S -> D` 表示访问存储对象，**不是切换到存储执行器**。实际文件读取与锁等待发生在 State stripe；这是 Phase B 要改变的路径。

## 线程、队列与资源关系

```mermaid
flowchart LR
    C["压测线程<br/>submit/encode/poll"] --> Q["每副本有界append mailbox<br/>Disruptor仅在Tools适配层"]
    Q --> O["Server共享ReplicaDispatcher<br/>串行step多个Group<br/>空闲park 200 μs"]
    O -->|单个pending存储操作| W["Server共享storage executor"]
    W --> M["FileLogStorage同一监视器<br/>append / commit / truncate / snapshot"]
    M --> F["WAL与log.meta<br/>文件force、原子rename、目录force"]
    O --> T["Aeron传输<br/>Follower owner → storage → ACK"]
    T --> I["有界peer inbox"] --> O
    O -->|每Group最多一个pending Apply任务| A["共享State stripe有界mailbox<br/>空闲park 1 ms"]
    A --> R["每条日志entry读取<br/>获取同一个FileLogStorage监视器"] --> F
    R --> B["顺序业务计算/状态安装<br/>累计回执与outbox复制"]
    B --> C
    M -.锁争用.-> R
    classDef disk fill:#fff0d5,stroke:#b16b00
    classDef network fill:#dfedff,stroke:#3974b7
    classDef queue fill:#eee,stroke:#666
    classDef memory fill:#e0f3e5,stroke:#27804d
    class M,F,R disk
    class T network
    class Q,I,A queue
    class B memory
```

资源颜色表示参与关系，不是独占耗时。JVM safepoint、GC、OS 调度可以跨越所有线程；现有 stage-only JFR 刻意不启用异步采样，避免之前 JRaft SIGUSR2 干扰。不能据此伪造 CPU 火焰图。

## 逐环节审计

`未知`表示缺少独立探针；没有把父区间填进子环节冒充精确计时。阶段编号与旧报告一致。

| 环节及源码 | 线程/结构 | 等待、锁与资源 | 已有计时边界 |
|---|---|---|---|
| `AccountBenchmark.drive` → `HyperRaftAccountTarget.submit` | 调用线程，pending请求集合 | 请求编码和payload复制，非Client网络 | 属于1，编码单独耗时未知 |
| `ReplicaAgent.append` → `ReplicaInbox` | 调用线程→有界mailbox | offer/容量背压；排队与编码未拆开 | 属于1 |
| `ReplicaDispatcher.run` → `ReplicaAgent.step` | Server共享owner任务，agent监视器 | 空闲park、storage busy门禁；owner不直接force | 属于1/9；纯owner唤醒未知 |
| `LeaderAppendFlow.append` | owner，连续不可变LogEntry batch | 校验、index预留、对象分配；原始批次中位数1 | 1止点、6/9起点 |
| `ReplicaStorage.submit` | owner→共享storage executor；一个pending Operation | 队列等待；不等于独占执行 | 6：0.225/0.080/2.203 ms |
| `FileLogStorage.append` / `LogSegment.append` | storage线程，同一存储监视器 | 编码buffer、channel打开/写入/force/关闭、元数据原子发布 | 7：2.610/1.446/20.805 ms；不是纯force |
| `LeaderReplicationFlow.prepareAppend/sendAppend/pump` | owner，单在途peer Request与PeerSendQueue | 可重叠快发；peer忙时后续冷读需storage slot | accepted→first send均值21.122 ms；子原因待测 |
| Follower持久化→`LeaderReplicationSession.acknowledge` | 传输→Follower owner/storage→Leader owner | 网络、Follower排队/落盘、Leader ACK消费等待 | 8：10.640/8.053/74.862 ms |
| `LeaderReplicationFlow.advanceCommit` | owner，共识quorum进度 | 必须本地durable且当前term的quorum；禁止提前响应 | 9：31.783/22.665/130.583 ms |
| `ReplicaStorage` commit排队 | owner→storage executor | 队列/调度，嵌套于12 | 10：0.229/0.069/1.891 ms |
| `FileLogStorage.commit` → `AtomicStorageFile.write` | storage线程，同一存储监视器 | temp写/force、rename、目录force；可能阻塞其他已提交日志读取 | 11：1.942/1.115/24.338 ms，嵌套于12 |
| `CommittedApply.request/execute` | owner→State stripe有界队列，AtomicBoolean合并 | 不是逐条提交任务；等前序任务/业务执行 | 属于12；独立队列等待未知 |
| `ApplyGroup.nextCommittedEntry` → `FileLogStorage.entry` → `LogSegment.readRange` | State stripe，逐条按index读取 | 同一存储锁、打开channel、buffer、读取、CRC与LogEntry重建 | APPLY_READ已测；自己的读取与前序读取的请求等待重叠需区分 |
| `TracedCommittedEntryApplier` / account decode | State stripe | payload复制、解码；不是网络或force | 12末端；decode独立计时未知 |
| `AccountStateMachine.prepare/install` | State stripe，账户/回执/outbox不可变状态 | 计算；安装复制累计历史，随完成数增长 | 3：0.013/0.004/0.220；4：0.640/0.370/3.132 ms |
| `HyperRaftAccountTarget.poll` | 压测线程 | 等commit/apply/receipt、结果编码和轮询观察；失败不得当成功 | 5：0.410/0.170/2.752 ms |

上述源码位于 `hyperraft-runtime/.../replica`、`.../state`、`hyperraft-storage/.../log` 与 `hyperraft-benchmark/...`。精确旧版证据和索引见[逐步骤评审](../2026-10-31-normal-stages-rerun/stage-review.zh-CN.md)及其链接。

## 可相加关键路径与不可相加归因

```mermaid
flowchart LR
    A["1 准入<br/>3.171 ms"] --> B["9 接纳→提交派发<br/>31.783 ms"] --> C["12 提交派发→业务开始<br/>79.688 ms"] --> D["3 计算<br/>0.013 ms"] --> E["4 安装<br/>0.640 ms"] --> F["5 完成观察<br/>0.410 ms"]
    C -.同一请求窗口内的时间交集分解.-> R["Leader APPLY_READ覆盖<br/>44.600 ms"]
    C -.-> X["Leader APPLY_EXECUTE覆盖<br/>30.515 ms"]
    C -.-> U["未覆盖<br/>4.573 ms"]
```

这里 1+9+12+3+4+5≈115.705 ms（显示值有舍入）。第2项=9+12。
44.600+30.515+4.573 是平均请求等待窗口内与串行 State 线程事件的交集分解，不是三段新的请求事件；不能再加10/11。相同后台执行可同时被多条等待请求覆盖。

另一方面，11,100 次 Leader read 的**线程墙钟总量**是11.022秒，CPU总量0.346秒；其中阈值≥1ms的FileLogStorage monitor等待累计8.824秒。它支持“读路径存在显著锁阻塞”，不能把8.824秒直接除以请求并声称端到端必降对应值，也不能确定每次锁持有者都是commit而非append。

第12项的另一个边界分解：commit队列0.229 + commit IO1.942 + durable后owner回调0.283 + 回调后至业务77.234 ms。这与前述交集分解是两个视角，不能混加。GC事件总量同样不能直接解释请求P99。

## Phase B进入条件与待补观测

原始路径已定位；待三轮复现通过来源、完整追踪、正确性和干扰检查后才开始生产变更。第一候选只改存储拥有的近期不可变日志读取，不同时改peer窗口、force策略或业务状态。

应补齐：缓存hit/miss/eviction、实际读调用/字节、读监视器等待、Apply排队和每次实际批量条数。探针应在Observability/benchmark层观察，不把计数器塞进Raft协议状态。原始与候选使用相同探针/负载，诊断开销不能单方面计入一方。

同机同负载也不等于同历史：现有10秒闭环测试较快引擎完成更多请求，receipt/outbox更大。最终矩阵必须增加固定历史、固定工作量和固定到达率对照，分别报告，不用TPS变化替代同负载延迟改善。

## 三轮复现结果（41171731097）

**验收：12/12 样本完整；只是本轮同机诊断基线。没有优化生产代码。**

本轮 runner 是 EPYC 7763，原始报告是 EPYC 9V74。两轮硬件不同，不能比较跨轮性能增减；新一轮内部12个样本的硬件、JDK、负载与安全口径一致。原始单轮P99优势没有稳定复现。

| 引擎 | 完整请求 | Mean / P50 / P99 ms | P95 / P99.9 ms | 单样本TPS范围 |
|---|---:|---|---|---|
| HYPERRAFT | 29982 | 128.011 / 121.830 / 265.069 | 205.559 / 425.194 | 474.0–521.8 |
| JRAFT | 46105 | 83.123 / 78.248 / 153.996 | 134.910 / 173.262 | 729.5–794.3 |

| 样本 | 引擎 | Mean / P50 / P99 ms | TPS |
|---|---|---|---:|
| 1.1 | HYPERRAFT | 125.360 / 115.292 / 257.244 | 505.6 |
| 1.2 | JRAFT | 86.841 / 77.575 / 165.452 | 729.5 |
| 1.3 | JRAFT | 83.149 / 83.571 / 145.168 | 761.6 |
| 1.4 | HYPERRAFT | 128.395 / 116.058 / 421.760 | 494.5 |
| 2.1 | HYPERRAFT | 121.893 / 118.239 / 249.794 | 521.8 |
| 2.2 | JRAFT | 80.467 / 78.119 / 155.557 | 786.2 |
| 2.3 | JRAFT | 83.265 / 77.940 / 162.260 | 762.9 |
| 2.4 | HYPERRAFT | 127.757 / 119.278 / 229.921 | 494.9 |
| 3.1 | HYPERRAFT | 134.108 / 137.851 / 223.646 | 474.0 |
| 3.2 | JRAFT | 79.616 / 72.046 / 146.636 | 794.3 |
| 3.3 | JRAFT | 85.890 / 89.044 / 140.517 | 737.8 |
| 3.4 | HYPERRAFT | 131.294 / 125.495 / 311.837 | 484.3 |

| 阶段 | HyperRaft Mean / P50 / P99 ms | JRaft Mean / P50 / P99 ms |
|---|---|---|
| 1. 请求准入 | 2.214 / 1.450 / 12.312 | 0.450 / 0.106 / 4.446 |
| 2. 接纳→业务开始（父区间） | 124.289 / 118.157 / 258.009 | 80.866 / 76.146 / 150.963 |
| 3. 业务计算 | 0.028 / 0.009 / 0.539 | 0.033 / 0.005 / 0.581 |
| 4. 状态安装 | 0.850 / 0.437 / 4.411 | 1.136 / 0.415 / 5.717 |
| 5. 完成观察 | 0.630 / 0.288 / 4.321 | 0.638 / 0.256 / 4.330 |
| 6. 存储准备/排队 | 0.352 / 0.137 / 2.472 | 0.699 / 0.270 / 4.902 |
| 7. Leader日志持久化 | 2.303 / 1.757 / 8.979 | 1.063 / 0.684 / 5.064 |
| 8. 首次发送→成功ACK | 11.105 / 10.017 / 28.703 | 4.827 / 3.409 / 22.981 |
| 9. 接纳→提交派发 | 30.479 / 23.214 / 108.918 | 5.235 / 3.720 / 25.015 |
| 10. Commit排队 | 0.346 / 0.112 / 2.607 | N/A |
| 11. Commit持久化 | 1.683 / 1.315 / 6.154 | N/A |
| 12. 提交派发→业务开始 | 93.810 / 91.661 / 222.864 | 75.631 / 71.689 / 146.825 |

![三轮阶段均值对照](phase-a-stages.svg)

每个引擎六个样本；分位数从全部请求重新计算，并非平均样本分位数。单样本均值的标准差和范围见[汇总JSON](../../evidence/2026-10-31-normal-write-optimization/phase-a-41171731097/summary.json)。这里只报告描述性波动，不把同一runner的连续样本当作独立机器样本计算置信度。

**本轮修正后的目标**：均值和尾延迟都需要改善；不再把旧报告的P99优势当作稳定前提。第12项与第9项仍作为首要候选，但优化贡献必须由同机原版/候选版对照证明。

## 后续边界复核：Apply 不必等待本轮 owner 回调

三轮原始数据的补充归因发现，5 / 29,982 条 HyperRaft 请求的业务计算开始早于该 commit 的
`COMMITTED` owner 回调事件。这与 `ApplyGroup.nextCommittedEntry` 每条读取
volatile `log.commitIndex()` 的源码一致：前一轮任务尚在执行时，可以继续消费
新发布的 committed prefix。`COMMIT_DURABLE` 事件也记录在 metadata 发布之后，
不是发布本身的线性化点。不能据此推断提前应用未持久化数据。

因此，新的归因脚本把 commit 队列、I/O、owner 回取与请求等待窗口求交，
单独保留 Apply 早于回调的数量及时间差；不把负数当作等待，也不截掉原始证据。
旧报告四段均值只描述其原样本，不是所有请求必经的严格串行链。
十二位置的原始测量保持不变；只有真正分割同一请求窗口的交集才可相加。

补充原始数据归因（本轮，ms）：accepted→firstSend H **19.334** / J **0.374**；
第 12 项 H **93.810** = Leader 读取交集 **40.248** + Leader 执行交集
**44.117** + 未覆盖 **9.445**。J 第 12 项 **75.631** = 前序业务交集
**68.063** + 未覆盖 **7.569**。两者完成数量和累计业务历史不同，不能把交集差
直接当单条计算速度差。详见[补充归因数据](../../evidence/2026-10-31-normal-write-optimization/phase-a-41171731097/attribution.json)。
