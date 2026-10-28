# Benchmark methodology

## Scope and budget

Reuse `hyperraft-benchmark` and existing Quick/Nightly/Release workflows. The
2026-10-27 authorization covers one hosted Quick with at most ten minutes of
job execution: measure job 8 minutes, dependent report job 2 minutes; the Runner
step has a 5-minute bound. Queue/provisioning waits are controlled by GitHub and
cannot be guaranteed by job timeouts. PR correctness CI is separate and may take
longer. No automatic timed retry, expanded matrix or soak is authorized.
Quick uses 3 replicas in one JVM, one Group, 32 B Counter, 4 clients, inflight 8,
10 s warmup and 20 s measurement, once. It is smoke evidence only.

A later explicit follow-up authorized one additional instrumented Quick under
the same ten-minute bound. It completed in 3m 3s (run 40511174314), with complete
JFR stage correlation; the original uninstrumented Quick completed in 2m 22s
(run 40450313597). Both permissions have been consumed. The 2026-10-28 continuation
prioritizes code and correctness while dedicated hardware is not available;
it does not automatically authorize another timed run or the full suites.

The prepared [minimal suite](../../hyperraft-benchmark/config/baseline-minimal.json)
has 9 scenarios × 3 repetitions: 32 B/inflight 1, 128 B/inflight 1,
128 B/inflight 8/32/128, 4 KiB/inflight 32, 10 and 100 Groups, and 100 Groups
with 80% hot traffic. All use three replicas; fixed 30 s warmup/120 s measurement.
It requires 4,050 timed seconds (67.5 minutes) before startup/drain, with a
15,390-second serial timeout envelope. **NOT_RUN**: it exceeds this ten-minute
budget. Reducing it to one short sample would not satisfy the baseline contract.
500 Groups exceeds the current 100-Group harness cap and is NOT_IMPLEMENTED.

## Metrics and interpretation

| Metric | Boundary | Current coverage |
|---|---|---|
| CLIENT_E2E | before execute to successful completion; open loop starts at intended send time | measured by existing Runner |
| WRITE_COMMITTED | intended submit to required durable quorum commit | diagnostic report now emits inner CLIENT_EXECUTE start to Leader COMMIT_DURABLE observation; intended-send waiting and client-visible commit-only acknowledgement remain outside this boundary |
| WRITE_APPLIED | intended submit to Leader apply completion | diagnostic report now emits inner CLIENT_EXECUTE start to Leader APPLY_EXECUTE end; intended-send waiting remains outside this boundary; success waits for apply |

The [offline completion report](analysis/2026-10-28-completion-boundaries/README.md)
reuses the existing 11,812 traced requests. It includes mean/P50/P95/P99/P99.9/max
and complete correlation counts for each observed boundary. It is not a new
measurement, a separate commit-only RPC mode, or an intended-send latency claim.

Always publish submitted/succeeded/failed/backpressure/UNKNOWN_OUTCOME and
schedule misses beside latency. Histograms contain successful requests only.
TPS includes drain time. Failure, omitted scheduled work, leader changes and
replica disagreement invalidate steady-state results. Counter agreement is not
a general business-state-machine proof. Never subtract independent P99 values.
Report P50/P95/P99/P99.9 in µs, preserving raw nanoseconds and histogram bounds.
Medians/min/max are per metric over complete repetitions; not confidence intervals.
Closed-loop throughput is not automatically sustainable open-loop capacity.

Microbenchmarks, same-JVM end-to-end, Multi-Group, and independent-process/machine
runs are separate evidence classes. Existing process integration smoke does not
establish distributed benchmark capacity. JFR/agent runs are diagnostic and need
uninstrumented controls. The later authorized diagnostic retained JFR and an
actual same-request stage path; no matched uninstrumented overhead control was
run. See [diagnostic boundary definitions](DIAGNOSTICS.md); in particular State
may observe durable commit before the Dispatcher emits its completion marker.

## Reproducible entry points

Run from the immutable chosen checkout with Java 21:

```sh
export JAVA_HOME=/Users/liyunlong/.sdkman/candidates/java/21.0.12+1.1-tem
./gradlew -PincludeBenchmark=true :hyperraft-benchmark:test :hyperraft-benchmark:installDist --no-daemon --console=plain
python3 -B scripts/benchmark/benchmark.py plan --suite hyperraft-benchmark/config/baseline-minimal.json --output /tmp/hyperraft-baseline-plan/plan.json
```

Planning does not measure. For a single persisted case, use the existing direct
Gradle entry point (timed; only within authorized scope):

```sh
./gradlew -PincludeBenchmark=true :hyperraft-benchmark:benchmarkCase -PbenchmarkCaseFile=/absolute/case.properties -PbenchmarkOutput=/absolute/new-output -PbenchmarkData=/absolute/isolated-data
```

Full minimal-suite execution is deferred until a larger budget and dedicated
runner are supplied. Its existing scheduler command is:

```sh
python3 -B scripts/benchmark/benchmark.py run --suite hyperraft-benchmark/config/baseline-minimal.json --output /absolute/new-baseline --data-root /absolute/benchmark-data --dedicated --budget-seconds 15400
python3 -B scripts/benchmark/benchmark.py merge --inputs /absolute/new-baseline --output /absolute/baseline-report
```

Require physical hardware/environment/storage IDs and `BENCHMARK_RUNNER_CLASS=self-hosted-dedicated`.
Do not reuse outputs across sources or hide failures with automatic retries.
