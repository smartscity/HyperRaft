# 普通写入：五项改动的实现与验证

五项实现已分为五个独立本地提交。当前只确认已执行的正确性检查；新性能收益尚未验证。旧报告保留。

| 阶段 | 提交 | 改动 | 分阶段检查数 |
|---|---|---|---:|
| 1 | `5d91d7f` | 复制热数据绕过 I/O 槽 | 211 |
| 2 | `452267e` | 两引擎共享不可变历史结构 | 15 |
| 3 | `db43e64` | 早到 ACK 与提交资格分离 | 144 |
| 4 | `3e4935c` | 请求数 / 字节双限的窗口实验 | 157 + 4 + 4 |
| 5 | `a337f09` | 有界连续推进与 inbox 缩锁 | 143 |

各阶段计数来自当时的 JUnit 汇总，不能相加成去重测试总数。阶段 4 另有 77 项 Python 检查；最终脚本套件为 79 项。普通 Benchmark 测试 82 项、0 失败、4 跳过；显式探针任务 6 项另行通过。

## 最终门禁

<!-- FINAL_GATE_BEGIN -->
FAIL — 最终完整构建：BUILD FAILED in 21m 17s。标准 JUnit 共 759 项，失败 1、错误 0、跳过 4；其中集成测试 198 项、1 失败。显式探针任务另有 6 项、0 失败。Python 分析套件 79 项和门禁生成器 6 项通过。

Current Gate totals: 153; PASS=152; FAIL=1; MISSING_TEST=0; MISCLASSIFIED=0.

未通过项：`HR-MULTI-005`。`FaultRaftAcceptanceTest#distinctGroupLeadersAndGroupScopedFailoverStayIsolated` 期望 Group C 的 Leader 是节点 2，实际是节点 1。记录不足以判断换届发生在准备阶段还是 Group A 隔离后；原因 UNKNOWN。未放宽断言、修改生产选举参数或用重跑覆盖失败。

第一次 clean build 失败；最后一次为纠正夹具后的增量 build，也失败。UP-TO-DATE 的模块复用 Gradle 有效输出，不声称所有测试在最后一次命令中重新执行。五项实现的定向通过不等于整体门禁通过。
<!-- FINAL_GATE_END -->

第一次 clean build：198 个集成用例中 1 失败。第二次 build：198 个中 2 失败。失败记录均保留，不能把它们改记为通过。

后续诊断与修正：

- 初始 Leader 的二次读取可能得到 -1；夹具现在保留通过等待的观测，并等待当前任期提交前缀到达所有副本。
- 本地 append 只保证本地持久化。旧夹具按 appliedIndex 判断完成，不能识别换届后被替换的日志位置；现改用真实客户端提交后 Apply 的成功返回，重试关闭。
- UDP 回包端口 52483 注册冲突；SBE 夹具改用现有的非临时端口预留范围。生产客户端端口分配器未变。
- 快照最终数据、顺序和跨 Group 隔离断言全部保留。正确成功边界与启动屏障下，5 次快照场景及相关 SBE/快照用例已通过；门禁方法内部仍执行全部 5 次。

## 流程差异（结构示意，非计时图）

```mermaid
flowchart LR
  subgraph B["改造前 / COPY"]
    direction TB
    B1["1 准入：等待 owner"] --> B9["9 提交前：热读仍争用存储槽"]
    B9 --> B12["12 Apply 前：等待前序状态安装"]
    B12 --> B4["3/4 计算与安装：复制全量历史"] --> B5["5 结果交付"]
    B9 -.-> BD[("6/7/10/11 磁盘与 I/O 排队")]
    B9 -.-> BN["8 网络 + Follower 落盘 + ACK 消费"]
  end
  subgraph A["候选 / SHARED / 默认窗口 1"]
    direction TB
    A1["1 有界继续推进；锁外 handler"] --> A9["9 durable 内存 HIT 直发；ACK 先观察后确认资格"]
    A9 --> A12["12 前序业务使用结构共享"]
    A12 --> A4["3/4 相同业务语义；增量不可变根"] --> A5["5 提交后 Apply 再交付"]
    A9 -.-> AD[("磁盘持久化约束保留；MISS 异步冷读")]
    A9 -.-> AN["网络与 Follower 持久化；窗口 2/4/8 仅实验"]
  end
```

所有新耗时：NOT_RUN / NOT_VERIFIED。资源名称表示参与资源，不能把墙钟全部归因于磁盘、网络或 JVM。第 2 项等于同请求的 9+12；各阶段 P99 不能相加。

## 性能验收与访问阻塞

<!-- REMOTE_BEGIN -->
TIMING_NOT_RUN / REMOTE_NOT_VERIFIED。未提交计时触发请求、未推送本轮变更、未启动新的 Benchmark。准备好的工作流要求完整构建及 153 项门禁通过才计时。五项实现已各自本地提交；后续夹具、harness、工作流和报告改动因完整验证失败保留未提交。
<!-- REMOTE_END -->

GitHub 连接器传输失败，HTTPS 凭据不可用，内置浏览器访问也失败；SSH 测试分支访问正常。用户已选择先完成可执行部分并保留阻塞。不能把 SSH 推送成功当成 Actions 或 Benchmark 通过。

准备的单轮实验：11 个变体 × 3 轮 × 3 场景，共 99 个串行样本。无探针固定工作量为 4,096 请求，空历史 / 4,096 初始历史；诊断为 2,048 请求。测量预算 4,200 秒，单进程 120 秒，失败停止，不自动重跑。

同一最终 harness 配对旧 runtime、各阶段 runtime、JRaft COPY 与 SHARED。默认窗口仍为 1。完整原始数据校验成功后，工作流才生成中英文阶段耗时、资源、历史分桶和独立改动报告。当前不能给出任何加速百分比。

限制：精确 durable 发布的 tD/tP/tA 拆分尚未实现；分配量仅有整段计数，历史分桶分配未测量；同 JVM hosted runner 不代表独占、多机容量或 SLA。

## 证据与复现

- [Engineering ledger](../../../engineering/Normal-Write-Five-Changes-2026-10-31.md)
- [Previous preserved report](../2026-10-31-normal-write-optimization/final-report.zh-CN.md)
- [Bounded Actions workflow](../../../../.github/workflows/benchmark-write-five.yml)
- [Comparison and validation script](../../../../scripts/benchmark/normal_five_changes.py)
- [Bilingual report generator](../../../../scripts/benchmark/normal_five_report.py)

下一步应先补充故障注入前后的各节点 role/term/leader 观测，确认初始 Leader 前提，再在同一夹具下对比旧基线与候选。不能仅凭这个结果认定某一项优化造成换届，也不能通过扩大超时或删除隔离断言宣布解决。

- [Local verification record](../../evidence/2026-10-31-five-changes/local/verification.json)
- [Final gate mapping](../../evidence/2026-10-31-five-changes/local/gate-results.md)
- [Raw verification archive](../../evidence/2026-10-31-five-changes/local/verification-evidence.tar.gz)
