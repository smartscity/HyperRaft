# SOFA JRaft comparison

**Formal comparison remains NOT_RUN / NOT_COMPARABLE.** SOFA JRaft is pinned
to 1.4.1. Both engines require durable majority commit and successful Leader
Apply. JRaft uses Bolt TCP and synchronous RocksDB log and metadata writes.
HyperRaft uses Aeron UDP and either the default segmented WAL or the
explicitly selected publication journal described in each study.

## Choose a workload

| Workload | Entry point and scope |
| --- | --- |
| [Counter Quick](RESULTS.md) | `compare_quick.py` defaults to three replicas and one Group. The historical smoke runs include the client RPC path. |
| [Multi-Group Counter](../engineering/Benchmark-Multi-Group-Adapter-2026-10-29.md) | The JRaft adapter supports three or five replicas, one listener per node and a shared client in-flight budget. Persisted cases accept up to 500 Groups. Capacity at that scale remains unverified. |
| [Normal account writes](../engineering/Write-Path-Correctness-2026-12-13.md) | `normal_five_changes.py run --effective-pair` measures embedded submission through the applied result in one Group with three replicas in one JVM. It excludes the remote client RPC path. |

## Normal account writes

The opt-in `EFFECTIVE_V1` policy allows up to two data RPCs per peer.
HyperRaft configures 2. JRaft 1.4.1 allows one more than its configured
maximum, so it configures 1. JRaft's `maxBodySize` controls append aggregation
and `maxByteCountPerRpc` limits snapshot copying. Actual window occupancy
remains unmeasured. Historical configured-window samples retain their original
settings.

The [write-path runbook](../../hyperraft-benchmark/WRITE-PATH-RUNBOOK.md#normal-account-writes-across-engines)
links the fixed-work checks and separate timing commands. The December 13
correctness check passed 128 fixed requests per engine.

### Replication cost, worker CPU and commit durability

The [December 15 follow-up](analysis/2026-12-15-replication-cost/final-report.en.md)
([中文](analysis/2026-12-15-replication-cost/final-report.zh-CN.md)) takes
the previous peer fan-out variant as its same-build control. It covers
36 timed cases and 10 independent diagnostic cases. The first 128-wide
attempt is archived separately because the JRaft listener could not bind
before warmup. Only the complete replacement comparison contributes.

The three additions together led that HyperRaft control on throughput,
mean and P99 in three of eight pairs. They never led JRaft on all three.
At 64 outstanding, lean polling alone used 6.77% less process CPU per write
than control with empty history and 11.31% less after preload. With empty
history its throughput also fell 15.11%. Commit carry alone led JRaft on
all three latency and throughput measures in both preloaded rounds.
Its Leader issued 13 metadata forces against 10 for control across those
two rounds. The observed win cannot be attributed to fewer metadata forces.
Keep each option experimental. See the [design and validation record](../engineering/Write-CPU-2026-12-15.md).

### Committed reads, peer encoding and paired acknowledgements

The [December 15 comparison](analysis/2026-12-15-write-ablation/final-report.en.md)
([中文](analysis/2026-12-15-write-ablation/final-report.zh-CN.md)) isolates three
changes against the same binary with the eleven previous V2 switches.
The previous control and all additions together were run at all widths.
The wider runs isolated only the extra paired ACK pass.

| Outstanding | Prior transfers | Control / combined / JRaft transfers per second | Control / combined / JRaft P99 in ms |
| ---: | ---: | ---: | ---: |
| 64 | 0 | 355.680 / 338.905 / 481.815 | 286.527 / 333.339 / 209.727 |
| 64 | 4,096 | 434.107 / 637.794 / 615.331 | 237.972 / 241.018 / 206.975 |
| 128 | 0 | 521.138 / 436.593 / 529.881 | 437.217 / 502.409 / 300.020 |
| 256 | 0 | 431.603 / 484.649 / 543.787 | 693.306 / 856.715 / 632.173 |

Treat the pooled numbers as directional. With the preloaded combination,
the two rounds yielded 422.5 and 1,300.8 transfers/s. Adding only peer
encoding reuse improved throughput and P99 against the control in both
pooled 64-outstanding workloads. Its CPU per transfer remained higher
than JRaft's. No individual or combined change met the consistent lead
criterion. See [the decisions and commands](../engineering/Apply-Read-2026-12-14.md).

### Bounded lookahead and worker wakeups

The [four-way comparison](analysis/2026-12-13-write-lookahead/final-report.en.md)
([中文](analysis/2026-12-13-write-lookahead/final-report.zh-CN.md)) ran the previous
seven V2 options, JRaft, the new write policies and all four additions
in forward and reverse order. Each timed case measured 1,024 embedded
account transfers at up to 64 outstanding on three local replicas.

| Initial history | Previous settings, transfers/s | All additions, transfers/s | JRaft, transfers/s | Pooled P99 in ms, previous / all / JRaft |
| --- | ---: | ---: | ---: | ---: |
| Empty | 566.771 | 568.367 | 441.067 | 202.051 / 211.766 / 231.710 |
| 4,096 | 471.555 | 516.487 | 446.680 | 235.621 / 236.004 / 209.330 |

The four additions together led JRaft on throughput, mean and P99
in two of four pairs. They led the previous settings on all three
in zero pairs. CPU per transfer exceeded JRaft in both histories.
The empty-history write-only arm ranged from 386 to 1,019 transfers/s.
The host was shared and busy. Keep the new options disabled by default.
See [the design and commands](../engineering/Write-Lookahead-2026-12-13.md)
for the separate 128-inflight correctness check and the timing limits.

### Write scheduling and idle polling

The [revised comparison](analysis/2026-12-13-adaptive-ack/final-report.en.md)
([中文](analysis/2026-12-13-adaptive-ack/final-report.zh-CN.md)) uses the same V2
distribution for the fixed pipeline, adaptive ACK pacing alone and all four
options together. A fourth arm uses JRaft. The
[first trial](analysis/2026-12-13-adaptive-first/final-report.en.md)
([中文](analysis/2026-12-13-adaptive-first/final-report.zh-CN.md)) preserves the
earlier aggressive reduction of the ACK budget and its regressions.

The revised combination led the fixed pipeline on throughput, mean and
P99 in all four rounds. It led JRaft on those three measures in three
rounds. With empty history it lost the first round, and its pooled P99.9
was higher. Process CPU per transfer exceeded JRaft in both histories.
The preloaded rounds varied from 555 to 874 transfers/s. The data support
further investigation with the [opt-in settings](../03-Configuration/02-Cluster-And-Node.md#write-scheduling-experiments).
They do not establish production capacity or a stable advantage.

### Bounded write pipeline

The [pipeline study](analysis/2026-12-13-write-pipeline/final-report.en.md)
([中文](analysis/2026-12-13-write-pipeline/final-report.zh-CN.md))
compares the ordinary v2 journal, ordered v2, the revised pipeline and
JRaft. This run does not include the default v1 format. The
[first pipeline trial](analysis/2026-12-13-pipeline-first/final-report.en.md)
([中文](analysis/2026-12-13-pipeline-first/final-report.zh-CN.md))
regressed on empty history. Its source and results remain separate.

Both revisions keep the limit at 32 entries per logical append and per
data RPC. The pipeline can combine up to two batches in one local force.
The revised policy also paces one unresolved publication for up to one
heartbeat interval capped at 64 ms. Both behaviors are opt-in. A zero
mailbox fill wait does not remove the scheduling delay.

The revised pipeline exceeded the pooled throughput of JRaft by 11.4% and
16.4% for empty and preloaded histories. Preloaded P99 was 36.4% higher.
It met mean and P99 parity in two of four same-round comparisons. These
short measurements on a shared host do not establish an overall win.
See [design and decision](../engineering/Write-Pipeline-2026-12-13.md).

### Publication journal on fresh logs

The [December 13 comparison](analysis/2026-12-13-publication-journal/final-report.en.md)
([中文](analysis/2026-12-13-publication-journal/final-report.zh-CN.md))
uses the same binaries and effective window across both histories. The
default v1 log and the experimental journal without ordered scheduling
isolated the change in storage. The journal delivered 2.82× the v1 throughput
on empty history and 2.54× after 4,096 transfers. It still had higher mean
and P99 than JRaft in both pooled comparisons. Adding ordered scheduling
reduced empty-history throughput and improved preloaded throughput.
Neither option is enabled by default. The short runs did not exercise
steady-state checkpoint cost. See the [compatibility limits](../engineering/Write-Publication-2026-12-13.md).

### Default write scheduling after the ordered write trials

The [default run](analysis/2026-12-13-ordered-write-default/final-report.en.md)
([中文](analysis/2026-12-13-ordered-write-default/final-report.zh-CN.md))
used a common corrected benchmark driver and `EFFECTIVE_V1` for all three
variants. Each completed two empty-history cases of 1,024 transfers. The
ordered write experiment was off. Pooled throughput was 170.5 writes/s on
`fd9fd88`, 167.9 with the updated runtime and 454.9 on JRaft. The difference
between the HyperRaft versions was within 5%. Both missed JRaft latency parity.

The [first attempt](analysis/2026-12-13-ordered-write-default-failed/appendix.en.md)
failed history verification. It is excluded. A deterministic test reproduced
a moving comparison target in the old verifier. Each pass now compares every
replica against one immutable Leader state before full per-transfer checks.
The failed sample did not record which replica or field differed.

The [ordered write candidate](analysis/2026-12-13-ordered-write-pipeline/final-report.en.md)
([中文](analysis/2026-12-13-ordered-write-pipeline/final-report.zh-CN.md))
lost throughput with empty history and gained throughput with 4,096 preloaded
transfers against its own controls. The latter had one sample per variant.
These measurements precede the opt-in gate and verifier fix. They do not
measure the default runtime with preloaded history.

### Earlier correctness repair

The local timed smoke run used a common `bbf1c5b` harness to compare
HyperRaft before (`52858aa`) and after (`bbf1c5b`) the repair with JRaft 1.4.1.
Each variant completed two 1,024-write cases without preload. Repaired
HyperRaft recorded higher mean and P99 latency than JRaft in both rounds.
See the [English report](analysis/2026-12-13-write-smoke/final-report.en.md)
or [简体中文报告](analysis/2026-12-13-write-smoke/final-report.zh-CN.md).

The full 18-sample `run --effective-pair` comparison across both history
sizes remains **NOT RUN**.

## Formal comparison requirements

Formal comparison requires identical hardware/JDK/payload/concurrency/inflight,
Groups, warmup/measurement, durability and apply-success semantics. Use fresh
JVMs in alternating A/B/B/A blocks, at least three valid samples per engine,
and retain every failure and run order. The existing `compare_quick.py` runs
fixed A then B and always labels formal comparison NOT_COMPARABLE. Report
native transports and distinguish single-host results from multi-host
measurements. See the [platform contract](../engineering/Benchmark-Platform.md).

Keep reasonable default and equivalently constrained tuned configurations
separate. For differences within 5%, analyze noise and dispersion and leave
the winner undecided. Production performance claims require restart and
fault durability acceptance. Keep fsync, replica count and consistency intact.
