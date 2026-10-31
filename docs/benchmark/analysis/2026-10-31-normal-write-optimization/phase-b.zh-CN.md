# Phase B：近期日志复用候选

**状态：已实现，完整正确性验证已通过；优化计时尚未运行，暂不宣称性能收益。**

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
8. 收益与保留决定：等待同 runner 原始版/候选/JRaft 的三轮交错对照后填写。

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
测量边界，不作为本地性能结果。最终十二阶段表与保留结论将在实验后补齐。
