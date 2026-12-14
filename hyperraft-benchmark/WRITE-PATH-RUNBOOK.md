# Write-path verification commands

Use JDK 21 and run from the repository root. Set `JAVA_HOME` to your JDK 21
installation. Timed execution requires separate authorization.

```sh
./gradlew :hyperraft-benchmark:installDist -PincludeBenchmark=true --no-daemon --console=plain
export JAVA_OPTS='-Dbenchmark.observe=true'
RUN_ROOT="$(mktemp -d /tmp/hyperraft-write-check.XXXXXX)"
BENCH=hyperraft-benchmark/build/install/hyperraft-benchmark/bin/hyperraft-benchmark
echo "$RUN_ROOT"
```

Keep the checkout unchanged between engines. Both engines acknowledge after
majority durability and Leader Apply. These local runs share one host and
disk, so multi-machine capacity remains unverified.

## Normal account writes across engines

Use a clean checkout and the setup above. This fixed-work check verifies
the embedded account path on HyperRaft and JRaft 1.4.1 with 128 requests
per engine. It starts a separate JVM per engine with three replicas and
one Group. The comparison excludes client RPC latency.

```sh
python3 -B scripts/benchmark/normal_five_changes.py compatibility --effective-pair \
  --output "$RUN_ROOT/compatibility" --data-root "$RUN_ROOT/compatibility-data"
```

Check `nativeSettings.replicationPolicy` in the generated `account.json`
files. HyperRaft's configured 2 and JRaft's configured 1 both permit two
data batches in flight per peer. The adapter records actual occupancy as
`NOT_MEASURED_IN_CASE`. See the [comparison guide](../docs/benchmark/JRAFT-COMPARISON.md)
for the workload boundaries and the [write-path verification record](../docs/engineering/Write-Path-Correctness-2026-12-13.md)
for the separate `run --effective-pair` and `validate --effective-pair` commands.

## HyperRaft / JRaft Counter comparison

The default quick comparison uses one Group and 8 in-flight requests.
The JRaft adapter releases its four RPC workers after submission and sends
the response asynchronously after Apply.

```sh
python3 scripts/benchmark/compare_quick.py \
  --output "$RUN_ROOT/compare-quick" --data-root "$RUN_ROOT/data-compare-quick"
```

For concurrency 1 / 8 / 32, three iterations per case, 10 s warmup and 30 s
measurement per iteration, use the following suite.

```sh
python3 scripts/benchmark/compare_quick.py \
  --suite hyperraft-benchmark/config/write-comparison.json \
  --output "$RUN_ROOT/compare" --data-root "$RUN_ROOT/data-compare" \
  --budget-seconds 1800
```

Read `compare/comparison.md` and `comparison.json`. Per-engine reports, environment,
source fingerprints, raw histograms, errors and process logs remain beneath the
same directory. Fixed engine order and a shared host limit causal claims.
Invalid or incomplete samples remain invalid, with no hidden retries.
Both Counter suites above use one Group. The [Multi-Group JRaft adapter](../docs/engineering/Benchmark-Multi-Group-Adapter-2026-10-29.md)
also supports persisted cases with three or five replicas and a shared
client in-flight budget.

## Ordinary HyperRaft write path

The separate [short write experiments](../docs/engineering/Apply-Read-2026-12-14.md)
support up to 256 outstanding intentions, including the 128 and 256
checks. This limit applies to the fixed-work driver. The optional
`benchmark.stage.inflight` property controls fixed-request diagnostics
and defaults to 64. Timed stage mode retains 64. A driver refill that
could otherwise exhaust the adapter's 256 pending slots polls the same
target once more after observing terminal callbacks. This applies equally
to both engines and leaves all original pending limits intact.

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
