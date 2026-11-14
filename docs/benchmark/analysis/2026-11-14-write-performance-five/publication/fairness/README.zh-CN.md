# 窗口与批次口径更正

**旧报告“HyperRaft 与 JRaft 都严格 W1”的说明不成立。** 两边配置数字都是 1，但 JRaft 1.4.1 允许第二条数据复制 RPC 进入；HyperRaft 的限制是严格一条。旧原始结果和报告保留，不改数字；它们描述旧配置下的实测表现，不能继续标为有效窗口相等的 W1 对照。

本说明是源码核查和新实验计划，**不是新一轮性能结果**。新的真实暂停 ACK 门禁及 Benchmark 状态，以各自原始收据为准；源码映射不能代替该门禁。

| 项目 | HyperRaft 旧配置 | JRaft 1.4.1 旧配置 | 新对照 |
|---|---|---|---|
| 原生窗口配置值 | 1 | 1 | H=2，J=1 |
| 源码允许的数据在途窗口 | 1 | 2 | 都为 2，须真实饱和验证 |
| 最大条目数 | 32 | 32 | 都保留 32 |
| JRaft append 数据阈值 | 不适用 | `maxBodySize` 默认 512 KiB | 显式 49,152 bytes |
| JRaft `maxByteCountPerRpc=49152` | 不适用 | 控制 snapshot 文件复制 | 保留，但不再称 append 上限 |

```mermaid
flowchart LR
  subgraph H[旧 HyperRaft：配置 1]
    H1[第 1 条数据 RPC 在途] --> H2[第 2 条必须等 ACK]
  end
  subgraph J[旧 JRaft：配置 1]
    J1[第 1 条数据 RPC 在途] --> J2[第 2 条仍可发送]
    J2 --> J3[第 3 条才受窗口限制]
  end
  H2 -. 新对照改成有效窗口 2 .-> N[H 配置 2 / J 配置 1\n暂停 ACK 验证达到 2、阻止第 3 条\n释放后业务及三副本一致]
  J3 -. 保留第三方引擎原生行为 .-> N
```

原因很具体：JRaft 在已有在途数**大于**配置值时才拒绝继续发送。配置为 1 时，已有一条仍可再发。不能把配置改成 0 冒充严格 W1：它还控制回执重排队列，第一张回执就会触发清空/重新 Probe。`pipeline=false` 也不改变这个 sender 限制。源码见 [Replicator.java](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/core/Replicator.java#L591)。

字节参数也要分清。AppendEntries 使用 `maxBodySize`，而 `maxByteCountPerRpc` 用于 [CopySession](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/storage/snapshot/remote/CopySession.java#L281)。前者在加入下一条前检查已累计的数据，因此是软阈值，不能称为 RPC 完整线缆字节硬上限。账户 LEGACY 请求 29 bytes，SBE 请求 32 bytes；最多 32 条时，业务数据分别最多 928 / 1,024 bytes，通常条目数先限制批次。**旧参数标错并不证明旧测量实际发生过字节越界，也不能据此解释全部性能差距。** 协议头、元数据和实际 wire bytes 另算，缺失则 UNKNOWN。

新 revision 3 将所有 BEFORE、六个增量、JRaft、独立 SBE、冷首笔和 128 请求资格 fixture 统一为有效 W2。原生参数与源码推导窗口分字段记录；真实门禁必须证明有足够积压、达到两条、第三条被原生 sender 阻止，并排除心跳/Probe。门禁释放后要完成真实业务结果及三副本一致性校验。

仍是 72 主持续格、12 SBE 格、12 冷首笔，共 96 格，计时上限 9,060 秒，无自动重跑。固定负载也关闭生产 metrics/export 成本，诊断总体单独保留。**本轮五项收益只看本轮共同 harness、有效 W2 下的相邻 checkpoint。相对旧 run 的变化混有窗口、观测配置和主机时序差异，不能归为五项改造收益。**

核对的官方 source JAR：`jraft-core-1.4.1-sources.jar`，SHA-256 `0aa1a58047ae16befbb2ac545d48f41a3f2028d08f7de9f06cddf555160a1ef3`；其中 Replicator SHA-256 `7c082718b8b270b21f20fcb958bfd1eb851cdd6646cd726813abf2cd5fa1a210`。已与 v1.4.1 tag 同文件核对；实际运行仍绑定其二进制依赖 SHA、common harness SHA 和固定源码 commit。

源码身份记录原字节保存在 [jraft-source-review.json](jraft-source-review.json)，状态为 **SOURCE_REVIEWED**：这是此前从官方 Maven sources JAR 与官方 tag 逐字节核对的记录，不表示本次 runner 重新下载源码。计时前的真实窗口门禁另行绑定实际加载的 JRaft JAR 和共同 agent SHA。该门禁只在最终 runtime 上以 LEGACY 执行：双方各 1 笔准备请求，然后 128 笔正确性请求；这些请求不进入性能总体。SBE 窗口及 49,152 字节阈值边界未单独实测，七个 checkpoint 不冒充各自完成扣 ACK 实测。

**32 条不是共同的 fsync 批次上限。** 本轮对齐准入 `applyBatch` 和复制 `maxEntries`；JRaft 的 [LogManagerImpl.AppendBatcher](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/storage/impl/LogManagerImpl.java#L482) 可聚合最多 256 个 StableClosure，并受 `maxAppendBufferSize` 和 `endOfBatch` 刷出控制，因此一次磁盘写入可能合并多个 32 条准入批次。H 普通 append 任务上限仍是 32 条。保留双方原生磁盘聚合策略，不限制 J 的算法来制造优势；实际聚合量只从诊断总体观察，固定无观测总体的物理批次/force 次数为 UNKNOWN。源码记录中的 LogManagerImpl SHA 为 `f26c5669222aecf495998acec0251b2c42594057330c88e282ae3b219472c041`。
