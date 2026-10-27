# GitHub Actions acceptance — 2026-10-27

## Diagnostic follow-up: current code

Stage collection and bounded Multi-Group isolation/fault coverage are
IMPLEMENTED / LOCAL_VERIFIED. Java 21 clean build: 663 tests, including 186
integration, zero failures/errors/skips; final diagnostic-only rerun: four tests
PASS and 64/64 real fixed-write requests correlated. ACTIVE_GATE 131/131 and
ARCHITECTURE_GATE 22/22 PASS. Python policy/analysis: 29 tests PASS.

Initial source `c40abacafe0c5a8c7f2d881429e82e1beb623efd` ran remotely:
[Quick verify 40457983486](https://github.com/smartscity/HyperRaft/actions/runs/40457983486)
built successfully but rejected 62/64 correlation; the independent State / Commit
completion overlap was corrected in offline analysis (64/64).
[Build 40457983527](https://github.com/smartscity/HyperRaft/actions/runs/40457983527)
passed Maven, Gradle and snapshot rehearsal but failed release rehearsal's existing
concurrent Rebalance execution test with HTTP 500; original root cause UNKNOWN.
Current-code CI_VERIFIED is pending corrected validation. The one additional
authorized timed diagnostic is **NOT_RUN**. Historical runs below do not validate
this new collector. See [diagnostic implementation](../engineering/Benchmark-Diagnostics-Isolation-2026-10-27.md)
and [dedicated Runner remaining work](DEDICATED-RUNNER-REMAINING.md).

## Earlier Quick acceptance (f6ecd132 snapshot)


**IMPLEMENTED / LOCAL_VERIFIED / CI_VERIFIED / BENCHMARK_VERIFIED (Quick only)**.
**BASELINE_ESTABLISHED = NOT_RUN**. No formal multi-round performance conclusion.

[Draft PR #5](https://github.com/smartscity/HyperRaft/pull/5) uses test branch
`codex/benchmark-baseline-acceptance-20261027`. Tested head:
`f6ecd132c130118c6af38c0f47a9f38c36614871`. PR correctness jobs checked out GitHub's
merge commit `2cd4ecc98b3997fdc40271eb7a6b53283d56d89a`; GitHub compare returned
zero changed files against the tested head. The final follow-up only records
reports/evidence and does not claim a new code measurement. No merge/release occurred.

## Actual remote executions

Times are Asia/Singapore on 2026-10-27; log ranges exclude queueing.

| Workflow / job | Run and time | Actual outcome | Tests / failures |
|---|---|---|---|
| Benchmark quick / PR verify | [40448918531](https://github.com/smartscity/HyperRaft/actions/runs/40448918531), about 12:17:33–12:31:01; workflow 13m 36s | SUCCESS; Java 21 clean Gradle build 13m 21s | 655 Java tests, including 185 integration; 0 failures/errors/skips; 25 scheduler tests + 6 gate-parser tests |
| Build and publication checks | [40448918568](https://github.com/smartscity/HyperRaft/actions/runs/40448918568), about 12:17:33–12:27:49 | SUCCESS: Maven, Gradle, release and snapshot rehearsals | Maven and each rehearsal: 623 Java tests including 185 integration, 0 failures/errors/skips. Gradle job passes but emits no aggregate count; do not count inferred duplicates |
| Benchmark quick / timed dispatch | [40450313597](https://github.com/smartscity/HyperRaft/actions/runs/40450313597), about 12:32:42–12:35:04 | SUCCESS; **2m 22s total**, measure job 2m 7s, report job 7s | 25 scheduler tests; no repeated full Java suite in this dispatch; one VALID timed iteration |
| Benchmark nightly | no run | NOT_RUN: dedicated runner missing | N/A |
| Benchmark release | no run | NOT_RUN: dedicated runner missing | N/A |

PR ACTIVE_GATE **131/131 PASS**, ARCHITECTURE_GATE **22/22 PASS**;
MISSING_TEST **0**, MISCLASSIFIED **0**. Counts were recomputed from downloaded
JUnit XML and the generated gate report, not inferred from green check icons.
The timed dispatch intentionally skips verify because the separate PR verification
already passed. PR runs intentionally skip measurement; neither skip hides a test failure.

All actual jobs used `ubuntu-24.04` GitHub-hosted Azure runners. Setup logs identify
Ubuntu 24.04.5 and image `20261012.334.1`. Exact CPU/RAM of correctness-only jobs
were not captured (N/A); do not assign the timed job's hardware to other VMs.
The timed job actually reported **Intel Xeon Platinum 8573C, 2 logical CPUs,
8,322,932,736 bytes RAM, Linux 6.17.0-1022-azure, ext4 /dev/root**,
Temurin `21.0.12.1+1-LTS`, `-Xms1g -Xmx1g`, Gradle 8.14.5 and Aeron 1.51.0.
CPU/NUMA/kernel/filesystem text and installed JAR SHA-256 hashes are in its raw artifact.
Physical host/storage identity remains UNKNOWN, so this is not dedicated hardware.

## Timed workload and actual results

3 replicas in one JVM, one Group, native Aeron UDP loopback, 32-byte Counter,
4 clients, inflight 8, 2 state stripes; 10 s warmup, 20 s measurement, one sample.
Append batch entries 32, intentional wait 0 ns, physical observation disabled.
No fsync or consistency relaxation: majority durable commit and Leader apply
precede success. CPU and allocation refer to the combined client/server JVM.

| Success TPS | P50 µs | P95 µs | P99 µs | P99.9 µs | Max µs |
|---:|---:|---:|---:|---:|---:|
| 1011.993 | 7340.032 | 9371.648 | 13172.736 | 22675.456 | 849582.162 |

20,286 submitted and successful requests; 0 failure, backpressure, UNKNOWN_OUTCOME,
other failure or schedule miss. No election/leader-term change; Group progress
20,286 successful writes. Elapsed measurement including drain: 20.045583859 s.
Process CPU 36.713%; allocation 26,183,182 B/s; GC count 1, total/max GC pause 5 ms.
The maximum outlier is retained, not hidden by the lower percentiles. Force,
queue-wait, separate WRITE_COMMITTED and WRITE_APPLIED durations remain N/A.

## Artifacts and independent verification

| Artifact | GitHub link | SHA-256 |
|---|---|---|
| Verification XML/gates | [12710306724](https://github.com/smartscity/HyperRaft/actions/runs/40448918531/artifacts/12710306724) | `5acf5eb986bd1f3e82180545a4585c1432b381b4e336662e5b7b72e968aa03bc` |
| Quick raw | [12709792523](https://github.com/smartscity/HyperRaft/actions/runs/40450313597/artifacts/12709792523) | `49bcf05e71d80a0153f4e7c824fa20546c785bedb960972763263f8c3c0dadf1` |
| Quick report | [12710322383](https://github.com/smartscity/HyperRaft/actions/runs/40450313597/artifacts/12710322383) | `e6d5e931dc77d42be3b1a6ac91495364523215a5180eef84cdb8086261d271cc` |
| Release rehearsal | [12709644100](https://github.com/smartscity/HyperRaft/actions/runs/40448918568/artifacts/12709644100) | `3c8c9d1c345c8b97986864a3a15b750c273ec2b7dae96dfbc4f5c0dfa6a055e8` |
| Snapshot rehearsal | [12710351017](https://github.com/smartscity/HyperRaft/actions/runs/40448918568/artifacts/12710351017) | `a0d4b8ee72358599578fff12e7a657ff416bce0419db92f6c373f75221cd71be` |

Downloaded verification, release rehearsal and Quick ZIP hashes match GitHub.
All Quick receipt file hashes pass; offline summary reconstruction equals the
remote report exactly. Independently recomputed histogram ranks/sample counts,
TPS denominator, request accounting and clean build/source identity also pass.
[Validation receipt](evidence/2026-10-27/quick-validation.json),
[raw ZIP](evidence/2026-10-27/quick-raw.zip),
[report ZIP](evidence/2026-10-27/quick-report.zip),
[CI XML/gates ZIP](evidence/2026-10-27/ci-verification.zip),
[job logs](evidence/2026-10-27/actions-logs.zip), and
[all retained hashes](evidence/2026-10-27/sha256.json) are retained in Git.
Snapshot rehearsal is linked and its job log retained; its ZIP was not downloaded.

Quick raw/report upload steps run with `if: always()`, and CI exercises timeout
cleanup, malformed evidence, source drift and failure accounting. No workflow
failed in this acceptance, so remote failed-measurement artifact injection is
**NOT_RUN**, not a claimed observed failure recovery. Current success artifact
collection is VERIFIED. Job/runner loss can still prevent final upload.
GitHub emitted nonfatal Node 20 deprecation notices for artifact actions; no
failed job/root cause is present in these runs.

## Dedicated-environment blockers and remaining scope

The repository Runner settings page was directly read and reported **There are
no runners configured**. Nightly/Release require runner labels
`self-hosted, linux, x64, hyperraft-benchmark`, `BENCHMARK_LAB_ENABLED=true`,
`BENCHMARK_HARDWARE_ID`, `BENCHMARK_ENVIRONMENT_ID`, `BENCHMARK_STORAGE_ID`,
`BENCHMARK_DATA_ROOT`; variable configuration was not inspected. A pinned baseline
run/artifact attempt and full commit/tag are additionally needed for comparison.
No long lab workflow was queued. Formal baseline, JRaft ABBA, multi-machine and
500-Group measurement remain NOT_RUN/unsupported; see [methodology](METHODOLOGY.md).

## Local-only additional evidence

[Local raw archive](evidence/2026-10-27/local-evidence.zip): Java framework 32/32
PASS, Python policy 25/25 PASS, three independent concurrent-write tests PASS,
JFR/profile summaries and per-run thermal/load samples. SHA-256
`22753028d2d6775207a09b7794819d1955ad4b8d75262f0a829b0db94884704c`.
The historical timeout did not reproduce in three samples; its cause remains
NOT_VERIFIED. These tests and the prepared 27-iteration plan are not measurements.
