# Four-way account write comparison

Status: HOSTED_QUICK_OBSERVATION_COMPLETE; formal baseline NOT_ESTABLISHED.

The 2026-10-30 request authorizes four account write cases and explicitly selects
GitHub Actions execution: HyperRaft NORMAL / PRECOMPUTED and SOFA JRaft NORMAL /
PRECOMPUTED. A task branch push and bounded Actions execution support that request;
no merge, tag, release or deployment is included. Existing unrelated codec evidence
in the working tree remains outside this task.

## Contract and scope

Reuse the account model, codec, computation, histogram, environment recorder and
process scheduler. NORMAL submits each Request directly to native append/Task and
computes during committed apply on all replicas. PRECOMPUTED calculates ordered COW
changes before append and replicates one result Batch. It waits for the previous
dependent batch's application before preparing another. The existing account
COMMANDS mode is not NORMAL: it batches commands through PrecomputedLane.

All four use embedded server-side ingress, three actual replicas in one JVM, one
Group, 64 outstanding requests, identical alternating one-unit transfers and fresh
accounts/receipts for measurement. PRECOMPUTED admits up to 32 requests per result
entry; NORMAL keeps one request per entry while native storage batching remains
enabled. The change compares complete write strategies, including business batching,
not calculation placement alone. Client RPC latency is outside all four cases.
Success requires majority durable commit plus Leader application, never just local
append. Full replica state, receipt counts and calculation location are checked.

SOFA JRaft 1.4.1 uses native Bolt TCP/RocksDB with sync and syncMeta enabled;
HyperRaft uses Aeron and its durable segmented WAL. This reproduces the Phoenix
result-replication model, not its internal fork or complete production account system.
Receipt/outbox retention makes this example state-size dependent and bounded at
65,536 requests; reaching the bound invalidates a case rather than clearing state.

## Objects, ownership and patterns

| Owner | Responsibility / state | Pattern |
|---|---|---|
| AccountLoadTarget | Shared submit/poll/verify load contract | Adapter port, reused driver |
| HyperRaftAccountTarget | Fleet, native normal append receipts or existing PrecomputedLane | Adapter / composition |
| JraftAccountTarget | Three native nodes and selected account write lane | Adapter / factory |
| JraftAccountStateMachine | Decode committed bytes, own account state and complete applied results | Adapter |
| JraftAccountLane | Bounded pending requests and one preparation/append flight | Explicit State / Command |
| AccountComparisonCase | Warmup/measurement orchestration and workload evidence | Reused pipeline |
| account_comparison.py | Sequential JVM plan, deadline, integrity and report | Reused process lifecycle |

Existing Core/Runtime/Server classes acquire no state or responsibilities. No new
public production API, persistence format, wire format or executor is needed.
Existing factory/resource lifecycle is reused; no new generic event bus, Abstract
Factory, Composite, Observer or Chain is warranted. Business state remains solely
with each replica's account state machine. The caller drives benchmark lanes.

## Execution budget and invalidation

One hosted Quick dispatch: four cases followed by reverse order (two samples each),
each 5 s warmup and 10 s measurement. Total timed windows: 120 s. Serial case budget:
360 s including elections, drain and shutdown; Actions build/measurement job capped
at 8 minutes, report job at 2 minutes. No automatic rerun. Separate JVM/data roots
and fresh post-warmup fleets; raw logs, histograms, source/JAR fingerprints, environment
and exit status retained. Source drift, timeout, nonzero exit, zero successes,
business failure, receipt mismatch, wrong computation location or replica divergence
invalidates the comparison. Hosted samples do not establish a formal capacity baseline.

## Validation and review

Local Java 21 validation passed on 2026-10-30:

- `:hyperraft-benchmark:clean :hyperraft-benchmark:build :hyperraft-benchmark:installDist
  -PincludeBenchmark=true --offline --no-daemon --console=plain`: PASS in 6 m 15 s;
  56 tests, zero failures/errors/skips. This is a clean Benchmark-module build,
  not a new whole-repository clean build or full integration-suite run.
- New four-way actual three-replica tests: 8/8 PASS, including exact normal versus
  prepared entry counts, acknowledged history, calculation location, ordered
  overdraft rejection, explicit duplicate retry, overload and shutdown.
- Python Benchmark suite: 43/43 PASS, including incomplete/tampered/source-drift,
  wrong calculation location, false TPS and timed-out process evidence rejection.
- Workflow YAML and source whitespace checks PASS. Archived native build logs
  retain their original formatting, including Gradle's trailing whitespace.
- Architecture/design-pattern review PASS for this change: native adapters own
  their resources, business state remains application-owned, and the shared load
  driver/histogram are reused. No production Core/Runtime/Server changes or new
  executors. Existing unrelated worktree evidence is preserved.

Local evidence: [validation.json](../benchmark/evidence/2026-10-30-account-four-way/local/validation.json).
Global ACTIVE/ARCHITECTURE inventory gates: NOT_RUN for this benchmark-only change.

## Hosted execution and observations

[Benchmark quick #31](https://github.com/smartscity/HyperRaft/actions/runs/41081081446)
ran once on commit `8758df27fcf23af54a9de7a1ac0c6ae0b3cf4f1b` with
`run_benchmark=true`, `profile=account-comparison`, `diagnostics=false`.
The measure job passed in 5 m 58 s; report passed in 10 s. The 8-case process
matrix took 205.94 s, within its 360 s bound. No rerun occurred.

Remote actual-replica correctness: 8/8 PASS. All 8 timed samples passed business
history, replica agreement, calculation-location and request/entry accounting.
Both downloaded artifact digests matched GitHub metadata; local report-policy
revalidation of the raw artifact also passed.

Runner: AMD EPYC 7763, 2 available logical CPUs, 8,317,935,616 B RAM, Linux
7.0.0-1017-azure, ext4 `/dev/root`, Temurin Java 21.0.13+9-LTS. These are shared
hosted resources, not dedicated physical hosts. The three replicas share one JVM.

| Engine / mode | Median TPS | TPS range (2 samples) | Median sample P50 ms | Median sample P99 ms | Requests / entry |
|---|---:|---:|---:|---:|---:|
| HyperRaft NORMAL | 679.629 | 672.556–686.702 | 96.207 | 188.219 | 1 |
| HyperRaft PRECOMPUTED | 2892.004 | 2879.274–2904.734 | 20.906 | 36.569 | 32 |
| JRaft NORMAL | 847.787 | 827.306–868.268 | 63.701 | 180.355 | 1 |
| JRaft PRECOMPUTED | 4518.205 | 4477.929–4558.482 | 11.665 | 72.614 | 32 |

In these samples, prepared/normal median TPS ratios were 4.26 for HyperRaft and
5.33 for JRaft. These ratios include business batching and state-installation
amortization; they do not isolate precomputation cost. JRaft PRECOMPUTED had higher
throughput, while HyperRaft PRECOMPUTED had lower observed P99. Receipt/outbox copy
cost grows with history, so the faster timed cases also reached larger states.
Neither short-run tails nor these ratios establish a capacity SLA or root cause.

Evidence: [readable report](../benchmark/evidence/2026-10-30-account-four-way/remote/report/report.md),
[JSON summary](../benchmark/evidence/2026-10-30-account-four-way/remote/report/summary.json),
[invocation and artifact verification](../benchmark/evidence/2026-10-30-account-four-way/remote/invocation.json).
The `remote/raw` directory retains the original per-sample histograms, process
logs, environment, source/JAR fingerprints and remote JUnit report.
Formal dedicated/distributed comparison remains NOT_COMPARABLE; fault/soak
performance remains NOT_RUN. No main merge, release or deployment was performed.
