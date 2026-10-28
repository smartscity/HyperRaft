# GitHub Actions acceptance — 2026-10-27

2026-10-28 follow-up: [bounded Control timeout evidence](../engineering/Control-Timeout-Evidence-2026-10-28.md)
is locally verified. Source `5dd8830` [Quick correctness 40701438144](https://github.com/smartscity/HyperRaft/actions/runs/40701438144)
passed 669 tests / 190 integration / zero failures/errors/skips. Its
[Build workflow 40701438183](https://github.com/smartscity/HyperRaft/actions/runs/40701438183)
passed Gradle/release rehearsal but failed Maven and snapshot rehearsal at the
same existing legacy Rebalance HTTP rejection. This is not an all-green acceptance.
Live pre-timeout capture and a complete-body connection regression are being
verified in the follow-up. Production measurement still belongs to `0a2d232`;
no new timed Benchmark ran. Failed logs/XML and successful Quick XML are retained
in `evidence/2026-10-28-control-timeout/`.

## Diagnostic follow-up: final verified source

**IMPLEMENTED / LOCAL_VERIFIED / CI_VERIFIED / BENCHMARK_VERIFIED (one hosted
Quick diagnostic)**. **BASELINE_ESTABLISHED = false / NOT_RUN**.
The authorized additional diagnostic has finished; no automatic repeat was run.
[Draft PR #5](https://github.com/smartscity/HyperRaft/pull/5), branch
`codex/benchmark-baseline-acceptance-20261027`, tested and measured source
`0a2d232eda648287c1bfe500ba232209844aae32`. PR correctness checked merge SHA
`1664c3ba36375529839241fddf6c4b6c03e414f2`; GitHub compare found zero file
differences. Subsequent evidence-only commits are not new measurements.

Times below are UTC on 2026-10-27 (add eight hours for Singapore). All jobs used
GitHub-hosted `ubuntu-24.04` Azure VMs, two logical CPUs and approximately 8.32 GB
RAM. Exact per-job CPU/RAM, test totals and full start/end/status/step records are
retained in [hardware/tests](evidence/2026-10-27-diagnostic/job-hardware-tests.json)
and [workflow jobs](evidence/2026-10-27-diagnostic/workflow-jobs.json).

| Workflow / actual job | Run / time | Result and test evidence | CPU |
|---|---|---|---|
| Benchmark quick / PR verify | [40461393683](https://github.com/smartscity/HyperRaft/actions/runs/40461393683), 06:29:29–06:42:50 | SUCCESS: clean Gradle, **665 Java tests**, including **186 integration**, 0 failures/errors/skips; real fixed-write correlation 64/64 | AMD EPYC 9V74 |
| Build and publication checks / Maven | [40461393788](https://github.com/smartscity/HyperRaft/actions/runs/40461393788), 06:29:23–06:38:29 | SUCCESS: 629 tests, 0 failures/errors/skips | AMD EPYC 7763 |
| Same / Gradle | same run, 06:29:23–06:38:40 | SUCCESS; no aggregate count emitted by this job, not inferred | AMD EPYC 7763 |
| Same / snapshot rehearsal | same run, 06:29:23–06:39:48 | SUCCESS: 629 tests, 0 failures/errors/skips | AMD EPYC 9V74 |
| Same / release rehearsal, attempt 1 | same run, 06:29:22–06:39:30 | FAILURE: 629 tests, 0 assertion failures, 1 error (HTTP timeout); retained below | AMD EPYC 7763 |
| Same / release rehearsal, attempt 2 | [job 122212405400](https://github.com/smartscity/HyperRaft/actions/runs/40461393788/job/122212405400), 13:19:03–13:29:30 | SUCCESS: 629 tests including 186 integration, 0 failures/errors/skips; latest workflow conclusion SUCCESS | AMD EPYC 9V74 |
| Benchmark quick / timed dispatch | [40511174314](https://github.com/smartscity/HyperRaft/actions/runs/40511174314), measure 13:20:34–13:23:16, report 13:23:18–13:23:29 | SUCCESS, **3m 3s total**, one VALID measurement; 30 Python checks, 0 failures; no repeated full Java suite | AMD EPYC 7763 (measure); report CPU not captured |
| Benchmark nightly | no execution | NOT_RUN: dedicated Runner missing | N/A |
| Benchmark release | no execution | NOT_RUN: dedicated Runner missing | N/A |

Only the failed release job was rerun. Attempt 2 carries the other successful
jobs forward; they were not executed again. ACTIVE_GATE **131/131 PASS**,
ARCHITECTURE_GATE **22/22 PASS**, MISSING_TEST **0**, MISCLASSIFIED **0**.
Counts were independently recomputed from downloaded XML; Maven excludes the
36 Benchmark-module tests. [CI validation](evidence/2026-10-27-diagnostic/ci-validation.json).
PR checks skip timing; timed dispatch skips PR verification intentionally.

### Actual timed configuration and results

Quick CLOSED: 3 replicas in one JVM, native Aeron UDP loopback, **1 Group, 32 B
Counter, 4 submitters sharing one Client, 8 total inflight**, 2 State stripes,
batch cap 32 / intentional wait 0 ns, **10 s warmup + 20 s measurement**.
Diagnostics and physical observation enabled. No durability or apply-before-success
relaxation. Runner: AMD EPYC 7763, 2 logical CPUs, **8,323,969,024 B RAM**,
Linux 6.17.0-1022-azure, ext4 `/dev/root`, Temurin 21.0.12.1+1-LTS, 1 GiB heap,
Gradle 8.14.5, Aeron 1.51.0. Physical host/storage identity remains UNKNOWN.

| Success TPS | P50 ms | P95 ms | P99 ms | P99.9 ms | Exact Max ms |
|---:|---:|---:|---:|---:|---:|
| **590.026** | 12.451840 | 20.578304 | 31.981568 | 55.312384 | **83.699315** |

11,812 successes; zero failures, backpressure, UNKNOWN_OUTCOME, schedule misses,
elections or term changes. TPS denominator **20.019466128 s**, including drain.
Process CPU 89.680% of two available CPUs; measured-window GC count/time zero.
JFR contains two GC pauses before the first measured request; neither overlaps
the slowest request. Trace coverage **11,812/11,812 COMPLETE**, 455,060 exported
events, no truncation. All 15 receipt file hashes, histograms, request accounting,
clean source/JAR identity and serial same-request arithmetic were checked.
[Validation receipt](evidence/2026-10-27-diagnostic/diagnostic-validation.json).

The trace's inner CLIENT_EXECUTE boundary gives mean 13.341053 ms / maximum
83.692021 ms; it is distinct from the outer benchmark timer. The largest mean
serial interval is local durability to quorum processing, **6.353154 ms (47.62%)**;
the slowest request spends **75.631175 ms** there. See the measured
[path and slow-request analysis](BOTTLENECKS.md) and
[complete stage table](analysis/2026-10-27-diagnostic/diagnostic-analysis.md).
Historical 849.582162 ms: **NOT_REPRODUCED / NOT_ATTRIBUTABLE**. Changed CPU and
instrumentation make the previous 1011.993 TPS sample **NOT_COMPARABLE** with
this 590.026 TPS diagnostic; neither a regression nor tracing overhead is quantified.

### Retained artifacts and actual failure evidence

| Artifact | GitHub URL | Verified SHA-256 |
|---|---|---|
| Final PR XML/gates | [12715108081](https://github.com/smartscity/HyperRaft/actions/runs/40461393683/artifacts/12715108081) | `ce08567514980df38f84bc58d140d7067bf938d15c57a36970491ff5cf1db4dc` |
| Timed raw JFR / spans / histogram / environment | [12736644136](https://github.com/smartscity/HyperRaft/actions/runs/40511174314/artifacts/12736644136) | `b69fa607b9eceb683488a64bdb049b644c4b43986ff2b70304cc00ec4d3768d8` |
| Timed report / stage diagram | [12737930834](https://github.com/smartscity/HyperRaft/actions/runs/40511174314/artifacts/12737930834) | `ea1c866c8c9457c973a9cd1096b48dfba7c1d18d06b1e7d5346b5b593f723636` |
| Final snapshot rehearsal | [12714298776](https://github.com/smartscity/HyperRaft/actions/runs/40461393788/artifacts/12714298776) | `b4a8b214808b2f59873c0e501b789ddca53cb300feddc30788fa690b3c6f84bd` |
| Final release retry | [12737583150](https://github.com/smartscity/HyperRaft/actions/runs/40461393788/artifacts/12737583150) | `e93a18c69c538177178e465d64409c3046cb3ffb0d3568d684df026c3ca4549c` |
| Earlier failed snapshot with child stack | [12714033823](https://github.com/smartscity/HyperRaft/actions/runs/40460035563/artifacts/12714033823) | `d1933a9320dd42c324b922ca0300c6a3e3f1fc51d968ed063fdffbe8a0f622fe` |

All six ZIP hashes above were checked against downloaded bytes. Original raw,
report, XML, failed-job logs and release retry are retained under
`evidence/2026-10-27-diagnostic/`; [SHA manifest](evidence/2026-10-27-diagnostic/sha256.json),
[18 job logs](evidence/2026-10-27-diagnostic/actions-logs.zip), and
[actual success screenshot](evidence/2026-10-27-diagnostic/actions-success.png).
The first release timeout artifact [12714193944](https://github.com/smartscity/HyperRaft/actions/runs/40461393788/artifacts/12714193944)
is linked; its ZIP was not downloaded, but its job failure log is retained.

| Earlier source / run | Actual result | Finding / handling |
|---|---|---|
| `c40abacafe0c5a8c7f2d881429e82e1beb623efd`, [Quick 40457983486](https://github.com/smartscity/HyperRaft/actions/runs/40457983486) | FAILED after 663 Java tests passed | Correlation 62/64: State read may precede Dispatcher COMMITTED. Fixed offline serial/parallel accounting; original evidence retained |
| same, [Build 40457983527](https://github.com/smartscity/HyperRaft/actions/runs/40457983527) | Maven/Gradle/snapshot PASS; release FAIL (627 tests, 1 failure) | Existing concurrent Rebalance HTTP 500; original child root UNKNOWN |
| `fc2864f3a3826dd8340cadf50cb6dda3408c0b79`, [Quick 40460035387](https://github.com/smartscity/HyperRaft/actions/runs/40460035387) | CANCELLED by newer push after verification steps passed; 663 tests, 0 failures/errors/skips, correlation 64/64 | Not called a successful workflow; downloaded XML retained |
| same, [Build 40460035563](https://github.com/smartscity/HyperRaft/actions/runs/40460035563) | Maven/snapshot FAIL (each 627 tests, 1 failure); Gradle/release PASS | Child stack identifies read-only Rebalance observation `GovernedRpcFailure`; exact historical status/reason absent. Narrow typed quorum-contention handling added and tested |
| `0a2d232`, release attempt 1 above | 1 error, then retry PASS | Different failure: 35 s legacy-drain HTTP timeout before concurrent execute. Route should immediately reject; root **UNKNOWN**, intermittency **not claimed fixed** |

Failed CI artifacts demonstrably retain original XML and child stacks. Timed
diagnostic failure injection remains **NOT_RUN**; successful raw/report retention
is verified and `if: always()` preserves failure paths when the runner remains alive.
No claim is made that artifacts survive loss of the VM itself.

### Completion boundary

Stage diagnostics, 10/100-Group fairness, same/different stripe blocking, shared
storage-worker slow/failure isolation, group-scoped partition/old-term conflict/
durable restart tests are IMPLEMENTED / CI_VERIFIED. These are bounded correctness
tests, not measured multi-Group capacity or physical disk fault acceptance.
Local clean source `c40abac` passed 663 tests; final local correction passed 113
Control + 2 process tests. Final full 665-test proof is remote. Local archives
remain separate, and fixed-operation correlation is never treated as a benchmark.

Existing Nightly/Release were inspected and reused as the intended lab paths;
neither was executed. Dedicated Runner inventory showed none configured.
Formal multi-round baseline, JRaft ABBA, sustained multi-Group capacity,
multi-machine fault measurement and soak remain **NOT_RUN**; precise conditions
are in [dedicated Runner remaining work](DEDICATED-RUNNER-REMAINING.md).
There has been no merge, tag, service release or deployment.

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
