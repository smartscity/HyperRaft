# Hosted Concurrency / Inflight experiment — 2026-10-24

**Actual run: PASS; formal performance comparison: NOT_COMPARABLE.**
[Actions run 40080295650](https://github.com/smartscity/HyperRaft/actions/runs/40080295650)
completed all eight jobs successfully. Branch head was `75ae3bfdeed2fe09dff5c49d6682bbe7f63d7d57`;
the tested clean PR merge ref was `f966524451c23864df4c4e7f0b2b33400d3eb7ff`.
The PR remains Draft and unmerged. This document and the final report-failure
test were added after measurement; the experiment is not relabelled as running
on the later evidence-documentation commit.

## Answer to the original 94 / 38 TPS question

The original [raw-data analysis](../hosted-smoke-analysis.md) shows C=1/I=1:
one submitter and one total outstanding request. Histogram-bounded mean latency
was 10.37–10.43 ms (3 Servers) and 25.23–25.37 ms (5 Servers), consistent with
94/38 TPS in a serial closed loop. Those results were never capacity estimates.

The new same-allocation controls establish that increasing the inflight window
can raise throughput substantially under unchanged correctness settings. With
C=1, I=1 → 8 increases TPS by 3.45–4.00x; I=1 → 32 increases it by 5.39–6.81x
across the four allocation/topology pairs. Observed maximum Client inflight
and pending writes reached exactly 1, 8 and 32 as configured. This is measured
pipelining, not merely a larger configuration value.

More submitter threads do **not** provide a consistent additional benefit at
fixed inflight. At I=8, C=1 → 4 changed median TPS by +5.9% / +4.1% on allocation
A (3/5 Servers), but -15.1% / -7.6% on B. At I=32, the corresponding changes were
+0.9% / -4.0% on A and -42.7% / -22.6% on B. Two repetitions do not establish
significance or a universally optimal thread count.

## Actual gradient results

Each allocation ran **all** points serially on both topologies, then repeated
the block in reverse. B began with the opposite order. Every case used fresh
Client/Server JVMs and directories, one Group, 32-byte commands, closed loop,
10 s warmup and 20 s measurement. Existing warmup inflight cap 8 was retained.
C is submitter threads inside one Client JVM; I is the total asynchronous
window, not per thread. Table values are per-point medians of two repetitions.

| C | I | 3 Servers A TPS | 3 Servers B TPS | 5 Servers A TPS | 5 Servers B TPS |
| ---: | ---: | ---: | ---: | ---: | ---: |
| 1 | 1 | 93.64 | 92.26 | 47.23 | 63.93 |
| 1 | 8 | 323.21 | 369.28 | 181.24 | 242.36 |
| 1 | 32 | 504.58 | 627.85 | 304.76 | 418.69 |
| 2 | 8 | 332.18 | 348.78 | 192.44 | 253.63 |
| 4 | 8 | 342.24 | 313.53 | 188.74 | 223.99 |
| 4 | 32 | 509.03 | 359.93 | 292.59 | 324.06 |

A = `forward`, AMD EPYC 7763, allocation `376da2245e294587b6e42e5883e287c4`.
B = `reverse`, AMD EPYC 9V74, allocation `705f2b6db16d412cb07d17188dec97ef`.
Both exposed **2 guest CPUs**, affinity `{0,1}`, approximately 8 GiB RAM,
Linux 6.17.0-1022-azure, ext4, Temurin 21.0.12.1+1-LTS and Aeron 1.51.0.
CPU model names' physical core counts are not guest CPU allocations.

Higher throughput has a latency cost. For C=1/I=1 → C=1/I=32, median P99 rose
from 26.48 → 136.31 ms (A/3), 84.41 → 109.84 ms (B/3), 53.48 → 219.15 ms
(A/5), and 92.80 → 218.10 ms (B/5). No throughput-only improvement is claimed.
Ranges, P99.9, histogram mean bounds, GC, per-window rates and all 48 individual
observations are in [diagnostic.json](diagnostic.json) and the linked reports.

## What the shared-runner evidence does and does not show

- **A's 5-Server cases are CPU constrained:** host CPU busy was 98.13–99.18%
  across their measured intervals, with CPU PSI `some` 93.53–96.19%. Six JVMs
  share the same two guest CPUs. These observations support substantial runnable
  task contention within that VM. They do not isolate each worker's CPU cost.
- **B also showed I/O stalls:** its 3-Server C=4/I=32 point had approximately
  22.40% iowait and 40.45% I/O PSI `some`, versus A's 4.04% and 16.02%. B's
  median TPS was 359.93 and P99 386.92 ms at that point, while B C=1/I=32 was
  627.85 TPS / 109.84 ms. This association makes a CPU-only explanation
  inadequate; it does not identify a specific disk, fsync or external tenant.
- **Machine/environment effects remain visible:** for identical C=1/I=32,
  B had 24.4% higher 3-Server TPS and 37.4% higher 5-Server TPS than A. These
  are descriptive cross-allocation differences, not an architecture regression
  or a causal estimate of shared-hardware loss. CPU model, storage behavior,
  time, placement and leader assignment are not fully controlled.
- Observed guest steal and visible-cgroup-root throttling deltas were zero.
  The visible root's `cpu.max` was unavailable; nested/parent quotas were not
  resolved. Zero observed steal does not prove absence of host interference.
- Host samples cover about 19–20 s inside the existing wall-clock phase markers;
  the edges and JVM CPU windows are approximate. PSI `some` is the fraction of
  time at least some tasks stall, not CPU utilization, lost TPS or summed
  per-thread wait. See [Linux PSI documentation](https://docs.kernel.org/accounting/psi.html)
  and [cgroup hierarchy semantics](https://docs.kernel.org/admin-guide/cgroup-v2.html).

The experiment separates a clear **load-window effect** from observed
**resource contention and allocation sensitivity**. It cannot quantify a pure
hypervisor/noisy-neighbor penalty, isolate Raft quorum cost from extra JVMs,
or establish dedicated multi-machine capacity. Force latency remains UNKNOWN.
Some 20-second samples still rise or fluctuate across windows; this is not a
steady-state/soak result. No durability or consistency setting was relaxed.

## Verification and retained artifacts

- **48/48 cases VALID, 279,456 submitted = successful; zero failed,
  backpressured or UNKNOWN_OUTCOME requests.** All replicas reconciled; all
  240 owned JVMs exited normally and their run-specific directories were removed.
- Both raw ZIP digests were verified, then every receipt checksum, histogram,
  outcome, replica identity/counter, cleanup and derived process metric was
  revalidated offline. Recomputed diagnostic JSON exactly equals the uploaded
  report. Every case preserved the same correctness contract and Java/build
  source fingerprint `ffae6d20883eb11eea6ed8629215e8bd663eb5ce41bc8fc3dbe89870c1c19d14`,
  also identical to the original 94/38 TPS run.
- Hosted installed-distribution builds and **39 Python tests** passed on both
  gradient jobs. The final local suite passed **40 tests**, including the
  additional failure-report test; all three workflows passed Actionlint.
  Java unit/integration suites were not rerun for this Python/configuration work.
- The optional Linux sampler is a caller-driven Adapter with bounded output;
  it owns its file/deadline/count. Existing process Pipeline and evidence Policy
  are reused. No Java fields, protocol threads, API or persistence format changed.
  Scoped architecture/pattern review found no new cross-layer ownership.

| Artifact | Link | ZIP SHA-256 |
| --- | --- | --- |
| A raw | [download](https://github.com/smartscity/HyperRaft/actions/runs/40080295650/artifacts/12555890474) | `07fe046355463c8129cefad8ea0736df4bf65ed134921609957e41f6c7f4d65a` |
| B raw | [download](https://github.com/smartscity/HyperRaft/actions/runs/40080295650/artifacts/12555631177) | `9777dc9cea567ee5ff8b5775120fb0d703190796563a5f4431ad3ed298b3d081` |
| Automatic Markdown/HTML/JSON reports | [download](https://github.com/smartscity/HyperRaft/actions/runs/40080295650/artifacts/12555078992) | `ef00c5b57478d3962d5ddc7506221a0ffda991986178c44f10fb804af74a1553` |

GitHub artifacts have 90-day retention. Original ZIPs, extracted raw receipts
and reverified reports are additionally retained under the worktree's ignored
`benchmark-results/github-actions/40080295650/`. This directory is local evidence,
not a remote backup. The diagnostic JSON and this analysis are committed.
The gradient opt-in PR label was removed after execution; later documentation
updates only run the lightweight jobs. PR remains Draft; no merge was performed.
