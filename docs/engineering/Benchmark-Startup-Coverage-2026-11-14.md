# Startup observation and pre-measurement failure evidence

Status: IMPLEMENTED and VERIFIED. Local qualifications and corrected Actions
run 43551596129 passed. This corrects Benchmark qualification and evidence
transport after run 43547256270 failed before any timed case; it does not change
the first-round production algorithm or measured success boundaries.

## Confirmed inconsistencies and limits

The failed run's clean Java build passed in 16m24s, all 153 catalogue gates passed,
and 259 Python tests passed. The subsequent real-fixture validator rejected
`WriteCompletionTracker$1` with a message that conflated missing and late loads.
The raw JFR was not exported, so this specific failure cannot be assigned to one
of those cases retrospectively. Its log and metadata are retained under the new
report's `publication/failed-43547256270/` directory. Timed Benchmark: NOT RUN.

The recording enables ClassLoad only at >=100us, while the strict reducer requires
an event for each owned startup type. A correctly loaded faster class can thus
fail qualification. The Java fixture checks only events it sees and compares the
JFR event-emission instant; Python requires presence and uses the stable interval's
start. Repeated fixtures also share a JVM, which is unsuitable evidence for a
strict cold-start presence check. Class loading does not itself prove every
static initializer or all startup work completed.

The transport additionally requires an already measured population manifest.
Before timing there is none; its provenance allowlist also omits copied raw
native fixtures. Thus the failed gate's raw diagnostics were not recoverable.
Neither missing evidence nor a passing Java build establishes startup qualification.

## Ownership and bounded changes

- `BenchmarkRecording` owns the explicit recording profile. Cold atomic diagnostics
  collect ClassLoad at zero threshold, without stacks, within existing recording
  limits. Record the actual profile/schema and coverage; do not silently accept a
  filtered recording as complete startup evidence.
- Native strict fixtures use fresh, bounded child JVMs and the explicit test
  runtime classpath. The harness does not initialize business classes via added
  `Class.forName` calls or submit warmup writes. Child process failure/timeout must
  surface and cleanup must finish. This is test execution, not a new server worker.
- Startup reducers retain the four required types, the original stable-start
  boundary and median clock alignment/P95 uncertainty. Distinguish missing,
  late, filtered and truncated evidence; no missing type is substituted with zero.
  Keep positions 1-12 and request timing boundaries unchanged.
- Evidence transport owns two explicit purposes. Default/new MEASURED and legacy
  measured archives retain complete original population manifests. Explicit
  GATE_FAILURE is permitted only when neither measurement nor cold tree exists,
  including broken symlinks. Its independent manifest binds NOT_RUN, run/source,
  pre-measurement phase and approved provenance/test/raw-fixture hashes.
- Failure export retains fixed file shapes and bounded sizes, rejects links and
  unexpected content, and preserves transport hashes, END validation and atomic
  restore. A failure package is not a measured population and cannot qualify a
  performance report. Unknown purposes and mixed populations are rejected.

Reuse existing recording, reducer and archive responsibilities. No new runtime
state, protocol, public engine API, persistent format, queue or thread is needed.
The transport's explicit two-purpose schema avoids treating absent measurements
as a valid empty Benchmark. This is an evidence-format extension, not a Raft format.

## Qualification and experiment identity

Validate actual recording -> raw export -> strict startup reduction, including
fast-class-load coverage and missing/late/filtered/truncated negative cases.
Archive tests must exercise the explicit failure round trip with raw fixture
shapes, missing manifests in default mode, mixed roots, malformed purpose,
mutated frames/paths, missing END and bounded atomic restore. Re-run the applicable
Python suite and native gates before the next Actions prerequisite run.

The small Gradle addition only supplies the test child classpath. Do not weaken
`qualify_final_source` to accept post-checkpoint build changes. Instead pin a new
complete candidate checkpoint and prove production sources match correction
`9259590bd818c899b218687e4e76368071274e44` byte-for-byte. Both H variants and J use
the same final harness. Record the changed cold observation profile and preserve
the failed run. The probe-free primary target and steady 1-12 boundaries do not
change. At this observer-correction checkpoint no timed comparison had run;
the subsequently completed run is recorded below. No automatic timed retry was added.

## Verification

The final targeted Java build passed 13 tests: six recording tests and seven
single-write tests, including four independent native child processes. All four
native cases recorded the actual zero threshold and preserved every ClassLoad
event through export. For example, the H fixture retained 2,953 loads including
787 shorter than 100us; the J fixture retained 2,478 including 372 shorter than
100us. These are correctness-fixture observations, not new Benchmark latency.
The full native -> JFR -> JSONL -> strict Python fixture qualification passed.
The first recording unit fixture failed because test discovery loaded its marker
classes before recording; a test-only isolated loader corrected that fixture,
and the failed XML/log is retained.

The complete Python tool suite passed 274 tests. The archive's 26 tests include
legacy measured behavior, typed failure round trips, measurement/cold exclusion,
run/source binding, paths/links, tampering, missing frames/END and atomic restore.
A separate old real JFR passed CLI mark/emit/restore with matching hashes; that
is offline tool qualification with a synthetic identity, not recovered data from
the failed Actions run. The independent startup auditor also passed seven
explicit synthetic positive/negative cases. A second reader independently checked
the actual native H/J fixtures: 96 checks passed (H 52, J 44), covering raw clock
alignment, parent spans and complete startup load coverage. Production equivalence
checks matched all 646 tracked non-benchmark main/build/wrapper files to the
production correction; the only benchmark build change supplies test classpaths. `git diff --check` passed.

Evidence lives in the new report's `publication/startup-observation-qualification/`,
`gate-archive-qualification/`, and `startup-checker-qualification.json`.
Production ownership/protocol review: PASS, no production changes. Recording,
test child lifecycle, strict reducer and typed evidence selection remain with
their existing owners. No gate was removed or tolerance enlarged. Timed
Benchmark subsequently completed in run 43551596129: 27 steady and twelve cold
cases, complete raw recovery and both independent audits passed. The complete
remote clean build records 908 passed tests, five skips, zero failures; all 153
catalogue gates and 274 Python tests passed. Performance target NOT_MET; see the
[isolated implementation record](Write-Owner-Turn-Progress-2026-11-14.md) and linked
bilingual reports. The prior failure and local fixture-only evidence remain intact.
