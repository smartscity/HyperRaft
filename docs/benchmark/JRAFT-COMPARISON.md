# SOFA JRaft comparison

**Formal comparison remains NOT_RUN / NOT_COMPARABLE.** SOFA JRaft is pinned
to 1.4.1. Both engines require durable majority commit and successful Leader
Apply. JRaft uses Bolt TCP and synchronous RocksDB log and metadata writes.
HyperRaft uses Aeron UDP and a durable segmented WAL.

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
