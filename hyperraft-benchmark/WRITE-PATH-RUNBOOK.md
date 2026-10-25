# Write-path verification commands

Use JDK 21. Run from the repository root after building the current checkout.
The 2026-10-25 handoff assigns timed execution and performance reports to the user;
the implementation agent runs correctness tests only after that handoff.

```sh
export JAVA_HOME="$HOME/.sdkman/candidates/java/21.0.12+1.1-tem" # This workstation; elsewhere use your installed JDK 21
./gradlew :hyperraft-benchmark:installDist -PincludeBenchmark=true --no-daemon --console=plain
export JAVA_OPTS='-Dbenchmark.observe=true'
RUN_ROOT="$(mktemp -d /tmp/hyperraft-write-check.XXXXXX)"
BENCH=hyperraft-benchmark/build/install/hyperraft-benchmark/bin/hyperraft-benchmark
echo "$RUN_ROOT"
```

Keep the checkout unchanged between engines. These commands start sequential,
independent JVMs with three durable replicas sharing one host and disk. They do
not establish physical multi-machine capacity. Neither engine disables sync;
both acknowledge after majority durability and Leader apply. The JRaft adapter
releases its four RPC workers after submission and sends the response asynchronously
after apply, so four workers no longer cap consensus concurrency at four.

## HyperRaft / JRaft Counter comparison

The default quick comparison uses one Group and 8 in-flight requests:

```sh
python3 scripts/benchmark/compare_quick.py \
  --output "$RUN_ROOT/compare-quick" --data-root "$RUN_ROOT/data-compare-quick"
```

For concurrency 1 / 8 / 32, three iterations per case, 10 s warmup and 30 s
measurement per iteration:

```sh
python3 scripts/benchmark/compare_quick.py \
  --suite hyperraft-benchmark/config/write-comparison.json \
  --output "$RUN_ROOT/compare" --data-root "$RUN_ROOT/data-compare" \
  --budget-seconds 1800
```

Read `compare/comparison.md` and `comparison.json`. Per-engine reports, environment,
source fingerprints, raw histograms, errors and process logs remain beneath the
same directory. Fixed engine order and a shared host limit causal claims; repeat
under controlled conditions before treating differences as stable. Invalid or
incomplete samples remain invalid, with no hidden retries. JRaft comparison
supports one Group; the separate HyperRaft suite below covers multiple Groups.

## Ordinary HyperRaft write path

```sh
python3 scripts/benchmark/benchmark.py run \
  --suite hyperraft-benchmark/config/write-batching.json \
  --output "$RUN_ROOT/commands" --data-root "$RUN_ROOT/data-commands" \
  --budget-seconds 1800
python3 scripts/benchmark/benchmark.py merge \
  --inputs "$RUN_ROOT/commands" --output "$RUN_ROOT/commands/report"
```

The six cases cover low load, concurrency, single/multiple Groups, an 80% hot Group
and overload. The overload case may correctly return a nonzero exit status; retain
its artifacts and still run `merge`. Read `commands/report/report.md`, `report.html`
and `summary.json`. Raw per-node `*-before.prom` / `*-after.prom` contain append
batch sizes, bytes, queue waiting, in-flight bytes and DATA/METADATA/DIRECTORY force
counts/time. Compare each node's own deltas; never divide cluster force totals by
one node's entry count. These snapshots include boundary/drain effects and are
not exact request-level attribution.

Batch sensitivity: repeat into new output/data directories with, for example,
`JAVA_OPTS='-Dbenchmark.observe=true -Dbenchmark.append.entries=8 -Dbenchmark.append.waitNanos=50000'`.
Supported entry limits are 1 through 32. Default is 32 and zero intentional wait;
it is a conservative bounded default, not a measured universal optimum.

## Matched account computation

```sh
"$BENCH" account COMMANDS "$RUN_ROOT/account-commands" "$RUN_ROOT/data-account-commands" 1 32 64 10 30
"$BENCH" account RESULTS  "$RUN_ROOT/account-results"  "$RUN_ROOT/data-account-results"  1 32 64 10 30
```

Each generated directory contains `account.json`, `environment.json` and node
metrics. Arguments after the paths are Groups, requests per business batch,
in-flight requests, warmup seconds and measurement seconds. Both use identical
account transfers and embedded business ingress. Timed JIT warmup uses a separate
fleet; measurement starts from identical initial accounts and empty receipts.
COMMANDS computes during apply
on every replica; RESULTS prepares an ordered COW batch and replicates results.
The artifacts distinguish business requests from Raft entries, preserve per-request
results, and verify replica agreement. Compare these two modes to each other,
not to the Counter RPC workload. Change Groups from 1 to 4 for independent lanes.
The example retains at most 65,536 receipts/events per Group; a capacity failure
invalidates that run. It has no production receipt-retention or external outbox
delivery adapter.

## Correctness only

```sh
./gradlew clean build :hyperraft-benchmark:installDist -PincludeBenchmark=true --no-daemon --console=plain
python3 -m unittest discover -s scripts/benchmark -p 'test_*.py'
```

`build` does not depend on `benchmarkQuick`, `benchmarkBaseline` or `benchmarkCase`.
The Benchmark module's tests exercise runner correctness and real replica behavior;
their timings are not performance reports. Optional JFR stage tracing and the
account contract are documented in [ACCOUNT-EXAMPLE.md](ACCOUNT-EXAMPLE.md).
