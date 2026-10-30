# COW account result replication example

The [four-way comparison](../docs/engineering/Benchmark-Account-Four-Way-2026-10-30.md)
adds HyperRaft and SOFA JRaft NORMAL/PRECOMPUTED cases. NORMAL is direct per-request
native append, not the legacy COMMANDS business-batch mode below. Run the Actions
`Benchmark quick` workflow with `run_benchmark=true`, `profile=account-comparison`
and `diagnostics=false`. Eight ordered samples share one runner, with source/JAR
fingerprints and raw JSON/Markdown reports. This is embedded server ingress through
native replication and apply; client RPC is excluded in all four cases.

For the complete build, Counter/JRaft comparison and ordinary-write commands, see
[WRITE-PATH-RUNBOOK.md](WRITE-PATH-RUNBOOK.md). Timed execution is user-owned at
the current handoff; no final-code performance claim is attached to these commands.

The `io.hyperraft.benchmark.account` package is a runnable application example in
the existing opt-in Benchmark module. It uses three actual HyperRaft servers,
Aeron peer traffic, independent durable files and the shared node-fleet fixture.
Account-specific state, codecs, versions, ledger and outbox stay outside Raft.

Build with JDK 21:

```sh
./gradlew :hyperraft-benchmark:installDist -PincludeBenchmark=true
```

Run identical account workloads, sequentially in separate JVMs:

```sh
hyperraft-benchmark/build/install/hyperraft-benchmark/bin/hyperraft-benchmark \
  account COMMANDS /tmp/accounts-commands /tmp/accounts-data-commands 1 32 64 5 10
hyperraft-benchmark/build/install/hyperraft-benchmark/bin/hyperraft-benchmark \
  account RESULTS /tmp/accounts-results /tmp/accounts-data-results 1 32 64 5 10
```

The final arguments are Groups, maximum business requests per log entry, total
in-flight requests, warmup seconds and measurement seconds. Both modes use the
same embedded business ingress, per-lane dependency barrier and business batch
size. COMMANDS executes the ordered requests during apply on every replica;
RESULTS computes a COW result batch before append and applies its results on each
replica. Warmup runs on a separate fleet so both measurements start from the same
initial accounts and empty receipt/outbox state. Reports count business requests
and Raft entries separately. These are
not directly comparable to the native client-RPC Counter benchmark.

`JAVA_OPTS='-Dbenchmark.observe=true'` enables node-scoped Prometheus snapshots
before/after measurement. Physical force counters distinguish data, metadata and
directory. `-Dbenchmark.append.entries=1|8|32` controls ordinary Runtime storage
batching; `-Dbenchmark.append.waitNanos=0|50000|250000` allows bounded experiments.
Defaults add zero intentional waiting. Do not infer a tuned universal optimum
from these local short measurements.

Enable Java Flight Recorder to inspect stage overlap:

```sh
JAVA_OPTS='-XX:StartFlightRecording=filename=/tmp/write-path.jfr,settings=profile,dumponexit=true' \
  hyperraft-benchmark/build/install/hyperraft-benchmark/bin/hyperraft-benchmark \
  account RESULTS /tmp/accounts-trace /tmp/accounts-trace-data 1 32 64 5 10
jfr print --json --events io.hyperraft.WriteStage /tmp/write-path.jfr
```

Use the existing Counter suite for old/new code comparisons:

```sh
python3 scripts/benchmark/benchmark.py run \
  --suite hyperraft-benchmark/config/write-batching.json \
  --output /tmp/write-batching-results --data-root /tmp/write-batching-data \
  --budget-seconds 1800
```

For a pre-change comparison, build commit `b49ff261c2872b31a2fcc60cdb34f810a4c6676f`
in an isolated checkout and pass its installed binary with `--executable`, keeping
the machine, JDK, disk, JVM flags and suite fixed. Retain the actual binary/source
identity independently of the scheduler's current checkout metadata.

The example retains per-request results and original intent for idempotency.
Timeout after selection can be `UNKNOWN_OUTCOME`; the application queries the
receipt or explicitly retries the same business ID. A reused ID with different
intent is a conflict. Each replica atomically installs one immutable state value
containing entity changes, receipts and outbox; snapshots capture that whole value.
The outbox stores durable intents but has no external delivery adapter in this
example. The bounded 65,536-receipt limit is explicit; a production retention
policy is application-specific.

The correctness suite covers ordered overdraft rejection, cross-account order,
duplicate/lost-response behavior, stalled apply timeout, snapshot/restart, and
Follower application without business recomputation:

```sh
./gradlew :hyperraft-benchmark:test --tests '*Account*Test' -PincludeBenchmark=true
```
