# Minimal JRaft quick comparison acceptance

Status: **local implementation and paired smoke PASS**. The new Actions workflow
has not been pushed or executed remotely. Formal performance comparison remains
**NOT_COMPARABLE**; dedicated capacity, crash/restart, failover and soak are NOT RUN.

## Scope and ownership review

The [owning design](Benchmark-Platform.md#minimal-jraft-quick-comparison-2026-10-25)
limits this increment to one three-replica Counter write case per engine. Existing
Runner, histogram, accounting and evidence verification are reused. The shared
Counter value and codec retain identical business semantics. BenchmarkTarget and
BenchmarkWriteClient adapt native lifecycle, observations and writes; they are
benchmark-only ports, not production consensus APIs. BenchmarkEngine selects the
adapter using Strategy/Factory. The scheduler remains a sequential process pipeline.

JRaft replica/FSM/client objects own their respective native resources, Counter
state and bounded pending requests. Shared business RPC and callback workers use
ExecutorFactory/ManagedExecutor, four threads and a 256-entry queue per owned
handle; native JRaft protocol threads retain native shutdown. Success requires
Counter application; no retry is introduced, and ambiguous failures remain
UNKNOWN_OUTCOME. All three Counter values must agree. Cleanup joins native nodes
before deleting iteration storage. Production dependencies, APIs, wire protocols,
storage formats and Raft state ownership are unchanged. The adapter adds no
production metrics or per-Group framework pool. No additional lifecycle State or
Builder hierarchy is needed for this bounded topology.

SOFA JRaft is pinned to [1.4.1](https://github.com/sofastack/sofa-jraft/releases/tag/v1.4.1).
It retains Bolt TCP and RocksDB with `sync=true` and `syncMeta=true`, following the
[native durability configuration](https://www.sofastack.tech/en/projects/sofa-jraft/jraft-user-guide/).
HyperRaft retains Aeron UDP and its durable WAL. These are explicit implementation
differences, not identical network/storage paths. Native queue and election-round
metrics without an equivalent observation remain UNKNOWN. Leader identity and
term are checked for both engines. This smoke does not prove crash durability.

## Executed validation

Java 21.0.12.1, Gradle 8.14.5:

```sh
./gradlew -PincludeBenchmark=true :hyperraft-benchmark:clean :hyperraft-benchmark:test :hyperraft-benchmark:installDist --no-daemon --console=plain
python3 -B -m unittest discover -s scripts/benchmark -p 'test_*.py' -v
```

The final module clean build passed in 5m 24s: **27 Java tests, zero failures,
errors or skips** (22 existing tests and five JRaft tests). JRaft tests cover real
native RPC, apply-before-reply, all-replica agreement, shared Runner execution,
unknown diagnostics, shutdown completion and transport failure accounting. The
**22 Python tests passed**, covering raw integrity/accounting and paired-evidence
rejection for invalid samples, mismatched source/load/host and wrong engine identity.
The existing `ModuleGraphArchitectureTest` also passed (one test), verifying the
owning dependency map and acyclic production module boundaries. Archived receipts,
request counts and histogram percentiles were recomputed and reproduced the paired
report exactly. Actions syntax and local documentation links also passed validation. Full-repository
build and the complete ACTIVE_GATE inventory were not rerun for this benchmark-only
increment; prior CI counts are not claimed as current verification.

## Actual local measurement

```sh
python3 -B scripts/benchmark/compare_quick.py --output /private/tmp/hyperraft-jraft-quick-20261025 --data-root /private/tmp/hyperraft-jraft-data-20261025
```

Each engine ran once in a fresh JVM: three replicas, one Group, 32-byte Counter
payload, four submitter threads, eight total inflight writes, 10 seconds warmup and
20 seconds measurement. Both JVMs used `-Xms1g -Xmx1g`; HyperRaft ran first. Each
case had a 450-second process timeout and each engine a 900-second scheduling budget.
The host was macOS 26.5.1, Intel i7-9750H, 12 logical CPUs, 16 GiB RAM, APFS on
`/dev/disk1s1`. This was a shared developer machine, not an isolated runner.

| Engine | Successful writes | Success TPS | P50 ms | P99 ms | P99.9 ms |
| --- | ---: | ---: | ---: | ---: | ---: |
| HyperRaft | 169 | 8.340 | 947.913 | 1358.954 | 1442.841 |
| JRaft 1.4.1 | 882 | 43.765 | 186.647 | 244.318 | 264.241 |

Both cases were VALID with zero failed, backpressured or UNKNOWN_OUTCOME writes,
unchanged leader identity/term and converged replica counters. Owned data roots
were empty after process completion. Both source snapshots matched and the pair
was **SMOKE_VALID**. These observations have no speedup, capacity, regression or
SLA verdict: one fixed-order repetition and shared host CPU/storage are insufficient.
No cause for the observed latency difference has been established.

The measurement used baseline `e9343b0a23027d757d02d89d1fea55d6e59ac111` plus this
uncommitted implementation (`dirty=true`), tree SHA-256
`71a1eee37ab487744df02af3a7fffca165f907b865e610d33dffca0bb9b5a306`.
Evidence packaging and this acceptance record were added after measurement;
the final commit is not claimed as a clean-source rerun. Exact tested code hashes,
JUnit XML, source/config/environment receipts, raw histograms and process logs are
retained in the [evidence directory](../../hyperraft-benchmark/evidence/2026-10-25-jraft-quick/validation.json),
including the [paired report](../../hyperraft-benchmark/evidence/2026-10-25-jraft-quick/comparison.md)
and [raw archive](../../hyperraft-benchmark/evidence/2026-10-25-jraft-quick/paired-raw.zip).

## Actions delivery

[benchmark-compare.yml](../../.github/workflows/benchmark-compare.yml) adds a separate
manual workflow named `Benchmark HyperRaft vs JRaft quick`. Manual dispatch starts
the bounded timed pair directly, without an additional checkbox. The job verifies
the adapters, runs both cases on the same hosted runner, appends the report to the
run summary and retains raw evidence and JUnit XML for 90 days, including failures.
Push and remote execution remain separate from this local acceptance.
