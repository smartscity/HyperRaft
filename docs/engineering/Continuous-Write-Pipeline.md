# Continuous write scheduling

## Review and acceptance

One integration based on main 0585535. The design drawing was shared on
2026-12-27 at 14:56:43 +08. The 15:02 review window expired without a change
request (REVIEW_TIMEOUT). This records a reversible design choice only.

[Write and failure paths](../benchmark/analysis/2026-12-27-write-pipeline/write-pipeline.zh-CN.svg)

The initial capacity screen at 9,178 writes/s allows 109 µs per serialized
resource, 218 µs aggregate CPU on two cores and 6.97 ms average residence
at depth 64. One measured journal force demand was about 87 µs/op.
Removing the interval between writes cannot by itself meet the late target.
Use the actual paired J rate for acceptance. The expected effect is overlap
of follower work with the previous quorum wait and a tail commit, without
moving the local durable index. Never trade the previous term or minimum
synchronous majority for throughput.

An independent leader probe on main observed 1,564 of 1,567 correlated
successor batches ready before prior quorum qualification. On the same
clock, 109.12 µs/op had qualified work missing after the successor was
available, 24.18 µs/op lacked both, and 1.47 µs/op remained after both.
Qualification includes response handling and durable promotion. The probe
does not time the network separately. Inspect admissions using the actual
receipt ID, the committed entry index and the credit freed by the driver.
State stripes keep the existing bounded signal and polling fallback.

## Responsibilities and decision

* Keep one dispatcher, one submitted storage mutation and one held successor
  under the paced policy. Prepare that immutable binding during I/O. Offers
  require a stable local predecessor and a live same-term leader. An admitted
  tail commit also has a stable durable predecessor. A shorter commit or
  pending data append cannot open this early send gate.
* Arm the inbox only under its admission lock. A ready batch can wake the
  owner once, and cannot run protocol code on the producer. The existing
  deadline, control priority, count, bytes and bounded service stay intact.
* The session owns request IDs, inflight windows, retries, term checks,
  pending durable matches and joint quorum. An early ACK above the durable
  tail is only a claim. A late reply cannot recreate a retired offer.
  Submission still verifies the reservation against the local prefix.
* WAL generation pages remain capped at 1 MiB per active log. The writer
  forces a complete frame and descriptor before publication. Checkpoint
  replacement and directory force precede reclamation. Commit sharing can
  sample an older eligible prefix only. No successor means an independent
  commit. Apply and typed receipt checks remain downstream of durable commit.
* Reuse the existing scheduling strategies, immutable publication composite,
  transport idle decorator and storage adapter. No new thread, group queue,
  external API, protocol type, format or second commit state machine.

## Impacted case register

The runtime write path owns this register. CW01–CW08 passed for the
scopes below. The logs preserve individual test IDs. CW08 reuses only
source-identical isolated transport tests. Network integrations ran with
the new runtime. Results describe tested cases and do not prove the protocol.

| ID | Action through existing boundary | Required outcome | Coverage |
| --- | --- | --- | --- |
| CW01 | Hold the local append, then the tail commit, with a full successor | No early data before a durable prefix, one reservation, ordered result | LeaderLookaheadTest, LeaderWritePipelineTest |
| CW02 | Reorder, duplicate or supersede replies and stop during I/O | No invented majority, stale reply ignored, no leaked credits | LeaderReplicationSessionTest, AdaptivePublicationCreditTest, ReplicaStorageFailureModeTest |
| CW03 | Saturate or close the inbox and race last admission with park | No lost accepted batch, full signal, unchanged pressure and priority | ReplicaInboxBackpressureTest, AppendMailboxTest |
| CW04 | Fail a force, reopen generations, rotate or truncate | No advance across failure or partial segment, isolation | CheckpointImageTest, JournalRecoveryAcceptanceTest, MultiGroupStorageIsolationTest |
| CW05 | Elect, partition, snapshot and restart, issue reads | Term and vote retained, history linearizable, stale leader fenced | FaultRaftAcceptanceTest, SnapshotAcceptanceTest, LinearizableHistoryAcceptanceTest, readindex |
| CW06 | Execute and retry account writes, typed results and apply failures | Exact balances, events, durable order, no duplicate effect | AccountReplicationTest, ApplyPipelineIntegrationTest, TypedBusinessResultIntegrationTest |
| CW07 | Start three voters in private loopback, measure and drain each window | All requests terminal, no timeout, same applied history and term | NormalProcessCase, ProcessPhaseTest |
| CW08 | Saturate and stop peer channels while receiving | Bounded retry and safe close, external policies retained | PeerDriverProgressTest, PeerTransportIntegrationTest, AeronDisciplineAcceptanceTest |

Scope follows production and test input fingerprints. Unaffected earlier
passes remain in their original scope. No production deployment or release.

## Verification on 2026-12-27

[English measurement](../benchmark/analysis/2026-12-27-write-pipeline/final-report.en.md) ·
[中文实测](../benchmark/analysis/2026-12-27-write-pipeline/final-report.zh-CN.md) ·
[Inputs](../benchmark/analysis/2026-12-27-write-pipeline/evidence/manifest.json) ·
[Test inventory and scores](../benchmark/analysis/2026-12-27-write-pipeline/evidence/combined.json) ·
[Transport reuse](../benchmark/analysis/2026-12-27-write-pipeline/evidence/reuse.json)

The source patch over `0585535c3a8c9df28b15d3eac78abacf25e49baf` has SHA-256
`9810009c5ef0e64545beba3b90f563de0e0b2ced45d8729695ef2f0368895dae`.
It includes every changed production and test file and the CLI. Reapplying
the patch to the parent and checking source.sha256 matched. The installed
sets have 60 jars each and differ only in runtime, storage, Aeron transport
and benchmark. The timed driver in the archive repeats the workload in the
same processes seven times. The CLI uses a single window per launch.

| Verification | Scope | Result | Evidence inside replay.zip |
| --- | --- | --- | --- |
| macOS, JDK 21.0.12.1, Gradle 8.14.5 | Installed distribution and test compilation | PASS, 42 tasks including 21 up to date | build.log |
| macOS, JDK 21.0.12.1 | Dependency and mailbox boundaries | 5 passed | arch.sh, arch.log |
| Linux, JDK 21.0.13.1 | CW01–03, CW05, CW07 dispatcher, admission, voting, reads and phase tests | 214 passed | runtime.cases, runtime.log |
| Linux, same JVM | CW04 WAL, crash, layout, truncation and snapshots | 70 passed | storage.cases, storage.log |
| Linux, same JVM | CW04–06, CW08 history, Aeron, faults, elections and accounts | 59 passed | history.cases, history.log |
| Linux, same JVM | CW05–06 membership, replication and ordered Apply | 34 passed | application.cases, application.log |
| Linux, installed jars | CW07 CLI, 128 transfers per engine after preload, 640 verified per voter | PASS | entry.log, entry/smoke |
| Linux, common driver | CW07 three independent processes, nine timed cells, three diagnostic cells | All voter histories verified | rounds.sh, measured.py, driver, timed*, profile*, pathMain |

The 382 executed checks include 91 integration and two benchmark account
replication tests. Zero failed, aborted or skipped. Earlier checks are
excluded from the total. The Linux commands were `bash tests.sh runtime`,
`bash tests.sh history`, `bash tests.sh application` and `bash tests.sh storage`.
The two integration suites enabled all nine benchmark options. See validate.sh
and select.sh for classpaths, assertions and isolation. The macOS command
was `bash "$W/arch.sh" "$W"` with the compiled tests and installed jars.
Reused standalone transport units have identical source, JUnit, Aeron and
Agrona inputs. Production binaries were built again. No claim of a local
clean build, full Maven verification, hosted CI or physical power-loss test.

Build and CLI check with a new output directory on an isolated test host.

```sh
./gradlew --offline --max-workers 1 -PincludeBenchmark=true \
  :hyperraft-benchmark:installDist :hyperraft-runtime:testClasses \
  :hyperraft-integration-test:testClasses :hyperraft-transport-aeron:testClasses \
  :hyperraft-storage:testClasses :hyperraft-benchmark:testClasses
python3 -B scripts/benchmark/normal_process.py \
  hyperraft-benchmark/build/install/hyperraft-benchmark/lib smoke --check
```

Offline verification from the repository root requires Python 3.10 or
newer with assertions, unzip and shasum. No JVM or network is needed.
The archive includes only source, checksums, commands and measurement
artifacts. It excludes library binaries, native data and private keys.

```sh
set -eu
evidence="$PWD/docs/benchmark/analysis/2026-12-27-write-pipeline/evidence"
work=$(mktemp -d)
unzip -q "$evidence/replay.zip" -d "$work"
mkdir "$work/measured"
git archive 3176830294fe5501336bdbf486d057ccb015e6a8 -- \
  hyperraft-runtime/src hyperraft-storage/src hyperraft-transport-aeron/src \
  hyperraft-benchmark/src scripts/benchmark | tar xf - -C "$work/measured"
(cd "$work/measured" && shasum -a 256 --quiet -c "$work/source.sha256")
cd "$work"
shasum -a 256 --quiet -c remote-verify
python3 -B evidence.py > replay.json
cmp replay.json "$evidence/combined.json"
python3 -B "$evidence/stages.py" > stages.json
cmp stages.json "$evidence/spans.json"
```

## Review outcome

Admission and wakeup share one monitor. An arrival between arming and
parking leaves a permit. The single waiter is only a scheduling hint.
The polling deadline remains a fallback. No completion or credit depends
on a hint. The immutable handoff transfers the existing publication and
its offer identity without introducing a second in-flight ledger. The
replication session remains the authority for live peer windows. Control
priority, per-group limits, term validation and independent commit fallback
are retained. The image cache copies record bytes into bounded pages and
never owns durability. External idle strategies retain their owner.
No new module, public API, worker, persistent format or wire change.

Retain the integrated change for its three paired whole-run improvements.
The second late tail regression, allocation and late CPU costs remain
recorded in both reports. The sustained comparison target is still open.

## Follow-up on the hosted Gradle check

[Run 52075931122](https://github.com/smartscity/HyperRaft/actions/runs/52075931122)
on the measured revision `3176830` passed Maven and both signing rehearsals.
[Gradle](https://github.com/smartscity/HyperRaft/actions/runs/52075931122/job/161021203165)
reported one failure among 19 Aeron tests. Artifact 17962971469
(SHA-256 `ac63961764a27678ca09842cdeb8842a0a5ec0c51c49d6eaf1f66fd45c52889a`)
shows that PeerDriverProgressTest line 68 observed an executor
`AbstractQueuedSynchronizer$ConditionObject` after the poller finished in
9 ms. The previous standalone pass did not expose this timing race.

The worker now captures its own blocker before handing control back to
the executor. The owner still observes the registered progress blocker,
sends positive work, waits at most three seconds and requires a null
blocker. The signal implementation and 30-second watchdog did not change.
The corrected test supersedes that one inherited test result. No production,
benchmark, build or dependency inputs changed. The measured patch and the
original failure remain attached to the revision above.

The corrected test source has SHA-256
`91660983f3dedd98906f7e1202996161d115ed9600f3456fd43fdf78761cf4fd`.
On 2026-12-27 macOS JDK 21.0.12.1 and Gradle 8.14.5 ran only the affected
method. One passed, zero failed, skipped or errored in 0.117 s. The build
completed in 52 seconds with 2 tasks executed and 11 up to date.

```sh
./gradlew --no-daemon --offline --max-workers 1 --console=plain \
  -Dorg.gradle.jvmargs="-XX:ActiveProcessorCount=2 -Xmx512m -XX:MaxMetaspaceSize=320m" \
  -PincludeBenchmark=false :hyperraft-transport-aeron:test \
  --tests 'io.hyperraft.transport.aeron.peer.PeerDriverProgressTest.positiveWorkWakesARegisteredPollerAndOldHintsDoNotCarryIntoNextTurn'
```

Local result in `hyperraft-transport-aeron/build/test-results/test/TEST-io.hyperraft.transport.aeron.peer.PeerDriverProgressTest.xml`
with SHA-256 `9dc329a7e6cfbfc2933cebd40c4dddc13d8d8626388e17ef2bee018c4abe8c32`.

## Leadership transfer fixture

[Run 52077391712](https://github.com/smartscity/HyperRaft/actions/runs/52077391712)
on `d57d97f` passed Gradle including the corrected poller check and both
signing rehearsals. Maven reported one failure among 214 integration tests.
The lost-reply case stopped at Prepare with no quorum evidence before any
Start. See the [test precondition and limits](../05-Code-Level-Design/12-Control-Plane/22-S1-S2-Implementation.md).
The stronger read-only readiness check stays within the existing timeout.
No retry or production change was introduced.

Maven 3.9.15 on macOS JDK 21.0.12.1 ran only LeadershipControlAeronTest,
source SHA-256 `1d05d70a500309eb172660e1d0817dc006bf7fd506f301cc3c935c50d625ea5b`.
Both cases passed in 9.593 seconds, zero failures, errors or skips.
Result in `hyperraft-integration-test/target/surefire-reports/TEST-io.hyperraft.integration.LeadershipControlAeronTest.xml`,
SHA-256 `a2e99d1633981453acb39227f23d4406723de44b1aa0b2fa35ff261a002f3091`.

```sh
MAVEN_OPTS="-XX:ActiveProcessorCount=2 -Xmx512m" ./mvnw -o -B -ntp \
  -pl hyperraft-integration-test -am -Dtest=LeadershipControlAeronTest \
  -Dsurefire.failIfNoSpecifiedTests=false test
```

## Retained experimental write path

The following milestones describe optional execution policies. Neither
the installation defaults nor the definition of a committed response
changes. Timings apply only to the configuration in the linked report.

### CW19–24 and CW31–35 · Publication

The dispatcher owns replica state. A writer owns each selected storage
operation until completion. A completed task signals the dispatcher.
Control messages, shutdown and failure still fence subsequent work.
See [coordinated writes](Coordinated-Writes.md).

### CW36–40 and CW47–51 · Replication

Transport admission is bounded. Replica processing preserves the FIFO
prefix. The follower may share a storage operation between compatible
requests and retains separate acknowledgements. See [negotiated
encoding](Outbound-Replication-2026-12-30.md).

## CW82–86 · Dispatch from publication and ingress events

The protocol owner decides when to consume a completion and when to
schedule ordered Apply. Ingress alone cannot advance the durable prefix
or make an incomplete result visible. A peer reply alone cannot release
a client awaiting a local force.

## CW87–91 · Whole-batch publication and follower handoff

The scheduling policy tracks the actual published span, limits pending
work and checks eligible adjacent entries. The two-slot policies are
documented in [commit eligibility](Commit-Credit-Window-2026-12-29.md),
[paired dispatch](Paired-Dispatch-2026-12-30.md) and
[contiguous readiness](Continuous-Pair-Readiness-2026-12-30.md).

[English report](../benchmark/analysis/2026-12-30-media-continuity/final-report.en.md) · [中文报告](../benchmark/analysis/2026-12-30-media-continuity/final-report.zh-CN.md)
