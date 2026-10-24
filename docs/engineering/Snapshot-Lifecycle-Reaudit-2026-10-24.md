# Snapshot 生命周期复审与代码设计一致性检查报告

复审基线：`f8ac9ae`。本报告接续[领域模型复审](Core-Domain-Model-Reaudit-2026-10-24.md)。
状态：**代码、测试、设计文档、UML 四项门禁通过**。Benchmark **NOT RUN**。

## 发现与修复设计

| 编号 | 等级 / 分类 | 触发与影响 | 责任归属 |
|---|---|---|---|
| S-01 | P1 / 资源生命周期 | PREPARING 的存储任务尚未返回时关闭 Replica；早期失败回调看不到之后生成的镜像，任务完成后镜像无人释放 | `SnapshotInstallSession` 从读取完成时即持有镜像；关闭等待真实 I/O 和已有 State 工作结束 |
| S-02 | P2 / 线程归属 | 新 Snapshot 替换旧 RECEIVING、接收失败或激活完成时，Replica dispatcher 直接关闭文件或业务镜像 | `FollowerSnapshotFlow` 复用现有串行 `ReplicaStorage` 执行清理，完成后释放会话 |
| S-03 | P1 / 资源生命周期 | Leader 的 select I/O 在关闭后返回 reader，但早期失败回调已执行、owner 回调不再运行，reader 无人释放 | `SnapshotTransferSession` 在 storage worker 上立即拥有 reader，shutdown 排空实际 I/O 后释放 |
| V-01 | P2 / 构建可复现性 | 三个模块未指定 JUnit launcher 版本；本地 Maven POM 与 Gradle module metadata 的解析差异导致 testRuntimeClasspath 失败 | 显式固定为其他模块已有的 `1.14.4`，不修改生产依赖 |

对象边界：Session 拥有临时接收器、准备镜像及阶段；Flow 编排消息、存储和 State 工作；
MembershipLog 仍是配置基线与后缀的唯一 owner。无公共 API、协议、持久格式或线程池变化。

| 问题 | 候选模式 | 决定与理由 |
|---|---|---|
| 安装阶段和镜像归属 | State / 显式状态机 | 复用 Session，集中资源交接，不增加分散布尔状态或每阶段空接口 |
| 磁盘和 State 执行 | Adapter / Command | 复用 SnapshotStorage、ReplicaStorage 和已有类型化 State Work |
| 构造与观测 | Factory / Decorator | 复用 ReplicaAssembler 和独立 Observation，不增加构造依赖 |
| 策略与泛化编排 | Strategy / Policy / Template Method / Chain | 没有新算法变体或可替换处理链，不引入额外框架 |
| 其他模式 | Abstract Factory / Builder / Facade / Composite / Observer / Specification / Value Object | 现有构造、门面和不可变模型足够；本次不新增变化轴 |

## 已执行的专项验证

隔离 `f8ac9ae` 基线运行前 8 个测试，**3 个失败、5 个通过**，失败断言分别证明晚到镜像未关闭、
替换和接收失败在 dispatcher 上关闭接收器。保留 [RED 日志](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/regressions-before.log)
和 [RED XML](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/regressions-before.xml)。
修复后补齐边界与拒绝路径，**11 个测试通过，0 失败 / 错误 / 跳过**，见
[GREEN 日志](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/regressions-after.log)和
[GREEN XML](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/regressions-after.xml)。

前 11 个新增用例位于 `FollowerSnapshotLifecycleTest`：

| 用例 | 实际断言 |
|---|---|
| `shutdownBeforePreparationRunsClosesTheLateImage` | 关闭等待尚未执行的准备任务；后生成镜像关闭一次，没有 restore 或 ACK |
| `shutdownAfterPreparationButBeforeOwnerCallbackClosesExactlyOnce` | 已生成但未交付 owner 回调的镜像仍关闭一次 |
| `preparationFailureAfterReadingClosesImageAndFailsReplica` | reader 在成功生成镜像后关闭失败：Replica 失败、镜像释放、无 ACK，重启恢复已发布状态 |
| `shutdownDuringCancellationDrainsCleanupExactlyOnce` | 关闭与取消清理交错时等待实际任务，接收器仅关闭一次 |
| `rejectedCancellationFailsReplicaAndStillReleasesReceiver` | 清理提交被拒绝后 Replica 失败，shutdown 保留释放责任 |
| `higherTermReplacementClosesTemporaryReceiverOnStorageWorker` | 新任期第一块直接替换旧会话时，关闭位于存储执行上下文 |
| `higherTermVoteCancelsPartialTransferWithoutAnotherSnapshot` | 高任期投票即可取消旧接收会话；迟到旧块被拒绝，未发布快照 |
| `failedStagingAndSuccessfulActivationReleaseOnStorageWorker` | 摘要错误后清理再 RETRY；正确重试恢复成功，接收器及镜像在存储执行上下文关闭 |
| `publishedActivationSurvivesHigherTermsDuringFreezeAndRestore` | 分别在 FREEZING 和 RESTORING 时进入新任期，恢复不取消，ACK 携带当前任期，applied=2，未提交 Stable@3 仍有效 |
| `shutdownDuringRestoreWaitsBeforeClosingTheImage` | restore 使用镜像时不提前关闭；完成后释放且不发送 ACK |
| `shutdownWhilePublishingRecoversJointAndRetainedStableSuffix` | 关闭期间完成发布但未激活；新 Runtime 恢复 Joint@1 快照边界 2、保留 Stable@3，截断后再次重启恢复 Joint 双多数规则 |

Leader 侧补充 `LeaderSnapshotLifecycleTest` 的 4 个用例：

| 用例 | 实际断言 |
|---|---|
| `shutdownBeforeSelectionClosesTheLateReader` | 关闭开始后才打开的 reader 仍释放一次，且不发送 chunk |
| `shutdownAfterSelectionBeforeCallbackClosesReaderOnce` | 选择完成但 owner 回调未运行时关闭，不重复释放 reader |
| `shutdownWaitsForAcceptedReadAndSuppressesItsSend` | 已接受读取期间 reader 保持打开；排空后释放且不发送迟到 chunk |
| `higherTermRetiresReaderAndIgnoresOldTerminalAck` | 高任期取消后 reader 释放，旧终态 ACK 不推进复制位置 |

原实现复现 **1/4 失败**，见 [Leader RED 日志](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/leader-regressions-before.log)
及 [XML](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/leader-regressions-before.xml)。
确认该缺口后主动取消尚未完成的旧源码全量验证（退出 130），该次记录为 superseded，不计入通过结果。

修复后联合运行两个生命周期测试类，**15/15 通过，0 失败 / 错误 / 跳过**，见
[联合 GREEN 日志](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/combined-regressions-after.log)。

Follower 用例使用真实 Replica dispatcher、文件存储、State stripe 与重新组装；Leader 用例直接组装真实 Flow、Storage 和文件存储。
这些是内部确定性并发测试，
用可控执行器及记录传输固定交错。它们不是外部端到端测试；真实 Aeron 多节点故障覆盖由既有集成测试提供。

## 复审与证据边界

- `SnapshotInstallSession` 的四个阶段不变，无新增可变字段；镜像从读取完成开始归其拥有，
  不再挂在可能被提前失败回调遗忘的局部引用中。关闭排空建立跨线程可见性，资源释放不与读取或 restore 并发。
- `SnapshotTransferSession` 在 select worker 内立即拥有 reader；`LeaderSnapshotFlow` 删除局部资源引用与早期回调关闭。
  传输四个阶段及字段数量不变，已接受读取仍由 shutdown 的实际 I/O future 排空。
- `FollowerSnapshotFlow` 仍只编排安装。接收替换、跨任期取消、失败重试及正常激活后的释放共用现有存储操作。
  清理完成前不释放会话；清理过载按原有 fatal 路径停止 Replica，未新增重试队列或后台 worker。
- 发布之后的高任期不回滚磁盘事实。停止运行后可把剩余激活交给重启，等待已提交的 I/O 和 State 工作后释放镜像；
  不把失败 continuation 当作 I/O 结束，不向已停止的 State stripe 补交新 restore。
- `MembershipLog` / `ReplicaRecovery` 的现有校验顺序和有效配置规则未改动。新增关闭／重启交错证明
  Joint 快照基线与未提交 Stable 后缀分别恢复；没有发现需要另改成员协议的缺口。
- `GroupMembership`、Stable/Joint、`Snapshot`、`ReplicaRole` 保持唯一现行定义；命中同名 Membership 的
  管理输入、效果、版本与诊断嵌套 record 属于投影，见[模型扫描](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/model-review.json)。
- 架构复审：状态、资源和线程 owner 明确；Core 不引入基础设施依赖；无额外池、无界队列、通用状态袋、
  隐式布尔生命周期或公共 API／wire／持久格式改变。State、Adapter、Command 与 Assembler 沿用既有结构。
- 资源释放保证针对已接受任务及已返回镜像。应用自己的 `readSnapshot` / `restore` 若永久阻塞，仍会阻止安全排空；
  本次没有引入强制中断应用回调的契约。上述测试不是完整 Raft 协议正确性的形式化证明。

## 构建环境与隔离

最终源码来自 `git archive f8ac9ae` 加本任务文件；现有 Benchmark、Registry、Maven/release 和根构建配置改动
未混入验证或提交。首次构建遇到没有版本的 launcher 解析失败；空 Maven 仓库试验又发现部分 Spring 依赖仅有本地副本，
仅过滤 JUnit 仓库仍未解决解析。相关失败日志与试验 init script 保留供审计；最终采用三个模块显式版本修复，
使用普通离线 clean build，不依赖试验 init script 或空仓库。

一次后续集成测试 JVM 以 255 退出，没有产生 JUnit XML；[进程输出](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/driver-timeout-output.log)
显示 Aeron keepalive age=63030ms 超过 10000ms。[系统记录](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/host-sleep-wake.log)
对应 17:37:24 空闲睡眠、17:38:35 唤醒（71 秒），与异常时间吻合。该次运行记为失败／不完整，不计通过；
重跑用进程绑定的 `caffeinate -i` 临时阻止空闲睡眠，不改测试等待、Aeron timeout 或协议参数。

另一次完整集成执行得到 184/185 通过，`concurrentClientsGetUniqueIndicesAndOrderedApply` 因客户端
5 秒请求截止返回 `UNKNOWN_OUTCOME`，见 [失败 XML](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/write-timeout.xml)。
该用例的 Counter 仅实现 StateMachine，没有启用 Snapshot；原样单独复跑通过，见
[复跑 XML](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/write-timeout-recheck.xml)。
这不足以证明瞬时超时的根因，保留为一次未稳定复现的运行失败；未修改超时、断言或客户端重试语义。
最终门禁要求重新执行完整 clean build，不能以该单例复跑代替全量通过。

## 最终验证结果

- 完整命令：`JAVA_HOME=/Users/liyunlong/.sdkman/candidates/java/current caffeinate -i ./gradlew clean build --offline --no-daemon --console=plain`；**BUILD SUCCESSFUL in 18m 22s**。
- 从本次实际执行的 Gradle test 任务及 JUnit XML 统计：**606 tests / 185 integration tests**，
  **0 failures / 0 errors / 0 skipped**。包括全部既有 Snapshot 故障、Membership 和恢复集成测试；
  15 个新增生命周期用例也在最终全量运行中通过。
- `ACTIVE_GATE 131/131 PASS`、`ARCHITECTURE_GATE 22/22 PASS`、`MISSING_TEST 0`。
  Gate 结果生成器的 5 个解析回归通过；无新增未验证门禁。
- 全工作区 192 份 Markdown / 963 条内部链接，以及拟提交副本 191 份 Markdown / 962 条内部链接均为 0 错误。
  全部 43 幅 Mermaid 经本地 Chromium 实际渲染验证；完整记录见
  [文档验证](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/docs-links.json)与
  [UML 验证](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/mermaid-results.json)。
  安装和关闭两幅变更时序图另做目视检查，未见标签重叠或截断。
- [完整构建日志](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/clean-build.log)、
  [逐模块统计](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/test-summary.json)、
  [源码指纹](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/source-fingerprints.json)、
  [最终 Follower XML](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/final-lifecycle-tests.xml)和
  [最终 Leader XML](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/final-leader-lifecycle-tests.xml)
  绑定同一最终源码副本；830 个源码、资源、构建及架构输入文件在提交前再次比对。
- Benchmark **NOT RUN**，正常构建未包含 Benchmark 模块；未推送、打 tag、发布或部署。

## 逐文件代码与设计一致性检查

| 修改文件 | 验证结果 |
|---|---|
| [hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/FollowerSnapshotFlow.java](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/FollowerSnapshotFlow.java) | PASS：替换、取消、重试与正常完成的清理走共享存储操作；关闭排空与迟到完成测试通过 |
| [hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/SnapshotInstallSession.java](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/SnapshotInstallSession.java) | PASS：读取完成立即拥有镜像；阶段守卫与释放顺序符合代码、测试和时序图，无新增可变字段 |
| [hyperraft-runtime/src/test/java/io/hyperraft/runtime/replica/FollowerSnapshotLifecycleTest.java](../../hyperraft-runtime/src/test/java/io/hyperraft/runtime/replica/FollowerSnapshotLifecycleTest.java) | PASS：11 个新增确定性交错测试在专项及全量运行均通过 |
| [docs/05-Code-Level-Design/02-Core/03-Membership.md](../../docs/05-Code-Level-Design/02-Core/03-Membership.md) | PASS：发布后中断、Joint 基线和未提交 Stable 后缀的恢复语义与测试一致 |
| [docs/05-Code-Level-Design/02-Core/07-Snapshot.md](../../docs/05-Code-Level-Design/02-Core/07-Snapshot.md) | PASS：本地 Replica 资源归属、任期取消和关闭语义一致 |
| [docs/05-Code-Level-Design/05-Storage/03-Snapshot.md](../../docs/05-Code-Level-Design/05-Storage/03-Snapshot.md) | PASS：区分临时数据与已发布恢复权威，持久格式不变 |
| [docs/05-Code-Level-Design/08-Runtime/04-Snapshot-Sink-Recovery.md](../../docs/05-Code-Level-Design/08-Runtime/04-Snapshot-Sink-Recovery.md) | PASS：唯一安装资源 owner、实际 I/O 排空和关闭 UML 与实现一致 |
| [docs/06-Core-Flows/02-Local-Recovery-Flow.md](../../docs/06-Core-Flows/02-Local-Recovery-Flow.md) | PASS：补充关闭期间发布的恢复边界，与重启断言一致 |
| [docs/06-Core-Flows/13-Snapshot-Install-And-Catchup-Flow.md](../../docs/06-Core-Flows/13-Snapshot-Install-And-Catchup-Flow.md) | PASS：镜像交接、存储清理、当前任期 ACK 和关闭恢复顺序同步；Mermaid 实际渲染通过 |
| [docs/engineering/Core-Domain-Model-Reaudit-2026-10-24.md](../../docs/engineering/Core-Domain-Model-Reaudit-2026-10-24.md) | PASS：旧验收标 Deprecated as current acceptance evidence，并指向本报告，历史证据保留 |
| [docs/engineering/Snapshot-Lifecycle-Reaudit-2026-10-24.md](../../docs/engineering/Snapshot-Lifecycle-Reaudit-2026-10-24.md) | PASS：问题、对象/模式复审、失败证据、最终结果与逐文件清单齐全 |
| [docs/testing/reference-test-inventory.md](../../docs/testing/reference-test-inventory.md) | PASS：恢复、安装、Joint 恢复门禁补充实际执行用例，保留原有集成覆盖 |
| [docs/testing/gate-results.md](../../docs/testing/gate-results.md) | PASS：由最终 XML 重新生成，153 个门禁通过，无缺失测试 |
| [hyperraft-control-app/build.gradle.kts](../../hyperraft-control-app/build.gradle.kts) | PASS：launcher 显式 1.14.4，与仓库其他模块及 JUnit 版本一致；该模块完整测试通过 |
| [hyperraft-control-plane/build.gradle.kts](../../hyperraft-control-plane/build.gradle.kts) | PASS：launcher 显式 1.14.4，与仓库其他模块及 JUnit 版本一致；该模块完整测试通过 |
| [hyperraft-core/build.gradle.kts](../../hyperraft-core/build.gradle.kts) | PASS：launcher 显式 1.14.4，与仓库其他模块及 JUnit 版本一致；该模块完整测试通过 |
| [docs/engineering/Core-Domain-Model-Consistency-2026-10-24.md](../../docs/engineering/Core-Domain-Model-Consistency-2026-10-24.md) | PASS：Deprecated 历史验收入口直接指向本轮报告，保留历史测试证据 |
| [hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderSnapshotFlow.java](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/LeaderSnapshotFlow.java) | PASS：select 立即交接 reader；早期失败 continuation 不释放在途资源 |
| [hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/SnapshotTransferSession.java](../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/SnapshotTransferSession.java) | PASS：从选择返回起拥有 reader，关闭与读取顺序符合测试和安装 UML，无新增字段 |
| [hyperraft-runtime/src/test/java/io/hyperraft/runtime/replica/LeaderSnapshotLifecycleTest.java](../../hyperraft-runtime/src/test/java/io/hyperraft/runtime/replica/LeaderSnapshotLifecycleTest.java) | PASS：4 个 Leader 关闭／任期回归在专项及全量运行中通过 |

下列证据文件均属于本次提交；历史失败不计入最终通过结果。日志仅清理行尾空白，保留诊断内容。

| 新增证据文件 | 校验与用途 |
|---|---|
| [build-driver-timeout.log](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/build-driver-timeout.log) | 保留原始失败／环境诊断证据；不作为最终通过依据 |
| [build-empty-repository-failure.log](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/build-empty-repository-failure.log) | 保留原始失败／环境诊断证据；不作为最终通过依据 |
| [build-local-repository-failure.log](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/build-local-repository-failure.log) | 保留原始失败／环境诊断证据；不作为最终通过依据 |
| [build-repository-filter-failure.log](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/build-repository-filter-failure.log) | 保留原始失败／环境诊断证据；不作为最终通过依据 |
| [build-superseded.log](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/build-superseded.log) | 保留原始失败／环境诊断证据；不作为最终通过依据 |
| [build-write-timeout.log](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/build-write-timeout.log) | 保留原始失败／环境诊断证据；不作为最终通过依据 |
| [clean-build.log](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/clean-build.log) | PASS：本次执行／静态一致性检查结果，见文件内容 |
| [combined-follower-lifecycle-tests.xml](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/combined-follower-lifecycle-tests.xml) | PASS：本次执行／静态一致性检查结果，见文件内容 |
| [combined-leader-lifecycle-tests.xml](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/combined-leader-lifecycle-tests.xml) | PASS：本次执行／静态一致性检查结果，见文件内容 |
| [combined-regressions-after.log](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/combined-regressions-after.log) | PASS：本次执行／静态一致性检查结果，见文件内容 |
| [docs-links.json](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/docs-links.json) | PASS：本次执行／静态一致性检查结果，见文件内容 |
| [driver-timeout-output.log](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/driver-timeout-output.log) | 保留原始失败／环境诊断证据；不作为最终通过依据 |
| [file-verification.json](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/file-verification.json) | PASS：本次执行／静态一致性检查结果，见文件内容 |
| [final-leader-lifecycle-tests.xml](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/final-leader-lifecycle-tests.xml) | PASS：本次执行／静态一致性检查结果，见文件内容 |
| [final-lifecycle-tests.xml](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/final-lifecycle-tests.xml) | PASS：本次执行／静态一致性检查结果，见文件内容 |
| [host-sleep-wake.log](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/host-sleep-wake.log) | 保留原始失败／环境诊断证据；不作为最终通过依据 |
| [leader-regressions-before.log](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/leader-regressions-before.log) | RED：基线失败日志／断言，证明缺口可复现 |
| [leader-regressions-before.xml](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/leader-regressions-before.xml) | RED：基线失败日志／断言，证明缺口可复现 |
| [mermaid-results.json](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/mermaid-results.json) | PASS：本次执行／静态一致性检查结果，见文件内容 |
| [model-review.json](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/model-review.json) | PASS：本次执行／静态一致性检查结果，见文件内容 |
| [regressions-after.log](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/regressions-after.log) | PASS：本次执行／静态一致性检查结果，见文件内容 |
| [regressions-after.xml](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/regressions-after.xml) | PASS：本次执行／静态一致性检查结果，见文件内容 |
| [regressions-before.log](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/regressions-before.log) | RED：基线失败日志／断言，证明缺口可复现 |
| [regressions-before.xml](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/regressions-before.xml) | RED：基线失败日志／断言，证明缺口可复现 |
| [snapshot-install.svg](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/snapshot-install.svg) | PASS：与 Markdown Mermaid 同源的渲染 SVG，已目视检查 |
| [snapshot-shutdown.svg](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/snapshot-shutdown.svg) | PASS：与 Markdown Mermaid 同源的渲染 SVG，已目视检查 |
| [source-fingerprints.json](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/source-fingerprints.json) | PASS：测试源码与最终提交输入的 SHA-256 比对 |
| [test-summary.json](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/test-summary.json) | PASS：本次执行／静态一致性检查结果，见文件内容 |
| [validation.init.gradle](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/validation.init.gradle) | 保留原始失败／环境诊断证据；不作为最终通过依据 |
| [workspace-docs-links.json](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/workspace-docs-links.json) | PASS：本次执行／静态一致性检查结果，见文件内容 |
| [write-timeout-recheck.log](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/write-timeout-recheck.log) | PASS：本次执行／静态一致性检查结果，见文件内容 |
| [write-timeout-recheck.xml](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/write-timeout-recheck.xml) | PASS：本次执行／静态一致性检查结果，见文件内容 |
| [write-timeout.xml](../testing/evidence/2026-10-24-snapshot-lifecycle-reaudit/write-timeout.xml) | 保留原始失败／环境诊断证据；不作为最终通过依据 |
