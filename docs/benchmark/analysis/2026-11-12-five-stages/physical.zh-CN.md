# 物理次数、CPU 与堆分配：这五步实际省了多少工作

完整 ZIP 的 SHA-256 与 GitHub artifact 一致；42 组 matrix 在完整原始包上重新提取、逐文件校验。36 组 H 的 108 个副本窗口各记录 4096 条 append，计数闭合，无缺项。J 的 6 组没有等价原生计数，保留 N/A。每版本/负载合并 3 次、12288 个请求。

[Raw counters](publication/physical-counters.json) · [Verification](publication/physical-verification.json) · [Full report](README.zh-CN.md)

## 1. 完整物理计数

Leader DATA / batches：这次每个样本的 DATA force 与追加批次数恰好相同。REPLICATION 为全部三个节点的出站复制类消息，包括追加、ACK 和心跳；不是 UDP 包数。所有 H case 的 DIRECTORY force 增量为 0，此基线原本就没有测量窗口内的目录 force，不能计为 S5 收益。

### fixed-default

| Version | Leader DATA / batches | Leader METADATA | Three-node DATA | Three-node METADATA | Three-node force total | Three-node outbound REPLICATION |
|---|---:|---:|---:|---:|---:|---:|
| H_BEFORE | 1030 | 1681 | 2140 | 2845 | 4985 | 2380 |
| H_S1 | 995 | 1616 | 2067 | 2727 | 4794 | 2270 |
| H_S2 | 869 | 1459 | 1876 | 2515 | 4391 | 2158 |
| H_S3 | 1074 | 1686 | 2117 | 2776 | 4893 | 2226 |
| H_S4 | 1049 | 1736 | 2143 | 2877 | 5020 | 2316 |
| H_AFTER | 1050 | 1567 | 2166 | 2733 | 4899 | 2382 |
| JRAFT | N/A | N/A | N/A | N/A | N/A | N/A |

### fixed-history

| Version | Leader DATA / batches | Leader METADATA | Three-node DATA | Three-node METADATA | Three-node force total | Three-node outbound REPLICATION |
|---|---:|---:|---:|---:|---:|---:|
| H_BEFORE | 951 | 1576 | 1990 | 2636 | 4626 | 2166 |
| H_S1 | 901 | 1524 | 1968 | 2633 | 4601 | 2252 |
| H_S2 | 934 | 1554 | 1985 | 2639 | 4624 | 2206 |
| H_S3 | 907 | 1531 | 1959 | 2633 | 4592 | 2258 |
| H_S4 | 872 | 1504 | 1946 | 2614 | 4560 | 2268 |
| H_AFTER | 901 | 1323 | 1947 | 2425 | 4372 | 2276 |
| JRAFT | N/A | N/A | N/A | N/A | N/A | N/A |

## 2. S5 的确减少了 metadata force，但不是每次都减少

普通负载 Leader 的 metadata force 从 1,736 次降到 1,567 次（−9.74%），带历史负载从 1,504 次降到 1,323 次（−12.03%）。这支持“合并提交目标、共用元数据落盘”确实减少了需要强制刷盘的次数，已不只是源码上的可能性。但它不是精确的融合命中率：没有融合命令身份计数，批次形成和复制时序也可能改变次数，不能把每少一次 force 都绑定到某个请求或某种合并。

三副本总 force 的改善较小：普通负载 5,020→4,899（−2.41%），带历史负载 4,560→4,372（−4.12%）。原因在数字上很直接：DATA force 没有减少；前者还从 2,143 增到 2,166 次，后者 1,946→1,947。我们减少的是一部分元数据 force，数据日志仍要持久化。两负载的三次中各只有两次总 force 下降，第二次均回升。

| Workload / trial | Leader METADATA S4 → final | Leader DATA / batches S4 → final | Three-node total forces S4 → final |
|---|---:|---:|---:|
| fixed-default / 1 | 571 → 490 | 346 → 331 | 1645 → 1526 |
| fixed-default / 2 | 573 → 574 | 356 → 379 | 1633 → 1724 |
| fixed-default / 3 | 592 → 503 | 347 → 340 | 1742 → 1649 |
| fixed-history / 1 | 524 → 417 | 305 → 286 | 1562 → 1408 |
| fixed-history / 2 | 481 → 486 | 284 → 338 | 1451 → 1540 |
| fixed-history / 3 | 499 → 420 | 283 → 277 | 1547 → 1424 |

实际 Leader 平均批次远小于上限 32：普通负载 S4 11.714 条→final 11.703 条；带历史负载 14.092→13.638 条。继续提高上限并不会自动形成更大的批次。消息数也没有跟着 S5 下降：普通负载三副本出站 2,316→2,382，带历史 2,268→2,276。不能把本次结果解释成“少发了网络包，所以更快”。

## 3. S4 减少了一小部分堆分配，仍远非 zero GC

以下是整个 JVM（三个副本和驱动）的平均每成功请求资源量，不是单个网络线程的数据。heap 为 ThreadMXBean 的 Java 堆分配，不含 direct/native/mmap 内存。

| Workload | Version | CPU ms / request | Heap KiB / request | GC collections / collector ms, all 3 trials |
|---|---|---:|---:|---:|
| fixed-default | H_S3 | 0.649414 | 19.736504 | 6 / 149 |
| fixed-default | H_S4 | 0.643717 | 19.377822 | 6 / 141 |
| fixed-default | H_AFTER | 0.641276 | 19.343125 | 6 / 137 |
| fixed-default | JRAFT | 0.402832 | 15.717303 | 6 / 64 |
| fixed-history | H_S3 | 0.396322 | 19.460155 | 6 / 43 |
| fixed-history | H_S4 | 0.386556 | 19.004841 | 6 / 36 |
| fixed-history | H_AFTER | 0.392253 | 19.053930 | 6 / 37 |
| fixed-history | JRAFT | 0.240885 | 15.716936 | 3 / 19 |

S4 相对 S3：普通负载每请求减少 367.29 bytes（−1.82%），带历史减少 466.24 bytes（−2.34%）；两负载各 3 次的堆分配都下降。这是有重复证据的小幅收益，不能称消除了分配。CPU 均值分别下降 0.88% 和 2.46%，但并非每次下降；第一次试验的 CPU 反而更高。GC 仍实际发生。由于没有按组件分配归属的数据，不能独占归因于网络编码/claim/direct buffer。

S5 相对 S4：普通负载 heap −0.18%、CPU −0.38%；带历史 heap +0.26%、CPU +1.47%。因此“force 更少”已测到，“CPU、分配也都更少”没有测到。最终 H 的 CPU 与堆分配仍高于 J；GC 也没有消失；这些资源计数本身不能分摊 E2E 毫秒差额。

## 4. 这些计数究竟覆盖哪里

- **取样窗口：**三个节点依次 HTTP 抓取，physical 窗口比 driver 更宽，各节点边界不同，没有保存准确 scrape 时间。它可以包含抓取前已执行的 follower 尾部和心跳，不包括抓取后才完成的尾部。每副本 4096 条已被记录，说明追加日志数量闭合，不说明后续提交传播/心跳都已完成。[NormalMatrixCase.java:48](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/NormalMatrixCase.java#L48)
- **预热与历史：**512 条在同 JVM 的另一个 fleet；history 的 4096 条在 baseline 前，计数已相减排除，但 JIT、heap、GC 的后续影响仍可能延续。资源快照夹住 driver，包含快照本身的部分开销，物理抓取和最终 verify 不在资源窗口内。[NormalMatrixCase.java:48](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/NormalMatrixCase.java#L48) [MatrixResources.java:26](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/MatrixResources.java#L26)
- **磁盘含义：**这是 LogStorage 中成功返回的 FileChannel force 调用计数，不是全进程/全主机 fsync 数，也不是设备物理刷缓存次数。耗时是调用墙钟，可能含 JVM/调度暂停，不能当纯磁盘服务时间。DURABLE marker 数绝不能替代它。[LogSegment.java:98](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-storage/src/main/java/io/hyperraft/storage/log/LogSegment.java#L98) [LogMetadataJournal.java:174](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-storage/src/main/java/io/hyperraft/storage/log/LogMetadataJournal.java#L174)
- **网络含义：**只有 Aeron publication 接受成功才计 outbound；复制类包含请求、ACK、心跳。只求出站和，避免收发双计数；不是 UDP 包、重传包或远端收到的数量。[AeronPeerOutbound.java:122](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/hyperraft-transport-aeron/src/main/java/io/hyperraft/transport/aeron/peer/AeronPeerOutbound.java#L122)
- **观测开销：**固定负载没有 Java agent/逐步骤探针，但 `-Dbenchmark.observe=true` 仍打开。H 原生计数和 J 的可观测性不相同，没有单独隔离这部分开销，不能叫“完全无探针”。[normal_five_changes.py:268](https://github.com/smartscity/HyperRaft/blob/2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa/scripts/benchmark/normal_five_changes.py#L268)
- **均摊不是归因：**force/request、CPU/request、bytes/request 是窗口总量均摊。不会把三副本并行 force 时间相加当成某请求的全程耗时；也不会用它给诊断探针 E2E 或固定负载 E2E 做毫秒分账。GC collector ms 是收集器累计时间，不能直接当成精确 stop-the-world 总时长。

## 5. 可直接放入总评的结论

**这五步里，“少做无效工作”已经有物理证据，但幅度有限。** S4 让每请求堆分配下降约 2%；S5 让 Leader metadata force 下降约 10%–12%，三副本总 force 下降约 2%–4%。这些收益没有消除数据落盘，也没有消除 GC。最终诊断链路最大的跨引擎差额在第 5 项结果返回；第 9 项较慢的约 6 ms，几乎被第 12 项较快的约 6 ms 抵消。因此下一步应优先缩短“业务已算完，却还没把结果交给调用方”的两个批次等待点；网络字节复制、direct buffer 或继续只盯第 9 项，都不能单独解释当前差距。物理计数与诊断时序是两组不同观测，不能把它们拼成固定负载全程差额的加法。
