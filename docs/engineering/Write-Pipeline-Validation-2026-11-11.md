# Write pipeline validation and comparison

Status: **VALIDATED_AND_MEASURED; REPORT_REPAIRED_OFFLINE**. The follow-up request authorizes correctness validation,
Benchmark adaptation and actual GitHub Actions measurement after gates pass.
This supersedes the source-only NOT_RUN restriction recorded in the implementation
notes. It does not authorize merge, release or deployment.

Final delivery: [Chinese report](../benchmark/analysis/2026-11-12-write-pipeline/README.zh-CN.md),
[English report](../benchmark/analysis/2026-11-12-write-pipeline/README.en.md),
[measured findings](../benchmark/analysis/2026-11-12-write-pipeline/findings.zh-CN.md),
and [qualification evidence](../benchmark/analysis/2026-11-12-write-pipeline/evidence.md).
The dated checkpoints below preserve earlier failures and NOT_RUN states; they
are superseded by the final measured outcome at the end, not erased.

## Acceptance and scope

Validate the complete production change, including guarded metadata recovery,
accepted-memory replication, bounded owner progress, State wakeup/retirement,
striped result delivery and retained file-handle shutdown. Preserve local durable
append receipts versus commit/Apply business-success boundaries. Never weaken
quorum, term or recovery checks to obtain a passing result.

The original four failing Runtime expectations are being examined against the
new contract: bounded multi-batch progress replaces a one-batch assumption;
replication may occur before the old test capture point; a local durability
receipt does not certify successful commit. Business-success and fatal-stop
assertions remain separate. Actual rerun evidence is required before acceptance.

## Bounded experiment

- GitHub-hosted Ubuntu 24.04, Java 21, one sequential job, temporary isolated data.
- Complete pre-change runtime distribution pinned to commit `1764471`, complete
  candidate distribution, and JRaft 1.4.1; one common candidate harness. Compare
  every external dependency digest. Never replace only a Runtime JAR.
- Matched W1, 32 entries, 48 KiB message bound, synchronous persistence, ordinary
  account writes with shared receipt history. Check effective native settings.
- Sustained fixed work: empty/history cases, 4096 requests, 64 inflight, 512 warmup;
  diagnostic cases: 2048 requests after 512 warmup. Three variants, three trials,
  three populations: 27 cases, 1800-second total, 120-second child bound.
- Independent cold first write: current H/J, three trials, agent-free and atomic
  diagnostic profiles: 12 cases, 600-second total, 90-second child bound.
- Cold first-write trials do not supply a P99 or throughput estimate. Historical
  cold reports remain separate evidence, not a same-machine before/after control.
- Estimated execution including builds/gates: 25–60 minutes; workflow cap 75 minutes.
- No automatic timed retry. Failed correctness, source/binary drift, failed
  business histories, missing traces, incomplete cases, observer errors or budget
  exhaustion invalidate the affected comparison; preserve all available artifacts.

## Reporting contract

Preserve historical reports. New English and Chinese artifacts start with E2E
and core resource-position comparisons, then all twelve parent positions and
measured child steps. Show network-plus-peer spans, storage service, queues and
thread handoffs explicitly. Include positions 9 and 12 as overlapping containers;
never add them to their children or add percentiles. Explain measured gaps,
source-confirmed mechanisms, hypotheses, candidates and attempted/excluded ideas
separately. A combined change cannot establish an individual component's gain.

## Evidence

- Initial Python reducer suite: 142 tests PASS.
- Initial Java module run: IN_PROGRESS; four Runtime test failures observed.
- Full clean build, native probe compatibility, Actions and measured comparison:
  NOT_RUN at the time this plan was written. Final evidence will supersede this
  checkpoint without replacing old reports.

## Findings during full local gates

- Real lifecycle regression found: closing retained log descriptors made stopped
  `applyView` diagnostics throw. Published immutable metadata remains readable
  after close; disk payload reads and all mutations still reject closed handles.
  The existing shutdown integration assertion is retained, and the storage close
  test now explicitly checks both metadata visibility and rejected payload use.
- The Apply-failure integration case used sequential durable appends and assumed
  State would not reach the injected failure before the later append. Active
  State notification invalidates that scheduling assumption. The test now holds
  the failing Apply entry behind a latch until the intended log cohort is admitted,
  then checks the unchanged failure index, ordered attempts, Raft commit progress,
  and rejection of a new write after Apply failure.
- One JRaft multi-Group case failed at TCP listener construction with BindException,
  before its workload assertions. This failure is retained; it is neither a
  successful correctness gate nor a timed performance result. No listener retry
  or synthetic benchmark success was added.
- Native probe qualification recognizes both early DEFERRED durable peer ACKs and
  ADVANCED ACKs, and accepted-memory retrieval separately from durable cache reads.
  Business-history and complete Apply verification remain mandatory.

Reruns and final snapshot qualification remain pending at this checkpoint.

## Architecture and pattern source review

Source review completed for the changed owners; executable acceptance is tracked
separately below. Core remains infrastructure-free. Accepted entries and deferred
remote durable claims belong to bounded Replica-owned collections; neither
changes durable storage indices. Owner-turn policy coalesces scheduling intentions,
not accepted receipt identities. Metadata journal and active segment own their
channels, force ordering and terminal failure states. FileLogStorage delegates
these responsibilities rather than growing journal encoding/recovery algorithms.

Result readiness and deadlines belong to bounded domain collections in fixed
server-owned stripes. User callbacks execute outside stripe/lifecycle monitors.
StateWorkSignal owns only the existing worker's wake permit; StateRetirement is a
typed FIFO command with reserved capacity. HostedLogs and assembly rollback own
resource lifetimes, while Server remains an orchestrator. No per-Group executor
or protocol-owned diagnostic counter was introduced.

Patterns: composition, existing Factory/Assembler and storage Adapter, typed
Commands, Observer notification, bounded domain collections and journal/checkpoint
publication. A new abstract Strategy/Factory family was rejected because no new
selectable product mode exists. Full polymorphic State classes were not introduced
for the storage handle's OPEN/FAILED/CLOSED state: checks and transitions remain
centralized in one owner with no distributed mode switch. New collections protect
their own bounds and identities; no unrelated mutable field cluster is added to
ReplicaAgent or Server orchestration. Persistent-format migration and additive
close behavior are explicit in owning designs, not hidden compatibility changes.

One probe defect was found by matching advice against current source:
AcceptedLeaderLog.next has five arguments, not six. The observer matcher is
corrected and native qualification now requires the accepted-memory event itself;
business histories still provide the independent success check.

## Local candidate gate, 2026-11-12

The first complete exploratory build finished in 31m22s: **836 tests, 5 failed,
5 skipped; FAIL**. Repairs were made while this invocation still used earlier
compiled classes. The closed-metadata regression appears in both integration and
storage results; a JRaft listener bind collision and remaining old scheduling
expectation account for the other failures. This invocation is not evidence of
final-source acceptance.

The corrected-source targeted invocation completed in 6m21s: **78 tests PASS**,
zero failures/errors/skips: Runtime 30, Storage 12, Apply integration 19, JRaft
multi-Group 4, native normal-stage probes 6, native single-write probes 7. It also
rebuilt the affected production/harness JARs and installed the distribution.
Both State retirement/wakeup tests pass. The full 202-test initial integration
population and the corrected 19-test Apply cohort remain distinct evidence.

Python reducers/contracts: **146 PASS**; the four new pipeline contract tests also
pass after enabling strict startup qualification. Bilingual report schema and
workflow YAML syntax checks pass. Schema fixture values are not measurements.

Evidence: [local records](../benchmark/evidence/2026-11-12-write-pipeline/local/README.md).
The initial failing XML and corrected targeted XML are preserved separately.
A fresh final-source Actions clean build and its complete gate catalog remain
required before timing. This commit is a CI candidate, not completed performance
acceptance. Benchmark remains **NOT_RUN** until the remote measured cases finish.

Offline reduction of both current native first-write fixtures also passed: all
parent/child closures, focused completion operations and strict initialization
before readiness were qualified. These fixtures validate observations; they do
not establish a performance ranking.

## First Actions attempt and analysis repair

Run [43056705184](https://github.com/smartscity/HyperRaft/actions/runs/43056705184)
completed the fresh full Java gate for `5ba10f0`: **836 tests, zero failures,
5 skips; 153/153 gates PASS, MISSING_TEST=0**. Native startup/parent-closure
qualification also passed. Complete before/current/JRaft distributions and their
128-request histories passed common-harness checks. Timing never started.

The fine-path reducer rejected current-HyperRaft retransmission as ambiguous.
This was a measurement-model limitation, not a failed business history. The repair
keeps all parent requests, scopes previous-flight attribution to intervals which
can affect the observed first-send wait, and explicitly retains UNKNOWN time when
retry attempts cannot be distinguished. First-ACK detail cannot use the first
follower marker as a guessed retry identity. Partial detail populations are not
presented as full-cohort means. First-observation follower storage statistics form
a separate cohort, excluding additional retry operations.

The next run reuses this exact Java gate only after a fail-closed comparison proves
all production, Java tests, build files and the gate catalog unchanged. It verifies
the original successful gate step, source SHA, all 836 XML outcomes and JDK identity;
records the downloaded certificate digest; reruns current Python contracts; builds
fresh distributions; and repeats common-harness qualification. This is explicitly
inherited Java evidence, not a claimed second fresh full-suite execution. No timed
case is being retried because attempt 1 measured none.

Reducer repair validation: **151 Python tests PASS**, including strict legacy
retry rejection, exact UNKNOWN interval accounting, out-of-window retry scoping,
RPC ACK identity, late-track/force clipping and partial-cohort report rejection.
Offline replay retains all 128 requests for each of the three native compatibility
fixtures; six current-HyperRaft first-ACK details remain explicitly UNKNOWN. The
full parent stage counts do not change. The report schema fixture and workflow
YAML, shell and embedded Python syntax checks pass. This replay is not a new
performance measurement.

Continuation run `43063332138` stopped before timing because the workflow compared
`java.version` (`21.0.13`) with the Benchmark environment's `java.runtime.version`
(`21.0.13+9-LTS`). Revision 3 compares `java.runtime.version` on both sides; exact
vendor/build equality remains required. No Java source changed and no measured
case was executed. Workflow syntax, request revision and the owning environment
capture property were checked before continuation.

## Final measured outcome and report repair

Run [43063882810](https://github.com/smartscity/HyperRaft/actions/runs/43063882810)
measured `989cc7d`, whose production, Java tests/build and harness exactly match
the full-gate `5ba10f0` snapshot. Inherited Java qualification is explicit:
**836 tests, 202 integration, zero failures/errors, 5 intentional profile skips;
ACTIVE_GATE 131/131, ARCHITECTURE_GATE 22/22, MISSING_TEST 0**. Current distributions
were freshly built; current Python contracts and three complete-runtime native
compatibility histories passed before measurement.

**27/27 sustained cases and 12/12 cold cases completed.** Independent manifests,
business results, aligned JRaft native settings, complete parent traces, cold
partitions and pre-readiness initialization checks passed. The workflow then
failed in report generation because JRaft structurally omits `commit_queue` and
`commit_io`. The original workflow remains FAIL; it is not relabeled green.

The offline report fix allows N/A only for these two JRaft fields and rejects
missing required observations. Regression tests cover omitted/None structural
fields, unexpected numeric JRaft values and missing measured values. The final
Python suite is **153 PASS**. Replaying both complete raw populations locally
reproduced all four Actions analysis JSON documents exactly. No timing rerun or
production change was used to repair the report. Bilingual diagrams are rendered
and inspected; final reproduction/numeric/link checks are in delivery-checks.json.

Agent-free default workload: H mean **27.289 → 20.697 ms**, P99
**76.278 → 64.635 ms**; J mean/P99 **12.142 / 29.136 ms**. With 4096 preloaded
operations: H mean **19.355 → 13.287 ms**, P99 **39.594 → 23.385 ms**;
J **7.373 / 14.987 ms**. The combined change improves these measured populations
but does not beat JRaft. Diagnostic admission residence did not improve; commit
queue and ACK-to-dispatch mean regressed while log/metadata persistence improved.
No individual component ablation was run. Cold first-write latency remains higher
than J despite passing required-class startup qualification.

Historical reports remain intact. Full raw traces stay in the Actions artifact
and local extracted directory, with compact request evidence and immutable
manifests in the repository. Hosted same-JVM measurements are not a capacity SLA.
Storage's guarded v2 activation still prevents direct old-binary rollback; an
offline downgrade converter remains unimplemented. No merge, release or deployment.
