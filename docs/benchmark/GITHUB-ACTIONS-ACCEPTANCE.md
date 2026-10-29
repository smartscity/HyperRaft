# GitHub Actions acceptance

## Multi-Group code and correctness follow-up — 2026-10-29

The [shared-listener JRaft / 500-Group increment](../engineering/Benchmark-Multi-Group-Adapter-2026-10-29.md)
is **IMPLEMENTED / LOCAL_VERIFIED / CI_VERIFIED** for source
`b1c5600a1681b11c03b574016f3b59950195bea0`. The tested PR merge
`63f1c381f5157c7bdf608bdceaee79e7dda4309d` has zero file differences
([comparison receipt](evidence/2026-10-29-multi-group/remote/tested-merge.json)).
The older CI evidence below is not reused as verification of the new code.
Local Java 21 clean build completed in 22m 21s with all 97 tasks executed:
**701 tests / 198 integration / 0 failures, errors or skips**, including 45
Benchmark-framework tests. ACTIVE_GATE 131/131 and ARCHITECTURE_GATE 22/22 pass,
MISSING_TEST=0, MISCLASSIFIED=0. Python scheduler/report checks 33/33 and gate
parser checks 6/6 pass. [Local receipt and source fingerprints](evidence/2026-10-29-multi-group/local/receipt.json)
retain exact suite counts; adjacent logs and changed-suite XML retain raw evidence.

No timed Benchmark was run. New native multi-Group tests use fixed operations;
500-Group coverage exercises the real shared Apply owner with durable logs,
not 500 complete servers or a timed throughput run. TPS and percentiles are N/A;
BASELINE_ESTABLISHED=false. Dedicated Nightly/Release, distributed adapter work,
component measurement and formal fixed-hardware comparison remain outstanding.

### Actual remote verification of this increment

Both workflows succeeded on attempt 1, event `pull_request`, starting
2026-10-29 13:43:36 UTC. GitHub shows **13m 44s** for Benchmark quick and
**10m 57s** for Build and publication checks. These are correctness builds,
not timed Benchmark execution; Quick measure/report were skipped. The ten-minute
limit applies to the authorized timed diagnostic, not these full test builds.

All jobs used GitHub-hosted Ubuntu 24.04, **2 logical CPUs**, and an ext4 root
filesystem of 75,085,112 KiB. CPU model strings describe the host family, not
allocated core counts. Physical host/disk identity is UNKNOWN. Log intervals
below are the first/last raw timestamps, not fabricated API completion timestamps.
The connector became unavailable; final status and downloads were verified in
GitHub's UI. Original log ZIPs, all five report ZIPs and per-suite counts are
retained alongside the [job receipt](evidence/2026-10-29-multi-group/remote/jobs.json).

| Workflow / job | Run / job | Raw log interval UTC (2026-10-29) | Result | CPU / RAM bytes |
|---|---|---|---|---|
| Benchmark quick / verify | [40884577431 / 123484747030](https://github.com/smartscity/HyperRaft/actions/runs/40884577431/job/123484747030) | 13:43:41–13:57:18 | SUCCESS; 701 tests / 198 integration / 0 failures, errors, skips | AMD EPYC 9V45 96-Core Processor; 8,317,935,616 B |
| Build and publication checks / maven | [40884577598 / 123484747564](https://github.com/smartscity/HyperRaft/actions/runs/40884577598/job/123484747564) | 13:43:41–13:53:20 | SUCCESS; 656 tests / 198 integration / 0 failures, errors, skips | Intel(R) Xeon(R) Platinum 8370C CPU @ 2.80GHz; 8,316,899,328 B |
| Build and publication checks / release-rehearsal (release) | [40884577598 / 123484747824](https://github.com/smartscity/HyperRaft/actions/runs/40884577598/job/123484747824) | 13:43:40–13:53:58 | SUCCESS; 656 tests / 198 integration / 0 failures, errors, skips | Intel(R) Xeon(R) Platinum 8370C CPU @ 2.80GHz; 8,316,899,328 B |
| Build and publication checks / release-rehearsal (snapshot) | [40884577598 / 123484747575](https://github.com/smartscity/HyperRaft/actions/runs/40884577598/job/123484747575) | 13:43:40–13:54:31 | SUCCESS; 656 tests / 198 integration / 0 failures, errors, skips | AMD EPYC 9V45 96-Core Processor; 8,317,935,616 B |
| Build and publication checks / gradle | [40884577598 / 123484746832](https://github.com/smartscity/HyperRaft/actions/runs/40884577598/job/123484746832) | 13:43:40–13:54:05 | SUCCESS; 656 tests / 198 integration / 0 failures, errors, skips | INTEL(R) XEON(R) PLATINUM 8573C; 8,316,899,328 B |

Quick's actual gate artifact confirms **ACTIVE_GATE 131/131**, **ARCHITECTURE_GATE
22/22**, MISSING_TEST=0 and MISCLASSIFIED=0. Its logs also confirm Python 33/33
and gate-parser 6/6. Build jobs exclude the 45 Benchmark framework tests; counts
are per job and must not be summed as unique tests. Snapshot/release jobs are
**offline signed rehearsals**, not publishing or deployment.

All five artifacts were downloaded, CRC checked and SHA-256 matched against
GitHub's displayed digest. Original XML independently supplies the above totals.
[Artifact manifest and every suite count](evidence/2026-10-29-multi-group/remote/artifacts.json):

- [benchmark-verification-1 / 12903145807](https://github.com/smartscity/HyperRaft/actions/runs/40884577431/artifacts/12903145807), `sha256:1016b87f874e3f2962c2b9d395d2135988c579c2a33b0c0badab899c0968ec07`.
- [gradle-correctness-40884577598-1 / 12901654504](https://github.com/smartscity/HyperRaft/actions/runs/40884577598/artifacts/12901654504), `sha256:c2874b2925945532314b197129bdf624f94f3652d9e4a23fb7473fd3985c56a0`.
- [maven-correctness-40884577598-1 / 12903155622](https://github.com/smartscity/HyperRaft/actions/runs/40884577598/artifacts/12903155622), `sha256:2586bfae7882714d905d4bbdb1acf953cd7330227fd597c5a596c7764d482aa2`.
- [signed-release-rehearsal-40884577598-1 / 12902028324](https://github.com/smartscity/HyperRaft/actions/runs/40884577598/artifacts/12902028324), `sha256:59bfac5e2ea3c0b8ed13b2173f47ff12a8f33a6f925f44b197267b67ce5f3834`.
- [signed-snapshot-rehearsal-40884577598-1 / 12901933914](https://github.com/smartscity/HyperRaft/actions/runs/40884577598/artifacts/12901933914), `sha256:7dd636774f8ecd5aa809186fe2f03b40a6d2bc4a6df186af029126c2aa784272`.

No remote job failed for this source. The earlier local native startup failure
and correction remain in the local evidence directory; historical remote
failures remain below. The successful workflows retained raw evidence through
existing always-run upload steps. The Node 20 action-runtime deprecation warning
in the raw logs does not indicate a test failure.

For this source: Benchmark mode, payload, Groups, concurrency, TPS, P50/P95/P99/
P99.9 are **N/A / NOT_RUN**. The historical diagnostic remains valid only for its
own source; neither CI success nor fixed-operation native tests establish a new
measured baseline. Existing Nightly/Release remain **NOT_RUN**.

## Historical code and correctness follow-up — 2026-10-28

The user confirmed no dedicated environment is ready and prioritized code and
correctness. No additional timed Benchmark was dispatched. Production measurement
still belongs to source `0a2d232`. This continuation adds test diagnostics, offline
completion reporting, and a compatible Control HTTP body-lifecycle correction.
Raft data/write semantics are unchanged. Current verification source is
`8a5fce18fa4650b2dd6581680ae2b09e0360ddf9`; final remote verification passed.
The HTTP adapter, Rebalance completion/admission owners and Leadership view
snapshot have compatible correctness fixes; no measured source is renamed.


### Latest corrected-source remote acceptance

**IMPLEMENTED / LOCAL_VERIFIED / CI_VERIFIED** for source
`8a5fce18fa4650b2dd6581680ae2b09e0360ddf9`. GitHub PR merge SHA
`801b7c15e5378b84eaf92243ce7618d24b1b84df` has zero file differences from the
source ([compare receipt](evidence/2026-10-28-control-timeout/tested-merge.json)).
Both workflows completed on their first attempt for this source. All times below
are UTC on 2026-10-28. Runners are GitHub-hosted Ubuntu 24.04; physical host/disk
identity remains UNKNOWN. Signed rehearsals build disposable offline bundles and
do not publish a release.

| Workflow / job | Run / job evidence | Start–finish UTC | Actual correctness result | Runner hardware |
|---|---|---|---|---|
| Benchmark quick / verify | [40726327428 / 122950482265](https://github.com/smartscity/HyperRaft/actions/runs/40726327428/job/122950482265) | 16:28:42–16:43:29 | SUCCESS; 692 tests / 198 integration; 0 failures/errors/skips | AMD EPYC 9V74 80-Core Processor; 2 logical CPUs; 8,317,935,616 B RAM |
| Build and publication checks / release-rehearsal (release) | [40726328238 / 122950486541](https://github.com/smartscity/HyperRaft/actions/runs/40726328238/job/122950486541) | 16:28:41–16:39:16 | SUCCESS; 656 tests / 198 integration; 0 failures/errors/skips | Intel(R) Xeon(R) 6973P-C; 2 logical CPUs; 8,316,899,328 B RAM |
| Build and publication checks / maven | [40726328238 / 122950486885](https://github.com/smartscity/HyperRaft/actions/runs/40726328238/job/122950486885) | 16:28:42–16:38:37 | SUCCESS; 656 tests / 198 integration; 0 failures/errors/skips | AMD EPYC 7763 64-Core Processor; 2 logical CPUs; 8,317,935,616 B RAM |
| Build and publication checks / gradle | [40726328238 / 122950487067](https://github.com/smartscity/HyperRaft/actions/runs/40726328238/job/122950487067) | 16:28:42–16:38:53 | SUCCESS; 656 tests / 198 integration; 0 failures/errors/skips | AMD EPYC 7763 64-Core Processor; 2 logical CPUs; 8,323,960,832 B RAM |
| Build and publication checks / release-rehearsal (snapshot) | [40726328238 / 122950487078](https://github.com/smartscity/HyperRaft/actions/runs/40726328238/job/122950487078) | 16:28:42–16:39:45 | SUCCESS; 656 tests / 198 integration; 0 failures/errors/skips | Intel(R) Xeon(R) Platinum 8370C CPU @ 2.80GHz; 2 logical CPUs; 8,316,899,328 B RAM |

Quick's archived XML and gate report verify **131/131 ACTIVE_GATE**, **22/22
ARCHITECTURE_GATE**, MISSING_TEST=0 and MISCLASSIFIED=0. The 32 Benchmark Python
checks and six gate-parser checks also pass. Maven/non-benchmark Gradle exclude
the 36 Benchmark-module correctness tests. Counts are per job, not summed across
duplicate build executions. Full local targeted verification before this push:
128 Control + four real integration cases, zero failures/errors/skips, 2m 5s.

Actual final report artifacts (downloaded and SHA-256 verified):

- [benchmark-verification-1 / 12833427531](https://github.com/smartscity/HyperRaft/actions/runs/40726327428/artifacts/12833427531), `sha256:440b6b9ea4d560aac82af242058d97c9b199bd4a29d009eca4547c64d1ff1a21`.
- [signed-release-rehearsal-40726328238-1 / 12834296053](https://github.com/smartscity/HyperRaft/actions/runs/40726328238/artifacts/12834296053), `sha256:e13234df16f91a5916e25c99da1300c87f970fcd7cc5af8c6e90bb102764acc0`.
- [gradle-correctness-40726328238-1 / 12834255702](https://github.com/smartscity/HyperRaft/actions/runs/40726328238/artifacts/12834255702), `sha256:5c0ad3da9dd7dcd6456ffa5a355e3b00bda54d11a949d5cef64a737000cd1554`.
- [maven-correctness-40726328238-1 / 12833981495](https://github.com/smartscity/HyperRaft/actions/runs/40726328238/artifacts/12833981495), `sha256:9686fd12a3ebcbc2f9de481ee50b02d20affde80498dbf8c9b48db7ae6402223`.
- [signed-snapshot-rehearsal-40726328238-1 / 12832364327](https://github.com/smartscity/HyperRaft/actions/runs/40726328238/artifacts/12832364327), `sha256:45117dde6bd871cf8e7d355c707e0ee007280e5ac18e729831f4f9d7be224678`.

For these two correctness workflows, Benchmark configuration, TPS and latency
percentiles are **N/A / NOT_RUN**; the measure/report jobs were skipped. No timed
Benchmark ran for this corrected source. The historical hosted diagnostic below
remains BENCHMARK_VERIFIED only for `0a2d232`; **BASELINE_ESTABLISHED=false**.
Historical failures remain retained below. The specific old recovery/TIMEOUT_NOW
assertions and 849 ms write outlier are not retrospectively explained by these fixes.

### Intermediate verification and failure history

| Source | Actual Quick correctness | Actual Build / publication checks | Evidence boundary |
|---|---|---|---|
| `5dd883078d016028a9c098f6608caf1b31d52101` | [40701438144](https://github.com/smartscity/HyperRaft/actions/runs/40701438144): SUCCESS, 669 tests / 190 integration, zero failures/errors/skips | [40701438183](https://github.com/smartscity/HyperRaft/actions/runs/40701438183): FAILURE; Gradle/release PASS, Maven/snapshot each 633 tests / 190 integration / 1 error | Existing legacy Rebalance rejection timed out in both failed jobs; failures retained, no same-source retry |
| `ded19e1e93ede792dc1145169607f085fc3b02b9` | [40706040149](https://github.com/smartscity/HyperRaft/actions/runs/40706040149): SUCCESS, 670 tests / 191 integration, zero failures/errors/skips | [40706040036](https://github.com/smartscity/HyperRaft/actions/runs/40706040036): SUCCESS, all four jobs; Maven and each rehearsal 634 tests / 191 integration, zero failures/errors/skips | Complete-body rejection regression and live pre-cancellation capture; timeout NOT_REPRODUCED, root UNKNOWN |

The intermediate Quick XML confirms ACTIVE_GATE 131/131 and ARCHITECTURE_GATE
22/22 PASS, MISSING_TEST=0 and MISCLASSIFIED=0. Earlier Gradle-only jobs lacked archived XML and aggregate logs; no
count was inferred. Latest Gradle totals are recomputed from its retained XML. Maven excludes the 36
Benchmark-module tests. These totals are independently checked against XML or
per-class job logs. Each source's actual timestamps, completion status, runner
identity/labels and steps are in [workflow records](evidence/2026-10-28-control-timeout/workflow-jobs.json);
per-job CPU/RAM and test counts are in [hardware and tests](evidence/2026-10-28-control-timeout/job-hardware-tests.json).
All executed jobs use GitHub-hosted Ubuntu 24.04, two logical CPUs and about
8.32 GB RAM; physical host/disk identity is UNKNOWN. Do not reuse one job's CPU
model for another runner.

Source `5ffc2abb1965e87b4cad84a9d6eb07f025af4ab6` passed
[Quick 40708526658](https://github.com/smartscity/HyperRaft/actions/runs/40708526658):
670 Java tests / 191 integration / zero failures/errors/skips; 32 Python checks
and all 153 gates. Its [Build 40708526574](https://github.com/smartscity/HyperRaft/actions/runs/40708526574)
passed Maven/Gradle but failed both rehearsals. Snapshot: 634 tests, one HTTP
error in the blocking half of the new complete-body rejection regression.
Release: 634 tests, one assertion failure waiting for exactly one delayed
TIMEOUT_NOW before process termination. Neither historical failure has a conclusively established root cause.
Source `817ed23879ae66c0a105d738d8a781584af2400c` then passed
[Quick 40711293541](https://github.com/smartscity/HyperRaft/actions/runs/40711293541)
(670 tests / 191 integration) and all four
[Build 40711293838](https://github.com/smartscity/HyperRaft/actions/runs/40711293838)
jobs (Maven/rehearsals: 634 tests / 191 integration), zero failures/errors/skips.

Source `e5a338af472b02d0ecb3019ddca391553c43ec17` expanded rejection coverage to
eight independent lifecycles. [Quick 40713818489](https://github.com/smartscity/HyperRaft/actions/runs/40713818489)
passed 677 tests / 198 integration; [Build 40713818502](https://github.com/smartscity/HyperRaft/actions/runs/40713818502)
failed release rehearsal (641 tests / 198 integration / one HTTP error), while
Maven, Gradle and snapshot passed. The real pre-deadline dump captured idle
Admin workers and idle client workers/selector at complete-body request index 17.
This establishes an HTTP exchange stall, not a Raft delay or saturated handler.

Source `eb3176f62845d0ced4d44eeda20a0b2c7dedc2cd` added bounded pre-response body
consumption. [Quick 40718370654](https://github.com/smartscity/HyperRaft/actions/runs/40718370654)
passed 680 tests / 198 integration and all gates.
[Build 40718369237](https://github.com/smartscity/HyperRaft/actions/runs/40718369237)
passed Maven and both rehearsals (644 tests / 198 integration, zero failures),
but Gradle failed the final COMPLETED assertion in
`RebalancePlanRecoveryAeronTest` (198 integration tests, one failure). The old
Gradle job did not retain XML, so its operation-state assertion text is unavailable.
The job log is retained; root remains UNKNOWN. Current source closes that
evidence gap with always-uploaded Gradle/Maven reports and adds two HTTP boundary
regressions. It does not claim to fix that separate recovery failure.

Source `ebc64d3a18d829d7b2e85a2bb223926f4548394c` passed
[Quick 40721117825](https://github.com/smartscity/HyperRaft/actions/runs/40721117825)
(682 tests / 198 integration, zero failures/errors/skips), Maven, Gradle and
snapshot rehearsal (Maven/rehearsal 646 tests / 198 integration). It exposed a distinct,
confirmed completion-publication race in release rehearsal
[40721117810 / job 122931960356](https://github.com/smartscity/HyperRaft/actions/runs/40721117810/job/122931960356):
`RebalanceExecutorTest` observed ACTING after its future returned successfully.
`GroupRebalanceOperation` published its terminal status after completing the future.
Four deterministic callback/concurrency regressions fail on the original ordering.
The correction serializes terminal election, publishes status first and invokes
future callbacks outside the operation monitor. This is not evidence of the
cause of the previous recovery/TIMEOUT_NOW failures. Original failed XML:
[12830881131](https://github.com/smartscity/HyperRaft/actions/runs/40721117810/artifacts/12830881131),
SHA-256 `7ae096d0991746834f5dc9652cfb477b35d84f3e0c6e8584881daf8249572555`.

Source `2bda727ccdf2cb02cde19a065877090e8bbfd94a` passed
[Quick 40723745786](https://github.com/smartscity/HyperRaft/actions/runs/40723745786)
(686 tests / 198 integration, zero failures/errors/skips), Maven, Gradle and
release rehearsal (Maven/rehearsal 650 tests / 198 integration). Its
[Build 40723745787](https://github.com/smartscity/HyperRaft/actions/runs/40723745787)
failed snapshot rehearsal on a distinct Leadership view race: retryAdmission
ALLOWED was returned with resolution UNRESOLVED. The controlled regression pauses
projection between its intent and activity reads, publishes the durable release,
and reproduces the same incoherent combination. The ledger now supplies an atomic
intent/blocker snapshot. Original failed artifact:
[12832795139](https://github.com/smartscity/HyperRaft/actions/runs/40723745787/artifacts/12832795139),
SHA-256 `95d4ca2fce74299134ecec8fb47cadebd914fceba7457b273092d48a3f50a18a`.
Code review also found immediate resubmission could attach to an already-completed
Rebalance before worker cleanup; three old-behavior regressions fail and five
lifecycle cases now cover reclamation, identity and shared Node bounds. Caller
cancellation alone does not release an executing worker's admission. Final local
verification: 128 Control plus four actual integration cases, zero failures in
2m 5s. No existing deadlines or terminal assertions were weakened.

For every correctness-only run above, Benchmark mode/payload/Groups/concurrency,
TPS and P50/P95/P99/P99.9 are **N/A / NOT_RUN**. Its actual test/report artifacts are
linked here; they are not timed Benchmark reports:

| Actual source / artifact | URL | Verified SHA-256 |
|---|---|---|
| `5dd8830` Quick | [12822353209](https://github.com/smartscity/HyperRaft/actions/runs/40701438144/artifacts/12822353209) | `e0a16d92ef29776f1ae18fd2cfa2523d773231874c1f7c21160ea1fb9f3e5330` |
| `5dd8830` failed snapshot | [12822437243](https://github.com/smartscity/HyperRaft/actions/runs/40701438183/artifacts/12822437243) | `9e41ccc0916a8c12c945a9fac0756b30e94fc3513cc8e088f7b1cae02d678b3d` |
| `ded19e1` Quick | [12823019870](https://github.com/smartscity/HyperRaft/actions/runs/40706040149/artifacts/12823019870) | `775cc7de5c9d802c505a627acb5727ef9a388c02d019f78d8b0e18135d5c1482` |
| `ded19e1` release rehearsal | [12824198125](https://github.com/smartscity/HyperRaft/actions/runs/40706040036/artifacts/12824198125) | `6fdbaf957e75af2d21fbcad97ebca4a9b7a36a77cdd4ad9a389b677d78a45ad8` |
| `ded19e1` snapshot rehearsal | [12822914620](https://github.com/smartscity/HyperRaft/actions/runs/40706040036/artifacts/12822914620) | `4c21e47ec06f7548b0f708f1a821b7d0ba5160c2c85f46b58fe4e3951f6b49b9` |

Source `5ffc2ab` artifacts (downloaded and SHA-256 verified):
[Quick XML 12825278684](https://github.com/smartscity/HyperRaft/actions/runs/40708526658/artifacts/12825278684),
[failed snapshot 12825987297](https://github.com/smartscity/HyperRaft/actions/runs/40708526574/artifacts/12825987297),
[failed release 12824983618](https://github.com/smartscity/HyperRaft/actions/runs/40708526574/artifacts/12824983618).
Their exact hashes and original ZIPs remain in the evidence manifest.

Additional downloaded/hash-verified evidence:
[observed Quick 12827486470](https://github.com/smartscity/HyperRaft/actions/runs/40711293541/artifacts/12827486470),
[eight-lifecycle Quick 12829100456](https://github.com/smartscity/HyperRaft/actions/runs/40713818489/artifacts/12829100456),
[actual live HTTP failure 12827542708](https://github.com/smartscity/HyperRaft/actions/runs/40713818502/artifacts/12827542708),
[request-consumption Quick 12831285279](https://github.com/smartscity/HyperRaft/actions/runs/40718370654/artifacts/12831285279).
[bounded-body Quick 12832007229](https://github.com/smartscity/HyperRaft/actions/runs/40721117825/artifacts/12832007229)
also passed. Original ZIPs and hashes are retained in the evidence directory.
The complete [artifact registry](evidence/2026-10-28-control-timeout/artifacts.json)
lists every actual run artifact, including those not downloaded locally. Full per-job
logs and metadata preserve failed runs rather than replacing them with later passes.

[Control investigation](../engineering/Control-Timeout-Evidence-2026-10-28.md)
distinguishes an invalid partial-upload experiment from the actual full-body CI
failure. The experimental response-stream edit was reverted. A later, distinct
correction consumes bounded request bodies before final responses; raw-socket
regressions verify ordering and oversized-body termination. The precise historical
JDK/TLS race remains unproven. Retained [logs, XML and hashes](evidence/2026-10-28-control-timeout/sha256.json)
include the failures as well as passing follow-ups. A passing new-source run does
not erase intermittent failures on the previous source.

[Offline completion analysis](analysis/2026-10-28-completion-boundaries/README.md)
reuses the immutable 11,812-request recording and leaves its old fields unchanged.
It adds observed durable-commit/apply/client-completion percentiles; it neither
creates a new measurement nor establishes a formal baseline.

## Historical diagnostic follow-up — measured source 0a2d232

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
was subsequently downloaded and hash-verified on 2026-10-28; its original ZIP and
job failure log are retained in the follow-up evidence directory.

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
