# Phase C：首发等待门禁诊断

Actions [41179560531](https://github.com/smartscity/HyperRaft/actions/runs/41179560531) · 18 cases · 3 × B/C/J/J/C/B · EPYC 9V45 · 2 vCPU · Java 21 · native durability.

本轮没有新增运行时优化。原始 d301fd7 与保留缓存的 9942c13 使用同一 9942c13 探针/harness；9942c13 的生产运行时与 Phase B 的 5e10100 相同。不能把本轮 60.432 ms 与上轮 64.160 ms 的差额记成复制优化收益。

完整 ZIP SHA256、原始 manifest、源码/二进制身份、18 个完整请求时间线、无 native dump 干扰、历史/副本校验、本轮新增 peer/存储槽覆盖均在本地重新验证通过。远端正确性：baseline 2、candidate 3、Storage 59；Python 68，均通过。正式容量 NOT_COMPARABLE。

[Raw evidence and reproduction](../../evidence/2026-10-31-normal-write-optimization/phase-c-41179560531/README.md) · [Complete comparison](../../evidence/2026-10-31-normal-write-optimization/phase-c-41179560531/comparison.json)

## 全程与十二位置

| Variant | N | Mean ms | P50 ms | P99 ms | P99.9 ms | Max ms |
|---|---:|---:|---:|---:|---:|---:|
| BASELINE | 54410 | 70.478 | 67.412 | 139.787 | 511.596 | 540.571 |
| CANDIDATE | 63474 | 60.432 | 56.812 | 127.053 | 420.336 | 432.483 |
| JRAFT | 72993 | 52.458 | 45.922 | 121.487 | 323.679 | 504.499 |

每格 Mean / P50 / P99，ms。1–5 划分全程；2 = 9 + 12；6–12 有嵌套/重叠，分位数不能相加。

| 位置 | 原始 HyperRaft | 缓存 HyperRaft | JRaft |
|---|---:|---:|---:|
| 1. 请求提交 / 准入排队 | 1.553 / 1.001 / 8.990 | 2.753 / 1.056 / 33.361 | 0.299 / 0.050 / 2.931 |
| 2. 日志接纳至业务 Apply 开始 | 68.219 / 65.212 / 136.986 | 56.645 / 53.609 / 117.739 | 50.948 / 44.535 / 119.385 |
| 3. 业务计算 | 0.005 / 0.002 / 0.056 | 0.008 / 0.002 / 0.198 | 0.012 / 0.001 / 0.034 |
| 4. 不可变状态安装 | 0.396 / 0.265 / 2.038 | 0.704 / 0.511 / 2.817 | 0.754 / 0.368 / 4.360 |
| 5. 状态安装至观察到完成 | 0.306 / 0.135 / 2.406 | 0.322 / 0.134 / 2.622 | 0.446 / 0.133 / 3.475 |
| 6. 存储准备 / 排队 | 0.231 / 0.065 / 1.855 | 0.190 / 0.067 / 1.768 | 1.368 / 0.129 / 30.980 |
| 7. Leader 日志同步持久化 | 1.678 / 1.193 / 6.521 | 1.938 / 1.389 / 8.370 | 0.831 / 0.344 / 3.747 |
| 8. 首次发送至首次成功 ACK | 7.604 / 6.646 / 22.324 | 9.111 / 7.909 / 32.321 | 3.592 / 1.516 / 37.160 |
| 9. 日志接纳至提交派发 | 26.474 / 23.393 / 75.335 | 29.179 / 26.498 / 81.781 | 3.836 / 1.704 / 37.339 |
| 10. 提交元数据存储排队 | 0.204 / 0.046 / 1.992 | 0.144 / 0.042 / 1.569 | N/A |
| 11. 提交元数据持久化 | 1.302 / 0.930 / 4.734 | 1.447 / 0.962 / 5.997 | N/A |
| 12. 提交派发至业务 Apply 开始 | 41.745 / 39.099 / 113.404 | 27.466 / 21.694 / 91.663 | 47.111 / 41.460 / 115.307 |

![12 stages](phase-c-diagnostic-stages.zh-CN.svg)

## 首发前等待：与哪种存储槽重叠

这是 RESERVED → 首次 SENT 的请求窗口，不是操作自身耗时。一个请求可能等待其他多个 append 批次。槽覆盖提交到 worker、实际工作和 owner 取回完成的时间，不能标成纯磁盘耗时。

![Pre-send gates](phase-c-gates.zh-CN.svg)

| 平均耗时 ms | 原始 | 缓存 |
|---|---:|---:|
| preSendTotal | 18.852 | 20.046 |
| preSendStorageAPPEND | 15.302 | 15.556 |
| preSendStorageCOMMIT | 1.273 | 1.547 |
| preSendStorageREAD | 0.751 | 0.808 |
| preSendStorageUNKNOWN | 0.000 | 0.000 |
| preSendOutsideStorageSlots | 1.526 | 2.135 |
| preSendPostIoOwnerReturnOverlap | 2.445 | 2.109 |

最后一行是存储槽内部的交集，不能再加到前面。READ 包括缓存命中的复制读取，也可能包含冷 I/O；outside 仍需细分，不能全部归因给 JVM。所有样本存储槽边界完整、未知槽数为 0。

## peer 是否真的忙满

| 按日志条数计的 peer 机会 | 原始 | 缓存 |
|---|---:|---:|
| OFFERED | 335 (0.308%) | 184 (0.145%) |
| PROGRESS | 73877 (67.889%) | 85330 (67.216%) |
| PROGRESS_AND_INFLIGHT | 34608 (31.803%) | 41434 (32.639%) |

OFFERED = 新批可直接发送；PROGRESS = nextIndex 落后但没有保留的数据请求；PROGRESS_AND_INFLIGHT = 进度落后且仍有数据在途。每请求两个 peer 机会，不能当成两倍请求或独立耗时。

| 样本 | 全程 Mean ms | peer 占用范围 | 发送平均条数 | Track → owner ACK Mean ms | 数据重试 |
|---|---:|---:|---:|---:|---:|
| 1-1-BASELINE | 75.716 | 38.6%–43.5% | 19.932 | 9.724 | 0 |
| 1-6-BASELINE | 69.107 | 35.6%–40.4% | 18.996 | 7.838 | 0 |
| 2-1-BASELINE | 71.638 | 33.0%–37.8% | 20.980 | 8.356 | 0 |
| 2-6-BASELINE | 69.971 | 33.0%–37.2% | 21.441 | 8.269 | 0 |
| 3-1-BASELINE | 67.409 | 37.7%–39.8% | 20.620 | 8.465 | 0 |
| 3-6-BASELINE | 69.591 | 32.9%–38.2% | 20.990 | 8.173 | 0 |
| 1-2-CANDIDATE | 59.074 | 40.0%–41.4% | 25.833 | 9.780 | 0 |
| 1-5-CANDIDATE | 60.304 | 40.9%–45.8% | 25.832 | 10.630 | 0 |
| 2-2-CANDIDATE | 60.295 | 39.8%–44.0% | 26.167 | 10.421 | 0 |
| 2-5-CANDIDATE | 62.405 | 36.9%–40.0% | 25.649 | 9.693 | 0 |
| 3-2-CANDIDATE | 59.895 | 36.9%–40.7% | 25.947 | 9.484 | 0 |
| 3-5-CANDIDATE | 60.722 | 36.4%–40.2% | 25.699 | 9.413 | 0 |

ACK 区间包含传输、Follower 持久化和 Leader 消费响应，不是网络 RTT。没有 JRaft 对应窗口探针，因此不填零或伪造对称结果。slot 与 peer occupancy 互相重叠。

## 源码机制与下一项试验

`ReplicaAgent.step` 先 drain inbox；若 append 开始持久化就立即返回，最后的 `scheduleReplication` 没有执行机会。`LeaderReplicationFlow.pump` 的 ready peer 即使没有在途请求，也需要先获得存储槽来读追赶批次。缓存减少了实际读成本，却没有消除这个调度顺序。

```mermaid
flowchart LR
  subgraph BEFORE[当前路径]
    direction TB
    A["inbox 持续有新 append"] --> B["占用唯一存储槽"]
    B --> C["step 返回；复制读取仍排队"]
    C --> A
  end
  subgraph TRIAL[待实测试验]
    direction TB
    D["实际 inbox 进展"] --> E["下一就绪轮优先复制一次"]
    E --> F["有复制进展后归还 inbox 优先权"]
    F --> D
  end
  BEFORE ~~~ TRIAL
```

决策：先试有界轮流调度，暂不加入多批在途。收益未知。它可能缩短首发等待，也可能让复制批次变小、force 增多、准入/P99 恶化；必须和缓存基线在同一 runner 对照。不能把上图当成已经测得的优化后性能。

保留单批在途、重试身份、current-term quorum、本地 durable 水位和 Follower durable ACK。受控存储测试必须同时覆盖 catch-up 不被 append 饿死、append 继续进展，以及无新 ACK 不提前 commit。完整回归和重复计时后才能决定保留。

当前 CPU/off-CPU 火焰图、精确设备服务时间、操作系统调度延迟仍为 UNKNOWN；图中磁盘/内存标记表示参与机制，不能替代这些缺失测量。

## 为后续 WAL/Commit 评审保留的操作证据

以下是按操作计的均值，与上面的按请求加权第 7/11 项不同。force 是软件调用墙钟；剩余部分包含写入、文件操作、锁、CPU 和调度，不能全部归为 open/close。

| 运行时 | Append 批次 | 平均条数/append | Commit 次数 | 已完成条数/commit |
|---|---:|---:|---:|---:|
| BASELINE | 25123 | 2.166 | 4094 | 13.290 |
| CANDIDATE | 22356 | 2.839 | 3602 | 17.622 |

| 运行时 / 操作 | 墙钟均值 ms | 其中 force ms | 剩余 ms | Data / metadata / directory force 次数 |
|---|---:|---:|---:|---:|
| BASELINE / IO_BEGIN | 1.494 | 0.986 | 0.508 | 25123 / 25123 / 25123 |
| BASELINE / COMMIT_IO_BEGIN | 1.250 | 0.788 | 0.462 | 0 / 4094 / 4094 |
| CANDIDATE / IO_BEGIN | 1.754 | 1.248 | 0.506 | 22356 / 22356 / 22356 |
| CANDIDATE / COMMIT_IO_BEGIN | 1.412 | 0.924 | 0.489 | 0 / 3602 / 3602 |

每个 append 操作的三类 force、每个 commit 的 metadata/directory force 均保留。此表不能作为删除 force 的理由，也不能直接除以请求数推导端到端净收益。JRaft 原生 RocksDB force 的等价完整计数缺失，保持 N/A。
