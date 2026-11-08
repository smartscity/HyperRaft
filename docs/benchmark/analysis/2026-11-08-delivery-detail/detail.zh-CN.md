# 1.1、5.5、5.6：精确边界和具体工作

[focused-segments.tsv](focused-segments.tsv)

以下起止均相对 REQUEST，单位 ms。同一视图内的区间互斥并覆盖父区间；操作视图与方法视图是对同一段时间的两种解释，严禁互相相加。方法自身时间仍含未打点子调用，不等于 CPU 原子操作。

## 1.1

| 工作（三次均值） | D ms | S ms | S − D |
|---|---:|---:|---:|
| 预留结果：占额度、创建通知对象、加入登记表 | 9.531 | 0.708 | -8.823 ms / -92.57% |
| 其他代码与探针间隙：尚未进一步定位 | 8.578 | 10.954 | +2.377 ms / +27.71% |

这个操作表不等于纯内存/纯线程开销：例如创建通知对象时可能触发类加载。完整调用 CPU 和 JVM 覆盖另列，不能再加到本表上。

### D

试次 1: 0.000 → 23.010; 23.010 ms; `main#1`.

| 方法自身时间：已减去观测到的子调用 | ms |
|---|---:|
| `io.hyperraft.runtime.state.PendingApplyResults.reserve` | 11.044 |
| `io.hyperraft.server.write.GroupWrites.receipt` | 5.088 |
| `io.hyperraft.server.write.GroupWrites.accept` | 3.686 |
| `UNOBSERVED` | 1.095 |
| `io.hyperraft.benchmark.HyperRaftNormalLane.submit` | 0.833 |
| `io.hyperraft.benchmark.account.AccountCodec.encode` | 0.645 |
| `io.hyperraft.server.write.WriteCompletionTracker.submit` | 0.440 |
| `io.hyperraft.server.write.GroupWrites.lambda$receipt$2` | 0.057 |
| `io.hyperraft.benchmark.account.AccountCodec.writeRequest` | 0.052 |
| `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` | 0.024 |
| `io.hyperraft.server.write.PendingWrites.admit` | 0.020 |
| `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` | 0.018 |
| `io.hyperraft.server.write.GroupWrites.lambda$accept$0` | 0.005 |
| `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` | 0.002 |

| 完整操作（包含内部调用，不可再加） | wall ms | CPU ms |
|---|---:|---:|---:|
| 预留结果：占额度、创建通知对象、加入登记表 | 12.346 | 4.745 |

同期 JVM 覆盖（不是可相加的原因份额）：

- `jdk.ClassLoad` `io.hyperraft.runtime.state.ApplyResultNotification`: 8.183 → 17.471 ms.
- `jdk.ClassLoad` `io.hyperraft.runtime.state.WriteApplication$State`: 17.789 → 18.869 ms.
- `jdk.ClassLoad` `java.lang.invoke.LambdaForm$DMH.0x00007f4270398400`: 19.721 → 20.469 ms.
- `jdk.ClassLoad` `io.hyperraft.benchmark.FixedAccountDriver$Pending`: 0.403 → 0.951 ms.
- `jdk.ClassLoad` `io.hyperraft.transport.rpc.WriteStatus`: 2.084 → 2.530 ms.
- `jdk.ClassLoad` `java.lang.invoke.LambdaForm$DMH.0x00007f4270398800`: 21.104 → 21.509 ms.

试次 2: 0.000 → 7.558; 7.558 ms; `main#1`.

| 方法自身时间：已减去观测到的子调用 | ms |
|---|---:|
| `io.hyperraft.runtime.state.PendingApplyResults.reserve` | 3.651 |
| `io.hyperraft.server.write.GroupWrites.accept` | 1.093 |
| `io.hyperraft.server.write.GroupWrites.receipt` | 1.046 |
| `UNOBSERVED` | 0.563 |
| `io.hyperraft.benchmark.HyperRaftNormalLane.submit` | 0.515 |
| `io.hyperraft.benchmark.account.AccountCodec.encode` | 0.378 |
| `io.hyperraft.server.write.WriteCompletionTracker.submit` | 0.182 |
| `io.hyperraft.server.write.GroupWrites.lambda$receipt$2` | 0.052 |
| `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` | 0.022 |
| `io.hyperraft.benchmark.account.AccountCodec.writeRequest` | 0.018 |
| `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` | 0.018 |
| `io.hyperraft.server.write.PendingWrites.admit` | 0.014 |
| `io.hyperraft.server.write.GroupWrites.lambda$accept$0` | 0.005 |
| `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` | 0.002 |

| 完整操作（包含内部调用，不可再加） | wall ms | CPU ms |
|---|---:|---:|---:|
| 预留结果：占额度、创建通知对象、加入登记表 | 3.953 | 2.909 |

同期 JVM 覆盖（不是可相加的原因份额）：

- `jdk.ClassLoad` `io.hyperraft.runtime.state.ApplyResultNotification`: 3.106 → 5.328 ms.
- `jdk.ClassLoad` `io.hyperraft.benchmark.FixedAccountDriver$Pending`: 0.132 → 0.463 ms.
- `jdk.ClassLoad` `io.hyperraft.transport.rpc.WriteStatus`: 1.123 → 1.391 ms.
- `jdk.ClassLoad` `io.hyperraft.runtime.state.WriteApplication$State`: 6.445 → 6.688 ms.
- `jdk.ClassLoad` `io.hyperraft.benchmark.account.AccountCodec$IoConsumer`: 0.631 → 0.788 ms.

试次 3: 0.000 → 23.759; 23.759 ms; `main#1`.

| 方法自身时间：已减去观测到的子调用 | ms |
|---|---:|
| `io.hyperraft.runtime.state.PendingApplyResults.reserve` | 11.535 |
| `io.hyperraft.server.write.GroupWrites.receipt` | 4.532 |
| `io.hyperraft.server.write.GroupWrites.accept` | 3.872 |
| `UNOBSERVED` | 1.128 |
| `io.hyperraft.benchmark.HyperRaftNormalLane.submit` | 0.832 |
| `io.hyperraft.benchmark.account.AccountCodec.encode` | 0.760 |
| `io.hyperraft.server.write.WriteCompletionTracker.submit` | 0.453 |
| `io.hyperraft.server.write.GroupWrites.lambda$receipt$2` | 0.343 |
| `io.hyperraft.benchmark.account.AccountCodec.writeRequest` | 0.195 |
| `io.hyperraft.server.write.PendingWrites.admit` | 0.052 |
| `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` | 0.029 |
| `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` | 0.020 |
| `io.hyperraft.server.write.GroupWrites.lambda$accept$0` | 0.006 |
| `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` | 0.002 |

| 完整操作（包含内部调用，不可再加） | wall ms | CPU ms |
|---|---:|---:|---:|
| 预留结果：占额度、创建通知对象、加入登记表 | 12.295 | 5.154 |

同期 JVM 覆盖（不是可相加的原因份额）：

- `jdk.ClassLoad` `io.hyperraft.runtime.state.ApplyResultNotification`: 8.111 → 18.178 ms.
- `jdk.ClassLoad` `io.hyperraft.runtime.state.WriteApplication$State`: 18.266 → 19.321 ms.
- `jdk.ClassLoad` `io.hyperraft.benchmark.FixedAccountDriver$Pending`: 0.311 → 0.837 ms.
- `jdk.ClassLoad` `io.hyperraft.transport.rpc.WriteStatus`: 2.338 → 2.786 ms.
- `jdk.ClassLoad` `java.lang.invoke.LambdaForm$DMH.0x00007f937c398800`: 5.086 → 5.418 ms.
- `jdk.ClassLoad` `io.hyperraft.benchmark.account.AccountCodec$IoConsumer`: 1.202 → 1.515 ms.

### S

试次 1: 0.000 → 16.512; 16.512 ms; `main#1`.

| 方法自身时间：已减去观测到的子调用 | ms |
|---|---:|
| `UNOBSERVED` | 5.756 |
| `io.hyperraft.server.write.GroupWrites.accept` | 4.454 |
| `io.hyperraft.server.write.GroupWrites.receipt` | 3.879 |
| `io.hyperraft.benchmark.account.AccountCodec.encode` | 1.326 |
| `io.hyperraft.server.write.PendingWrites.admit` | 0.601 |
| `io.hyperraft.server.write.WriteCompletionTracker.submit` | 0.159 |
| `io.hyperraft.benchmark.HyperRaftNormalLane.submit` | 0.147 |
| `io.hyperraft.server.write.GroupWrites.lambda$receipt$2` | 0.098 |
| `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` | 0.025 |
| `io.hyperraft.runtime.state.PendingApplyResults.reserve` | 0.022 |
| `io.hyperraft.benchmark.account.AccountCodec.writeRequest` | 0.018 |
| `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` | 0.018 |
| `io.hyperraft.server.write.GroupWrites.lambda$accept$0` | 0.005 |
| `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` | 0.002 |

| 完整操作（包含内部调用，不可再加） | wall ms | CPU ms |
|---|---:|---:|---:|
| 预留结果：占额度、创建通知对象、加入登记表 | 0.621 | 0.480 |

同期 JVM 覆盖（不是可相加的原因份额）：

- `jdk.ClassLoad` `io.hyperraft.benchmark.FixedAccountDriver$Pending`: 1.102 → 4.827 ms.
- `jdk.ClassLoad` `io.hyperraft.benchmark.account.AccountCodec$IoConsumer`: 6.342 → 6.919 ms.
- `jdk.ClassLoad` `java.lang.invoke.LambdaForm$DMH.0x00007fbc78398c00`: 14.674 → 14.919 ms.
- `jdk.ClassLoad` `java.lang.invoke.LambdaForm$DMH.0x00007fbc78393c00`: 10.724 → 10.951 ms.
- `jdk.ClassLoad` `java.lang.invoke.LambdaForm$DMH.0x00007fbc78393800`: 9.005 → 9.125 ms.
- `jdk.ClassLoad` `java.lang.invoke.LambdaForm$DMH.0x00007fbc78398000`: 11.598 → 11.700 ms.

试次 2: 0.000 → 8.409; 8.409 ms; `main#1`.

| 方法自身时间：已减去观测到的子调用 | ms |
|---|---:|
| `UNOBSERVED` | 1.837 |
| `io.hyperraft.server.write.GroupWrites.accept` | 1.683 |
| `io.hyperraft.server.write.GroupWrites.receipt` | 1.553 |
| `io.hyperraft.benchmark.account.AccountCodec.encode` | 1.343 |
| `io.hyperraft.server.write.WriteCompletionTracker.submit` | 1.324 |
| `io.hyperraft.benchmark.HyperRaftNormalLane.submit` | 0.469 |
| `io.hyperraft.server.write.GroupWrites.lambda$receipt$2` | 0.085 |
| `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` | 0.033 |
| `io.hyperraft.runtime.state.PendingApplyResults.reserve` | 0.021 |
| `io.hyperraft.benchmark.account.AccountCodec.writeRequest` | 0.020 |
| `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` | 0.018 |
| `io.hyperraft.server.write.PendingWrites.admit` | 0.016 |
| `io.hyperraft.server.write.GroupWrites.lambda$accept$0` | 0.006 |
| `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` | 0.002 |

| 完整操作（包含内部调用，不可再加） | wall ms | CPU ms |
|---|---:|---:|---:|
| 预留结果：占额度、创建通知对象、加入登记表 | 0.468 | 0.401 |

同期 JVM 覆盖（不是可相加的原因份额）：

- `jdk.ClassLoad` `io.hyperraft.benchmark.FixedAccountDriver$Pending`: 0.447 → 1.712 ms.
- `jdk.ClassLoad` `io.hyperraft.benchmark.account.AccountCodec$IoConsumer`: 2.058 → 2.721 ms.
- `jdk.ClassLoad` `io.hyperraft.server.write.WriteCompletionTracker$$Lambda.0x00007fb0dc392f68`: 4.652 → 4.927 ms.
- `jdk.ClassLoad` `io.hyperraft.server.write.GroupWrites$$Lambda.0x00007fb0dc3935e8`: 7.317 → 7.548 ms.
- `jdk.ClassLoad` `java.lang.invoke.LambdaForm$DMH.0x00007fb0dc398400`: 6.298 → 6.414 ms.

试次 3: 0.000 → 10.066; 10.066 ms; `main#1`.

| 方法自身时间：已减去观测到的子调用 | ms |
|---|---:|
| `io.hyperraft.server.write.GroupWrites.receipt` | 2.935 |
| `io.hyperraft.server.write.GroupWrites.accept` | 2.814 |
| `UNOBSERVED` | 1.723 |
| `io.hyperraft.benchmark.account.AccountCodec.encode` | 1.470 |
| `io.hyperraft.server.write.WriteCompletionTracker.submit` | 0.635 |
| `io.hyperraft.benchmark.HyperRaftNormalLane.submit` | 0.319 |
| `io.hyperraft.server.write.GroupWrites.lambda$receipt$2` | 0.055 |
| `io.hyperraft.runtime.state.ApplyCoordinator.reserveWrite` | 0.042 |
| `io.hyperraft.runtime.state.PendingApplyResults.reserve` | 0.021 |
| `io.hyperraft.benchmark.account.AccountCodec.writeRequest` | 0.016 |
| `io.hyperraft.benchmark.account.AccountCodec.lambda$encode$1` | 0.015 |
| `io.hyperraft.server.write.PendingWrites.admit` | 0.014 |
| `io.hyperraft.server.write.GroupWrites.lambda$accept$0` | 0.005 |
| `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$2` | 0.002 |

| 完整操作（包含内部调用，不可再加） | wall ms | CPU ms |
|---|---:|---:|---:|
| 预留结果：占额度、创建通知对象、加入登记表 | 1.035 | 0.441 |

同期 JVM 覆盖（不是可相加的原因份额）：

- `jdk.ClassLoad` `io.hyperraft.benchmark.FixedAccountDriver$Pending`: 0.494 → 1.482 ms.
- `jdk.ClassLoad` `io.hyperraft.benchmark.account.AccountCodec$IoConsumer`: 1.950 → 2.324 ms.
- `jdk.ClassLoad` `java.lang.invoke.LambdaForm$DMH.0x00007f9330398800`: 6.418 → 6.777 ms.
- `jdk.ClassLoad` `io.hyperraft.server.write.GroupWrites$$Lambda.0x00007f9330393610`: 5.205 → 5.549 ms.
- `jdk.ClassLoad` `io.hyperraft.benchmark.account.AccountCodec$$Lambda.0x00007f93303931c0`: 2.622 → 2.950 ms.
- `jdk.ClassLoad` `io.hyperraft.server.write.GroupWrites$$Lambda.0x00007f9330393a68`: 8.330 → 8.600 ms.

JRaft 对照：1.1 的终点不同；第 5 项只有 5.1 共同结果交付区间，没有与 H 收条清理一一对应的 5.5/5.6。内部回调/解码在 J 的完整子步骤表中，不把缺失子边界写成零。

## 5.5

| 工作（三次均值） | D ms | S ms | S − D |
|---|---:|---:|---:|
| 删除截止时间记录 | 0.010 | 0.011 | +0.000 ms / +4.84% |
| 关闭结果与通知，解除登记 | 0.133 | 0.065 | -0.068 ms / -51.18% |
| 归还收条额度 | 0.002 | 0.001 | -0.001 ms / -45.89% |
| 更新队列指标 | 0.019 | 0.005 | -0.014 ms / -75.19% |
| 更新客户端在途计数 | 1.123 | 0.054 | -1.069 ms / -95.15% |
| 创建交付任务 | 0.297 | 0.541 | +0.245 ms / +82.44% |
| 放入交付列表 | 0.005 | 0.004 | -0.001 ms / -16.69% |
| 其他代码与探针间隙：尚未进一步定位 | 0.612 | 0.431 | -0.181 ms / -29.57% |

这个操作表不等于纯内存/纯线程开销：例如创建通知对象时可能触发类加载。完整调用 CPU 和 JVM 覆盖另列，不能再加到本表上。

### D

试次 1: 53.449 → 56.676; 3.228 ms; `hyperraft-write-results-1#32`.

| 方法自身时间：已减去观测到的子调用 | ms |
|---|---:|
| `io.hyperraft.observability.metric.ClientObservation.inflightReleased` | 1.328 |
| `io.hyperraft.server.write.WriteReceipt.outcome` | 0.790 |
| `io.hyperraft.server.write.PendingWrites.finish` | 0.472 |
| `io.hyperraft.server.write.WriteReceipt.delivery` | 0.322 |
| `io.hyperraft.runtime.state.PendingApplyResults.release` | 0.260 |
| `io.hyperraft.server.write.PendingWrites.drain` | 0.011 |
| `io.hyperraft.server.write.WriteReceipt.close` | 0.011 |
| `io.hyperraft.runtime.state.WriteApplication.close` | 0.011 |
| `io.hyperraft.server.write.WriteCompletionTracker.deliver` | 0.006 |
| `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` | 0.006 |
| `io.hyperraft.observability.metric.ClientObservation.lambda$inflightReleased$0` | 0.004 |
| `UNOBSERVED` | 0.003 |
| `io.hyperraft.runtime.state.WriteApplication.bytes` | 0.003 |
| `io.hyperraft.server.write.WriteNotice.close` | 0.001 |
| `io.hyperraft.runtime.state.ApplyResultNotification.close` | 0.001 |

| 完整操作（包含内部调用，不可再加） | wall ms | CPU ms |
|---|---:|---:|---:|
| 删除截止时间记录 | 0.009 | 0.010 |
| 关闭结果与通知，解除登记 | 0.287 | 0.060 |
| 归还收条额度 | 0.004 | 0.005 |
| 更新队列指标 | 0.047 | 0.015 |
| 更新客户端在途计数 | 1.340 | 0.804 |
| 创建交付任务 | 0.328 | 0.243 |
| 放入交付列表 | 0.005 | 0.005 |

同期 JVM 覆盖（不是可相加的原因份额）：

- `jdk.ClassLoad` `java.util.function.LongUnaryOperator`: 55.037 → 55.375 ms.
- `jdk.ClassLoad` `java.lang.invoke.LambdaForm$DMH.0x00007f4270399000`: 55.774 → 55.971 ms.
- `jdk.ClassLoad` `io.hyperraft.server.write.WriteReceipt$$Lambda.0x00007f427039e2a8`: 56.426 → 56.540 ms.

试次 2: 33.520 → 34.779; 1.259 ms; `hyperraft-write-results-1#32`.

| 方法自身时间：已减去观测到的子调用 | ms |
|---|---:|
| `io.hyperraft.observability.metric.ClientObservation.inflightReleased` | 0.691 |
| `io.hyperraft.server.write.WriteReceipt.delivery` | 0.215 |
| `io.hyperraft.server.write.PendingWrites.finish` | 0.110 |
| `io.hyperraft.server.write.WriteReceipt.outcome` | 0.108 |
| `io.hyperraft.runtime.state.PendingApplyResults.release` | 0.048 |
| `io.hyperraft.server.write.PendingWrites.drain` | 0.045 |
| `io.hyperraft.runtime.state.WriteApplication.close` | 0.009 |
| `io.hyperraft.server.write.WriteReceipt.close` | 0.007 |
| `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` | 0.006 |
| `io.hyperraft.server.write.WriteCompletionTracker.deliver` | 0.006 |
| `io.hyperraft.observability.metric.ClientObservation.lambda$inflightReleased$0` | 0.005 |
| `UNOBSERVED` | 0.003 |
| `io.hyperraft.runtime.state.WriteApplication.bytes` | 0.003 |
| `io.hyperraft.runtime.state.ApplyResultNotification.close` | 0.001 |
| `io.hyperraft.server.write.WriteNotice.close` | 0.001 |

| 完整操作（包含内部调用，不可再加） | wall ms | CPU ms |
|---|---:|---:|---:|
| 删除截止时间记录 | 0.010 | 0.011 |
| 关闭结果与通知，解除登记 | 0.069 | 0.062 |
| 归还收条额度 | 0.001 | 0.002 |
| 更新队列指标 | 0.004 | 0.005 |
| 更新客户端在途计数 | 0.703 | 0.637 |
| 创建交付任务 | 0.223 | 0.190 |
| 放入交付列表 | 0.004 | 0.004 |

同期 JVM 覆盖（不是可相加的原因份额）：

- `jdk.ClassLoad` `java.util.function.LongUnaryOperator`: 33.818 → 33.927 ms.

试次 3: 66.500 → 68.616; 2.115 ms; `hyperraft-write-results-1#43`.

| 方法自身时间：已减去观测到的子调用 | ms |
|---|---:|
| `io.hyperraft.observability.metric.ClientObservation.inflightReleased` | 1.313 |
| `io.hyperraft.server.write.WriteReceipt.delivery` | 0.332 |
| `io.hyperraft.server.write.PendingWrites.finish` | 0.229 |
| `io.hyperraft.server.write.WriteReceipt.outcome` | 0.105 |
| `io.hyperraft.runtime.state.WriteApplication.bytes` | 0.059 |
| `io.hyperraft.runtime.state.PendingApplyResults.release` | 0.020 |
| `io.hyperraft.server.write.PendingWrites.drain` | 0.015 |
| `io.hyperraft.runtime.state.WriteApplication.close` | 0.010 |
| `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` | 0.008 |
| `io.hyperraft.server.write.WriteCompletionTracker.deliver` | 0.008 |
| `io.hyperraft.server.write.WriteReceipt.close` | 0.007 |
| `io.hyperraft.observability.metric.ClientObservation.lambda$inflightReleased$0` | 0.004 |
| `UNOBSERVED` | 0.004 |
| `io.hyperraft.server.write.WriteNotice.close` | 0.001 |
| `io.hyperraft.runtime.state.ApplyResultNotification.close` | 0.001 |

| 完整操作（包含内部调用，不可再加） | wall ms | CPU ms |
|---|---:|---:|---:|
| 删除截止时间记录 | 0.011 | 0.013 |
| 关闭结果与通知，解除登记 | 0.044 | 0.045 |
| 归还收条额度 | 0.002 | 0.003 |
| 更新队列指标 | 0.005 | 0.005 |
| 更新客户端在途计数 | 1.326 | 0.771 |
| 创建交付任务 | 0.340 | 0.263 |
| 放入交付列表 | 0.006 | 0.007 |

同期 JVM 覆盖（不是可相加的原因份额）：

- `jdk.ClassLoad` `java.util.function.LongUnaryOperator`: 66.849 → 66.996 ms.

### S

试次 1: 52.403 → 53.425; 1.022 ms; `hyperraft-write-results-1#32`.

| 方法自身时间：已减去观测到的子调用 | ms |
|---|---:|
| `io.hyperraft.server.write.WriteReceipt.delivery` | 0.442 |
| `io.hyperraft.server.write.WriteReceipt.outcome` | 0.336 |
| `io.hyperraft.server.write.PendingWrites.finish` | 0.111 |
| `io.hyperraft.server.write.WriteReceipt.close` | 0.038 |
| `io.hyperraft.runtime.state.PendingApplyResults.release` | 0.033 |
| `io.hyperraft.observability.metric.ClientObservation.inflightReleased` | 0.016 |
| `io.hyperraft.server.write.PendingWrites.drain` | 0.011 |
| `io.hyperraft.runtime.state.WriteApplication.close` | 0.010 |
| `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` | 0.007 |
| `io.hyperraft.server.write.WriteCompletionTracker.deliver` | 0.007 |
| `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` | 0.004 |
| `UNOBSERVED` | 0.003 |
| `io.hyperraft.runtime.state.WriteApplication.bytes` | 0.003 |
| `io.hyperraft.server.write.WriteNotice.close` | 0.001 |
| `io.hyperraft.runtime.state.ApplyResultNotification.close` | 0.001 |

| 完整操作（包含内部调用，不可再加） | wall ms | CPU ms |
|---|---:|---:|---:|
| 删除截止时间记录 | 0.010 | 0.011 |
| 关闭结果与通知，解除登记 | 0.086 | 0.067 |
| 归还收条额度 | 0.001 | 0.002 |
| 更新队列指标 | 0.004 | 0.005 |
| 更新客户端在途计数 | 0.027 | 0.027 |
| 创建交付任务 | 0.448 | 0.238 |
| 放入交付列表 | 0.003 | 0.004 |

同期 JVM 覆盖（不是可相加的原因份额）：

- 未记录到；不等于没有 JVM/调度影响。

试次 2: 38.621 → 39.481; 0.861 ms; `hyperraft-write-results-1#43`.

| 方法自身时间：已减去观测到的子调用 | ms |
|---|---:|
| `io.hyperraft.server.write.WriteReceipt.delivery` | 0.375 |
| `io.hyperraft.server.write.PendingWrites.finish` | 0.251 |
| `io.hyperraft.server.write.WriteReceipt.outcome` | 0.114 |
| `io.hyperraft.runtime.state.PendingApplyResults.release` | 0.037 |
| `io.hyperraft.server.write.PendingWrites.drain` | 0.024 |
| `io.hyperraft.observability.metric.ClientObservation.inflightReleased` | 0.016 |
| `io.hyperraft.runtime.state.WriteApplication.close` | 0.009 |
| `io.hyperraft.server.write.WriteCompletionTracker.deliver` | 0.009 |
| `io.hyperraft.server.write.WriteReceipt.close` | 0.007 |
| `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` | 0.007 |
| `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` | 0.004 |
| `UNOBSERVED` | 0.003 |
| `io.hyperraft.runtime.state.WriteApplication.bytes` | 0.002 |
| `io.hyperraft.runtime.state.ApplyResultNotification.close` | 0.001 |
| `io.hyperraft.server.write.WriteNotice.close` | 0.001 |

| 完整操作（包含内部调用，不可再加） | wall ms | CPU ms |
|---|---:|---:|---:|
| 删除截止时间记录 | 0.011 | 0.013 |
| 关闭结果与通知，解除登记 | 0.059 | 0.049 |
| 归还收条额度 | 0.001 | 0.002 |
| 更新队列指标 | 0.005 | 0.005 |
| 更新客户端在途计数 | 0.027 | 0.028 |
| 创建交付任务 | 0.539 | 0.312 |
| 放入交付列表 | 0.004 | 0.005 |

同期 JVM 覆盖（不是可相加的原因份额）：

- 未记录到；不等于没有 JVM/调度影响。

试次 3: 46.135 → 47.589; 1.454 ms; `hyperraft-write-results-1#43`.

| 方法自身时间：已减去观测到的子调用 | ms |
|---|---:|
| `io.hyperraft.server.write.WriteReceipt.delivery` | 0.630 |
| `UNOBSERVED` | 0.320 |
| `io.hyperraft.server.write.WriteReceipt.outcome` | 0.219 |
| `io.hyperraft.observability.metric.ClientObservation.inflightReleased` | 0.098 |
| `io.hyperraft.server.write.PendingWrites.finish` | 0.094 |
| `io.hyperraft.runtime.state.PendingApplyResults.release` | 0.029 |
| `io.hyperraft.server.write.PendingWrites.drain` | 0.015 |
| `io.hyperraft.server.write.WriteCompletionTracker.deliver` | 0.013 |
| `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` | 0.010 |
| `io.hyperraft.runtime.state.WriteApplication.close` | 0.009 |
| `io.hyperraft.server.write.WriteReceipt.close` | 0.007 |
| `io.hyperraft.observability.metric.ClientObservation.lambda$static$0` | 0.004 |
| `io.hyperraft.runtime.state.WriteApplication.bytes` | 0.003 |
| `io.hyperraft.runtime.state.ApplyResultNotification.close` | 0.001 |
| `io.hyperraft.server.write.WriteNotice.close` | 0.001 |

| 完整操作（包含内部调用，不可再加） | wall ms | CPU ms |
|---|---:|---:|---:|
| 删除截止时间记录 | 0.011 | 0.012 |
| 关闭结果与通知，解除登记 | 0.051 | 0.052 |
| 归还收条额度 | 0.001 | 0.002 |
| 更新队列指标 | 0.005 | 0.005 |
| 更新客户端在途计数 | 0.109 | 0.044 |
| 创建交付任务 | 0.638 | 0.264 |
| 放入交付列表 | 0.004 | 0.005 |

同期 JVM 覆盖（不是可相加的原因份额）：

- `jdk.ClassLoad` `io.hyperraft.server.write.WriteReceipt$$Lambda.0x00007f933039f1c8`: 46.877 → 47.145 ms.

JRaft 对照：1.1 的终点不同；第 5 项只有 5.1 共同结果交付区间，没有与 H 收条清理一一对应的 5.5/5.6。内部回调/解码在 J 的完整子步骤表中，不把缺失子边界写成零。

## 5.6

### D

试次 1: 56.676 → 77.091; 20.414 ms; `hyperraft-write-results-1#32`.

| 方法自身时间：已减去观测到的子调用 | ms |
|---|---:|
| `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` | 14.442 |
| `io.hyperraft.benchmark.account.AccountCodec.decodeResult` | 2.065 |
| `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` | 0.970 |
| `io.hyperraft.observability.metric.ClientObservation.completed` | 0.917 |
| `io.hyperraft.server.write.WriteCompletionTracker.result` | 0.890 |
| `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` | 0.866 |
| `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` | 0.214 |
| `io.hyperraft.benchmark.account.AccountCodec.readResult` | 0.022 |
| `io.hyperraft.benchmark.account.AccountCodec.decode` | 0.015 |
| `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` | 0.014 |

| 完整操作（包含内部调用，不可再加） | wall ms | CPU ms |
|---|---:|---:|---:|
| N/A | N/A | N/A |

同期 JVM 覆盖（不是可相加的原因份额）：

- `jdk.ClassLoad` `io.hyperraft.benchmark.FixedAccountDriver$Terminal`: 76.122 → 76.953 ms.
- `jdk.ClassLoad` `io.hyperraft.server.write.WriteCompletionTracker$1`: 56.868 → 57.633 ms.
- `jdk.ClassLoad` `io.hyperraft.benchmark.account.AccountCodec$$Lambda.0x00007f427039e6e0`: 74.361 → 74.844 ms.
- 全 JVM 暂停覆盖（不要求请求线程 ID）：`jdk.SafepointBegin` 58.881 → 58.956 ms; 已包含在上面的墙钟里，不再相加。
- 全 JVM 暂停覆盖（不要求请求线程 ID）：`jdk.GCPhasePause` 58.964 → 73.105 ms; 已包含在上面的墙钟里，不再相加。

试次 2: 34.779 → 36.090; 1.311 ms; `hyperraft-write-results-1#32`.

| 方法自身时间：已减去观测到的子调用 | ms |
|---|---:|
| `io.hyperraft.server.write.WriteCompletionTracker.result` | 0.372 |
| `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` | 0.301 |
| `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` | 0.224 |
| `io.hyperraft.benchmark.account.AccountCodec.decodeResult` | 0.208 |
| `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` | 0.101 |
| `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` | 0.037 |
| `io.hyperraft.observability.metric.ClientObservation.completed` | 0.025 |
| `io.hyperraft.benchmark.account.AccountCodec.readResult` | 0.019 |
| `io.hyperraft.benchmark.account.AccountCodec.decode` | 0.014 |
| `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` | 0.012 |

| 完整操作（包含内部调用，不可再加） | wall ms | CPU ms |
|---|---:|---:|---:|
| N/A | N/A | N/A |

同期 JVM 覆盖（不是可相加的原因份额）：

- `jdk.ClassLoad` `io.hyperraft.benchmark.FixedAccountDriver$Terminal`: 35.790 → 36.066 ms.
- `jdk.ClassLoad` `io.hyperraft.server.write.WriteCompletionTracker$1`: 34.801 → 35.030 ms.

试次 3: 68.616 → 72.628; 4.013 ms; `hyperraft-write-results-1#43`.

| 方法自身时间：已减去观测到的子调用 | ms |
|---|---:|
| `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` | 1.048 |
| `io.hyperraft.server.write.WriteCompletionTracker.result` | 0.929 |
| `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` | 0.784 |
| `io.hyperraft.benchmark.account.AccountCodec.decodeResult` | 0.512 |
| `io.hyperraft.observability.metric.ClientObservation.completed` | 0.288 |
| `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` | 0.247 |
| `io.hyperraft.benchmark.account.AccountCodec.readResult` | 0.112 |
| `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` | 0.057 |
| `io.hyperraft.benchmark.account.AccountCodec.decode` | 0.021 |
| `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` | 0.014 |

| 完整操作（包含内部调用，不可再加） | wall ms | CPU ms |
|---|---:|---:|---:|
| N/A | N/A | N/A |

同期 JVM 覆盖（不是可相加的原因份额）：

- `jdk.ClassLoad` `io.hyperraft.benchmark.FixedAccountDriver$Terminal`: 71.581 → 72.585 ms.
- `jdk.ClassLoad` `io.hyperraft.server.write.WriteCompletionTracker$1`: 68.650 → 69.004 ms.
- `jdk.ClassLoad` `io.hyperraft.benchmark.account.AccountCodec$$Lambda.0x00007f937c39fa70`: 70.806 → 70.925 ms.

### S

试次 1: 53.425 → 55.650; 2.225 ms; `hyperraft-write-results-1#32`.

| 方法自身时间：已减去观测到的子调用 | ms |
|---|---:|
| `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` | 1.231 |
| `io.hyperraft.benchmark.account.AccountCodec.decodeResult` | 0.422 |
| `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` | 0.244 |
| `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` | 0.191 |
| `io.hyperraft.benchmark.account.AccountCodec.readResult` | 0.048 |
| `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` | 0.040 |
| `io.hyperraft.observability.metric.ClientObservation.completed` | 0.022 |
| `io.hyperraft.benchmark.account.AccountCodec.decode` | 0.013 |
| `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` | 0.012 |
| `io.hyperraft.server.write.WriteCompletionTracker.result` | 0.002 |

| 完整操作（包含内部调用，不可再加） | wall ms | CPU ms |
|---|---:|---:|---:|
| N/A | N/A | N/A |

同期 JVM 覆盖（不是可相加的原因份额）：

- `jdk.ClassLoad` `io.hyperraft.benchmark.FixedAccountDriver$Terminal`: 54.420 → 55.626 ms.

试次 2: 39.481 → 42.030; 2.548 ms; `hyperraft-write-results-1#43`.

| 方法自身时间：已减去观测到的子调用 | ms |
|---|---:|
| `io.hyperraft.benchmark.account.AccountCodec.decodeResult` | 1.527 |
| `io.hyperraft.observability.metric.ClientObservation.completed` | 0.377 |
| `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` | 0.293 |
| `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` | 0.189 |
| `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` | 0.066 |
| `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` | 0.041 |
| `io.hyperraft.benchmark.account.AccountCodec.readResult` | 0.027 |
| `io.hyperraft.benchmark.account.AccountCodec.decode` | 0.013 |
| `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` | 0.013 |
| `io.hyperraft.server.write.WriteCompletionTracker.result` | 0.002 |

| 完整操作（包含内部调用，不可再加） | wall ms | CPU ms |
|---|---:|---:|---:|
| N/A | N/A | N/A |

同期 JVM 覆盖（不是可相加的原因份额）：

- `jdk.ClassLoad` `io.hyperraft.benchmark.account.AccountCodec$$Lambda.0x00007fb0dc39ef88`: 40.436 → 41.425 ms.
- `jdk.ClassLoad` `io.hyperraft.benchmark.FixedAccountDriver$Terminal`: 41.738 → 42.001 ms.

试次 3: 47.589 → 50.159; 2.570 ms; `hyperraft-write-results-1#43`.

| 方法自身时间：已减去观测到的子调用 | ms |
|---|---:|
| `io.hyperraft.benchmark.FixedAccountDriver.lambda$drive$3` | 1.015 |
| `io.hyperraft.benchmark.account.AccountCodec.lambda$decodeResult$5` | 0.963 |
| `io.hyperraft.benchmark.account.AccountCodec.decodeResult` | 0.404 |
| `io.hyperraft.server.write.WriteCompletionTracker.lambda$submit$2` | 0.070 |
| `io.hyperraft.benchmark.HyperRaftNormalLane.lambda$submit$0` | 0.044 |
| `io.hyperraft.observability.metric.ClientObservation.completed` | 0.025 |
| `io.hyperraft.benchmark.account.AccountCodec.readResult` | 0.021 |
| `io.hyperraft.server.write.WriteReceipt.lambda$delivery$1` | 0.014 |
| `io.hyperraft.benchmark.account.AccountCodec.decode` | 0.012 |
| `io.hyperraft.server.write.WriteCompletionTracker.result` | 0.002 |

| 完整操作（包含内部调用，不可再加） | wall ms | CPU ms |
|---|---:|---:|---:|
| N/A | N/A | N/A |

同期 JVM 覆盖（不是可相加的原因份额）：

- `jdk.ClassLoad` `io.hyperraft.benchmark.FixedAccountDriver$Terminal`: 49.146 → 50.134 ms.
- `jdk.ClassLoad` `io.hyperraft.benchmark.account.AccountCodec$$Lambda.0x00007f933039f618`: 48.582 → 48.827 ms.

JRaft 对照：1.1 的终点不同；第 5 项只有 5.1 共同结果交付区间，没有与 H 收条清理一一对应的 5.5/5.6。内部回调/解码在 J 的完整子步骤表中，不把缺失子边界写成零。

## 启动阶段证据

| revision | trial | class | 比 ready 提前 ms |
|---|---:|---|---:|
| D | 1 | `io.hyperraft.observability.metric.ClientObservation` | 5273.016 |
| D | 1 | `java.util.function.LongUnaryOperator` | -598.411 |
| D | 1 | `io.hyperraft.server.write.WriteCompletionTracker$1` | -600.669 |
| D | 1 | `io.hyperraft.runtime.state.ApplyResultNotification` | -560.507 |
| D | 1 | `io.hyperraft.runtime.state.WriteApplication$State` | -561.905 |
| D | 2 | `io.hyperraft.observability.metric.ClientObservation` | 4852.647 |
| D | 2 | `java.util.function.LongUnaryOperator` | -565.841 |
| D | 2 | `io.hyperraft.server.write.WriteCompletionTracker$1` | -566.944 |
| D | 2 | `io.hyperraft.runtime.state.ApplyResultNotification` | -537.243 |
| D | 2 | `io.hyperraft.runtime.state.WriteApplication$State` | -538.603 |
| D | 3 | `io.hyperraft.observability.metric.ClientObservation` | 4575.164 |
| D | 3 | `java.util.function.LongUnaryOperator` | -599.383 |
| D | 3 | `io.hyperraft.server.write.WriteCompletionTracker$1` | -601.391 |
| D | 3 | `io.hyperraft.runtime.state.ApplyResultNotification` | -550.564 |
| D | 3 | `io.hyperraft.runtime.state.WriteApplication$State` | -551.708 |
| S | 1 | `io.hyperraft.runtime.state.ApplyResultNotification` | 4093.886 |
| S | 1 | `io.hyperraft.runtime.state.WriteApplication$State` | 4093.127 |
| S | 1 | `io.hyperraft.server.write.WriteCompletionTracker$1` | 3695.250 |
| S | 1 | `io.hyperraft.observability.metric.ClientObservation` | 4256.981 |
| S | 2 | `io.hyperraft.runtime.state.ApplyResultNotification` | 4586.460 |
| S | 2 | `io.hyperraft.runtime.state.WriteApplication$State` | 4585.161 |
| S | 2 | `io.hyperraft.server.write.WriteCompletionTracker$1` | 4165.561 |
| S | 2 | `io.hyperraft.observability.metric.ClientObservation` | 4759.422 |
| S | 2 | `java.util.function.LongUnaryOperator` | 4759.056 |
| S | 3 | `io.hyperraft.runtime.state.ApplyResultNotification` | 4296.998 |
| S | 3 | `io.hyperraft.runtime.state.WriteApplication$State` | 4296.751 |
| S | 3 | `io.hyperraft.server.write.WriteCompletionTracker$1` | 3857.104 |
| S | 3 | `io.hyperraft.observability.metric.ClientObservation` | 4448.233 |
