# Window and batch accounting correction

**The previous statement that HyperRaft and JRaft both had a strict W1 window was incorrect.** Both configured values were 1, but JRaft 1.4.1 permits a second data-replication RPC while HyperRaft limits the window to one. Historical reports and raw numbers remain unchanged. They describe measurements under the old configuration; they are not an equal-effective-window W1 comparison.

This document records source review and the revised experiment plan, **not new performance results**. The native hold-ACK gate and Benchmark each require their own original execution receipts. Source-derived limits do not replace the native gate.

| Setting | Previous HyperRaft | Previous JRaft 1.4.1 | New comparison |
|---|---|---|---|
| Native configured window | 1 | 1 | H=2, J=1 |
| Source-derived data-flight limit | 1 | 2 | Both 2; native saturation must verify it |
| Maximum entries | 32 | 32 | Both remain 32 |
| JRaft append-data threshold | N/A | `maxBodySize`, default 512 KiB | Explicit 49,152 bytes |
| JRaft `maxByteCountPerRpc=49152` | N/A | Snapshot file-copy setting | Retained, never called an append limit |

```mermaid
flowchart LR
  subgraph H[Previous HyperRaft: native setting 1]
    H1[First data RPC in flight] --> H2[Second must wait for ACK]
  end
  subgraph J[Previous JRaft: native setting 1]
    J1[First data RPC in flight] --> J2[Second can still be sent]
    J2 --> J3[Third is blocked by the window]
  end
  H2 -. New effective window 2 .-> N[H native 2 / J native 1\nHold ACKs: reach 2 and block third\nRelease: verify results and replica agreement]
  J3 -. Preserve native library behavior .-> N
```

JRaft refuses another send only when the current flight count is **greater than** the configured value. At a setting of 1, one existing flight still permits another. Setting it to 0 is unsafe as a W1 mapping: the same value bounds the response-reordering queue, so its first response triggers reset and probing. `pipeline=false` does not change this sender limit. See [Replicator.java](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/core/Replicator.java#L591).

AppendEntries aggregates data using `maxBodySize`; `maxByteCountPerRpc` belongs to [CopySession](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/storage/snapshot/remote/CopySession.java#L281). The append threshold checks accumulated data before adding the next entry, so it is a soft threshold, not a hard complete-RPC wire-byte cap. LEGACY account requests are 29 bytes and SBE requests 32 bytes. At 32 entries their business data totals at most 928 / 1,024 bytes, so the entry count ordinarily limits these small-payload batches first. **The mislabeled parameter does not establish an observed byte-limit violation in the old run or explain the entire performance gap.** Protocol headers, metadata and wire bytes have separate scopes and remain UNKNOWN where unmeasured.

Revision 3 aligns BEFORE, six increments, JRaft, separate SBE controls, cold first writes and 128-request qualification fixtures to effective W2. Metadata distinguishes native values from source-derived windows. The native gate must prove sufficient backlog, two active data flights and native rejection of the third, excluding heartbeat/probe traffic. Releasing ACKs must complete real business results and three-replica agreement.

The plan remains 72 primary sustained cases, 12 separate SBE cases and 12 cold cases: 96 cases, a 9,060-second timing budget, and no automatic timing retries. Fixed workloads also disable production metrics/export; diagnostic populations stay separate. **Attribute the five changes only through adjacent checkpoints measured with the same new harness and effective W2. Differences from older runs also contain window, observation and host-order changes, and cannot be called benefits of these five changes.**

Verified official source artifact: `jraft-core-1.4.1-sources.jar`, SHA-256 `0aa1a58047ae16befbb2ac545d48f41a3f2028d08f7de9f06cddf555160a1ef3`; Replicator SHA-256 `7c082718b8b270b21f20fcb958bfd1eb851cdd6646cd726813abf2cd5fa1a210`. The corresponding file was matched to the v1.4.1 tag. Actual execution separately binds binary dependency hashes, the common harness hash and pinned source commits.

The original source identity record is preserved in [jraft-source-review.json](jraft-source-review.json) as **SOURCE_REVIEWED**: the earlier review compared the official Maven sources JAR and official tag byte for byte. It does not claim that this runner downloaded the source again. A separate prerequisite native gate binds the actual loaded JRaft JAR and common agent SHA. That gate runs only on the final runtime with LEGACY: one setup request, then 128 correctness requests per engine, excluded from performance populations. SBE windows and the 49,152-byte threshold boundary are not separately tested; this is not a held-ACK test of all seven checkpoints.

**32 entries is not a shared fsync-batch cap.** This experiment aligns admission `applyBatch` and replication `maxEntries`. JRaft [LogManagerImpl.AppendBatcher](https://github.com/sofastack/sofa-jraft/blob/v1.4.1/jraft-core/src/main/java/com/alipay/sofa/jraft/storage/impl/LogManagerImpl.java#L482) can aggregate up to 256 StableClosures, subject to `maxAppendBufferSize` and `endOfBatch` flushing; one disk write may combine multiple 32-entry admission batches. H ordinary append tasks remain capped at 32 entries. Native disk aggregation stays intact; J is not artificially constrained to favor H. Actual aggregation is observed only in the separate diagnostic population; physical batch/force counts for observer-disabled fixed workloads are UNKNOWN. The reviewed LogManagerImpl source SHA is `f26c5669222aecf495998acec0251b2c42594057330c88e282ae3b219472c041`.
