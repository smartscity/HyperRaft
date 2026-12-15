# 附录 · 默认调度首次验证失败

**整轮无效，未进入排名。** 2026-12-13（新加坡）在第 3 例触发账户历史断言，执行器立即停止。1024 笔请求都返回成功，但仍缺少有效的全副本历史证明。

[English](appendix.en.md) · [计划与运行库](evidence/run.json) · [原始记录](evidence/raw.zip) · [独立复核](evidence/validation.json)

测量时 HEAD 为 `fd9fd88`，待测工作区含未提交改动。生产、构建和测试工具输入的 SHA-256 为 `d33c02e703baad2b4e8b32eb823457e36f68b2b5d007b0cb6398d932d08adf81`，共 778 个文件。此轮使用校验器修复前的工具。JVM 参数中没有设置 `hyperraft.experimental.orderedWrites`，有序写入实验保持关闭。三副本、单组、64 并发、29 字节、空历史。独立预热 512 笔后另建集群测量 1,024 笔。每批最多 32 条，有效配置允许每对端两条在途数据请求。

| 编号 | 版本 | 状态 | 笔/秒 | 均值 ms | P99 ms | P99.9 ms |
|---|---:|---:|---:|---:|---:|---:|
| 01-before | 基线 | PASS | 161.778 | 390.777 | 811.656 | 811.820 |
| 02-jraft | JRaft 1.4.1 | PASS | 443.593 | 142.812 | 202.319 | 202.367 |
| 03-after | 默认调度 | INVALID | N/A | N/A | N/A | N/A |
| 04–08 | 后续对照与诊断 | NOT RUN | N/A | N/A | N/A | N/A |

未执行独立诊断，位置 1–12 的阶段均值、尾延迟和差距均为 N/A。前两例保留作审计，不与后续轮次合并。

## 失败位置与证据边界

[NormalMatrixCase](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/NormalMatrixCase.java) 的预热校验和计时请求检查已完成。首次副本比较返回后，[MatrixAccountFleet](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/MatrixAccountFleet.java) 的 `verifyHistory` 在旧版第 65 行抛出 `matrix history mismatch`。提交索引增量检查尚未执行，异常没有记录失败节点或具体字段。下表取自 `03-after` 的 `physicalAfter`，采集早于最终校验。

| 节点 | 角色 | 日志末尾 | 提交索引 | 已应用索引采样 | 已应用业务条数 |
|---|---:|---:|---:|---:|---:|
| node-1 | Follower | 1025 | 961 | 961 | 960 |
| node-2 | Follower | 1025 | 961 | 961 | 960 |
| node-3 | Leader | 1025 | 1025 | 993 | 1024 |

指标由不同路径更新，节点也按顺序采集。已应用索引和业务计数可处于不同刷新时刻。不能据此还原断言瞬间的状态或认定已丢失数据。

**已确认校验器存在竞态，现场触发原因仍为 UNKNOWN。** 旧版比较每个节点时都会重读第一个节点。两个从节点可能先在版本 960 相等，比较主节点前，第一个从节点恰好追到 1,024。两次比较都可通过，第二个从节点仍落后。随后执行的历史检查会发现不符。此例说明一种可行顺序，现场没有逐次读取轨迹。

后续 [HyperRaft 校验器](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/HyperRaftMatrixFleet.java) 每轮固定一份主节点不可变快照，保留超时和完整历史校验。[回归用例](../../../../hyperraft-benchmark/src/test/java/io/hyperraft/benchmark/NormalMatrixTest.java) 在读取第三个节点时令首个从节点追平，要求其余从节点仍落后时拒绝通过。

## 原件

[待测源码差异](evidence/trial-sources.zip)覆盖到 `fd9fd88` 可恢复当时输入，`gradlew.bat` 使用 CRLF。原始包保留三例的环境、矩阵和日志及执行器日志，本机家目录和 JDK 路径以占位符替换。临时数据库不随报告分发。[执行器](evidence/runner.py.txt) · [校验和](evidence/SHA256SUMS)
