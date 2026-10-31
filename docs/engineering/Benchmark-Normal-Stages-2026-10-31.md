# Normal account writes: paired stage diagnostics

## Authorization and contract

The 2026-10-31 follow-up authorizes instrumenting and running only normal account
writes on GitHub Actions, with measured durations at each diagram position and a
left/right comparison. Reuse the approved three-replica embedded account workload,
durability and committed-apply success semantics. No optimization, precomputed
case, merge, release or deployment is included. A task-branch push and one bounded
timed Actions dispatch support this request.

Use four instrumented cases in H/J/J/H order: separate 5-second warmup fleets,
fresh 10-second measured fleets, one Group, 64 inflight, one request per entry.
The process budget is 300 seconds; Actions measure/report remain 8+2 minutes.
Correctness fixtures use fixed operation counts, not throughput measurements.
No automatic timed retry. Preserve partial evidence on failure.

## Owners and boundaries

| Object | State and responsibility | Pattern |
|---|---|---|
| AccountStageTrace | Scalar JFR events and bounded three-node identity registration; no payload retention | Observer |
| JraftStageAgent | Opt-in JVM-start instrumentation of pinned JRaft 1.4.1 methods; no algorithm substitution | Interceptor |
| AccountStateMachine | Existing business state; emits calculation/install boundaries with immutable node identity | Existing state owner |
| NormalStageCase | Fresh-fleet lifecycle, bounded recording, fixed success contract and history validation | Existing harness composition |
| normal_stages.py | Offline correlation, completeness gates, paired statistics and Markdown/SVG output | Pipeline |

Reuse existing HyperRaft WriteTimeline/DiagnosticSpan and BenchmarkRecording.
No production Core/Runtime/Server state, protocol, persistence format, public API
or executor changes. JRaft advice must not change arguments, results or exceptions.
Agent transformation failures invalidate evidence. Startup hooks are inert outside
an enabled recording. State/Strategy/Abstract Factory/Composite/Chain are unnecessary:
there is no new protocol policy, state machine or tree. Existing native adapters and
factories retain lifecycle ownership. The only added mutable registry belongs to
the diagnostic owner and has an explicit node bound and close-time removal.

## Timing model

Measure request admission, storage queue, synchronous log persistence, first
successful replication acknowledgment, commit readiness, commit publication where
present, business computation, state installation and completion observation.
Record per-request identity and existing log indices without modifying log bytes.
Warmup events are excluded. Correlate all successful measured requests; missing,
ambiguous, negative-duration or truncated evidence is INCOMPLETE, never zero.

Use contiguous request boundaries for the additive overview: submission to log
acceptance, acceptance to business computation, computation, installation and
installation to observed completion. Show storage/replication/commit measurements
as nested or overlapping detail, not additive serial stages. A native engine with
no equivalent independent commit-index file publication is N/A, not zero cost.
Aggregate means can add for identical complete request sets; percentiles cannot.
Diagram totals cover the entire path. Mean/P50/P99 labels include units and coverage.

The first-successful-ack interval is not pure network latency: it includes native
dispatch, transport, follower persistence and callback processing. Native stage
boundaries and completion adapter asymmetries remain explicit. Full account
history copies grow during each timed sample; instrumented hosted observations
are not a formal capacity baseline or comparable to prior uninstrumented TPS.

## Validation and completion gates

- Inspect pinned JRaft binary signatures before selecting interception points.
- Fixed-operation, actual three-replica fixtures for both engines must preserve
  acknowledged history and correlate every request with nonnegative boundaries.
- Offline regressions reject missing/duplicate/negative events, failed processes,
  source drift, truncation, mismatched environments and tampered artifacts.
- Validate report arithmetic, links and stage coverage; render a standalone SVG
  with paired bars so Mermaid rendering is not required to see the comparison.
- Archive raw JFR/export, source and binary hashes, environment, process results,
  stage distributions and matched coverage. Review final ownership and patterns.

## Implementation review

All new Java code and advice are confined to the opt-in Benchmark module. Existing
production modules are unchanged. Node identity is immutable on each example
machine; the native-path registry is bounded to three nodes and removed on close.
No new worker or protocol-state fields were added. Advice observes native arguments
and return values; exceptions remain native, while missing observations fail the
report. Existing diagnostic recording owns bounded JFR/export lifecycle.

The first five report positions are an exact additive partition for each request.
Storage, replication, native commit-dispatch and commit-publication details overlap
that partition. In particular, commit-dispatch-to-business-Apply includes HyperRaft
commit I/O and JRaft FSM queueing; it is not mislabeled as pure scheduler wait.
First covering ACK uses existing native identities, not a claim of pure wire RTT.
No unobserved internal RocksDB fsync duration is fabricated.

First local validation: existing Benchmark tests passed (56 executed, one disabled
opt-in fixture container); diagnostic fixtures passed for both engines with exact
128/128 offline correlation each. Python policy suite: 50 tests PASS. Final Java 21 clean Benchmark-module build/installDist passed in 7 m 3 s;
57 standard test entries (56 executed, one disabled opt-in fixture container) and
two enabled actual-replica diagnostic fixtures, zero failures/errors. Both final
fixtures correlate 128/128. Full repository integration and inventory gates were
NOT_RUN; production code is unchanged. Workflow YAML and source whitespace checks
passed. The standalone SVG layout was rendered and visually checked using synthetic
values, not performance evidence. See
[local validation](../benchmark/evidence/2026-10-31-normal-stages/local/validation.json).
Remote execution was pending at that implementation checkpoint; the completed
run and report are recorded below.


## Initial remote preparation failure

Run [41091635079](https://github.com/smartscity/HyperRaft/actions/runs/41091635079)
on `0acf1d7` passed the fresh build, both real-replica fixtures and 128/128
correlation per engine. The clean-source preflight then rejected the working tree
before launching the first timed JVM. Timed Benchmark: NOT_RUN. The initial
artifact digest was verified; raw evidence is retained in
[initial-preflight](../benchmark/evidence/2026-10-31-normal-stages/initial-preflight/status.json).

The initial artifact confirms a clean tree before the fixtures, but did not retain
the post-fixture dirty file list. Its raw JFR confirms SIGUSR2-handler writes to
relative `node_describe.log.*` and `thread_pool_metrics.log.*` paths; local execution
also exposed these JRaft native signal dumps in the source working directory.
The pinned binary supports explicit diagnostic
output-directory properties; fixtures now route those dumps under build output,
and measured JVMs route them under the artifact root. Source cleanliness is still
mandatory; a post-fixture status file and preflight status are now retained rather
than weakening or ignoring the check. This is a preparation fix, not a performance
optimization or a rerun of measured samples.

## Completed hosted measurement; comparison acceptance rejected

Post-download inspection found a material observer effect: the JRaft recordings
contain 3,359 and 3,289 FileWrite events from `SIGUSR2 handler`, while both
HyperRaft recordings contain none. Native node/thread-pool dumps grew throughout
the measured windows. Moving their output paths fixed source cleanliness but did
not eliminate this interference. CI trace completeness is PASS; clean comparative
performance acceptance is REJECTED. Preserve all original artifacts unchanged.

The recorder used the general JFR `profile` preset, including asynchronous method
sampling; pinned JRaft registers USR2 for diagnostic dumps. Use a separate
stage-only recording factory for this experiment, with explicitly enabled stage,
wait/I/O and GC events and no asynchronous sampling preset. Keep the existing
general diagnostic profile unchanged. The recorder remains the lifecycle owner;
the additional named factory selects recording settings, not consensus behavior.
Reject any stage export containing signal-handler writes or asynchronous sampling
events. Verify both real-replica fixtures and recording settings before any further
timed run. The original one-matrix execution budget is exhausted; no automatic
timed repeat is authorized by this correction.

Run [41092901383](https://github.com/smartscity/HyperRaft/actions/runs/41092901383)
on `ca19cd63c0e2c16910346c9262c17f23836c8ec1` completed the measure and report jobs
successfully in 5 m 1 s total (measure 4 m 26 s, report 26 s). The fresh build,
50 Python policy tests, and both actual-replica fixtures passed. Both fixed-operation
fixtures correlated 128/128 requests. Preparation retained a clean post-fixture
source tree; all four timed cases completed without a timed retry.

The report correlates 11,338/11,338 HyperRaft and 7,596/7,596 JRaft successful
requests. Whole-request means are 113.000 / 165.140 ms. The largest internal
interval, commit dispatch to business Apply, averages 81.692 / 103.876 ms; this
includes native queueing/scheduling/read/decode and HyperRaft commit storage work.
It is not pure business-computation or exclusive CPU time. The paired chart marks
12 positions with mean/P50/P99, and the interpretation document opens the large
main-path interval into two additive stages.

See the [measured analysis and Mermaid flow](../benchmark/analysis/2026-10-31-normal-stages.md)
and [remote verification receipt](../benchmark/evidence/2026-10-31-normal-stages/remote/validation.json).
The chart was rendered and visually checked with actual measurements. Raw evidence
and generated statistics are retained together. The initial measurement is retained
but rejected for clean comparison; a corrected timed replacement remains NOT_RUN.
The report also retains `formalComparison=NOT_COMPARABLE`,
`baselineEstablished=false`. No production optimization, protocol, storage format,
public API, executor or state-ownership change was introduced. Existing native
durability and committed-Apply completion contracts remain in force. Full repository
integration and global inventory gates remain NOT_RUN for this benchmark-only task.

## Recording-isolation correction validation

The Benchmark module clean build passed with 58 standard test entries (57
executed, one opt-in fixture container skipped). The first combined invocation
then failed in the new fixture assertion because a JVM native thread can have a
null Java name. After making that assertion null-safe, the affected two real-replica
fixtures and installDist passed in 33 s. Production recording code was unchanged
from the clean module build. Both final fixtures correlate 128/128, with no
signal-handler events and no asynchronous sampling events. The recording-settings
test verifies explicitly enabled stages and absence of the asynchronous preset.
All 50 Python tests pass, including rejection of signal events, native dump files
and asynchronous sampling. The new gate rejects all four original recordings.

The named stage-recording factory retains the existing recorder's ownership,
bounds and close/export behavior. No new protocol mode, public API, thread pool,
production state owner or native JRaft algorithm was introduced. Architecture and
design-pattern review: PASS within this scope. General profile-based diagnostics
remain unchanged; this correction applies to the ordinary-write stage experiment.
Evidence: [recording-isolation validation](../benchmark/evidence/2026-10-31-normal-stages/local/recording-isolation-fix/validation.json).
Corrected timed replacement: NOT_RUN, pending authorization for one additional
bounded Actions matrix. The user-facing comparison remains unfinished until a
clean replacement passes or the user elects to retain the rejected observations.

## Resource-oriented report view

The follow-up requests clearer resource attribution in the final figure. Add an
offline, stateless SVG renderer owned by the report layer. Its input remains the
existing pooled stage distributions; it owns only drawing/layout, not trace data,
runtime state or causal inference. The existing report orchestrates this renderer
alongside the numerical chart. SVG primitives form the drawing; there is no need
for a protocol State, Strategy, Factory or new domain abstraction. The stable
input is the existing distribution schema, and the extension point is presentation.

Show a left/right resource flow with overlapping Leader-disk and replication
branches, native commit handoff, business CPU/heap work and completion polling.
Use consistent resource colors and explicit P99 labels. Network ACK latency is a
composite interval, disk-method elapsed time includes software costs, and heap-copy
elapsed time is not raw RAM latency. JVM/OS pauses are a cross-cutting possible
influence, not an additive stage or a proven explanation for every high P99.
Keep the rejected-run banner and distinguish observed signal interference from
unattributed tail causes. This is an offline reporting change; it does not authorize
or execute the pending corrected timed matrix.

Validation: 50 existing offline policy/report tests PASS, including XML parsing of
the new figure. Workflow YAML, document links and whitespace checks PASS; the
actual rejected-run figure was rendered and visually checked for legibility,
branch ordering and complete labels. The report artifact now retains the resource
SVG as well as the original numerical chart. Architecture/pattern review PASS:
presentation-only state remains local to the renderer. Java build and timed
Benchmark were NOT_RUN for this presentation change.

## Authorized corrected run and bilingual delivery

The user explicitly authorized one corrected rerun on 2026-10-31, retaining the
old report and delivering separate Chinese and English reports including figures.
This supersedes the pending-authorization marker for that one replacement matrix.
Run 41167409525 uses the already verified `d301fd7` source, stage-only recording v2,
the unchanged H/J/J/H workload and the existing 300-second execution budget.

Local report work is an offline presentation step after measurement. A bilingual
publisher owns two locale views of one validated summary; a translation catalog
owns figure text, while existing renderers retain layout and measured values.
No measurements, runtime objects, native algorithms or statistics are changed by
localization. Locale handling is presentation data, not a new protocol Strategy.
Preserve original report/evidence bytes and write replacement artifacts to a new
run-specific directory. Check both figure renderings and numerical parity before
committing the resulting report. No additional timed matrix is implied.

### Corrected result and delivery

Actions run [41167409525](https://github.com/smartscity/HyperRaft/actions/runs/41167409525)
completed both measure and report jobs successfully. The remote harness build and
fixed three-replica fixtures passed; both fixtures correlate 128/128 requests.
The measured matrix correlates 11,100 HyperRaft and 18,079 JRaft requests without
gaps. Stage-only recordings contain zero asynchronous sample events and zero
SIGUSR2-handler events, with no nonempty native diagnostic dump files. Recomputed
local statistics exactly match the downloaded Actions summary.

Whole-request mean/P50/P99 in milliseconds: HyperRaft
115.705/100.792/347.334; JRaft 70.676/61.321/382.872. HyperRaft has the higher mean
but lower P99 in this bounded run. The largest additive mean gap is native commit
dispatch to business Apply: 79.688 versus 48.499 ms. This locates an interval;
it does not prove that GC, disk, or any single scheduler caused the difference.
The run remains `formalComparison=NOT_COMPARABLE`, `baselineEstablished=false`.

Deliverables: [Chinese](../benchmark/analysis/2026-10-31-normal-stages-rerun/report.zh-CN.md)
and [English](../benchmark/analysis/2026-10-31-normal-stages-rerun/report.en.md),
each with localized resource-flow and stage-comparison SVG/PNG figures and Mermaid.
Old report/evidence files remain byte-preserved. New archives, source hashes,
hardware, receipt, observations and validation live in
[corrected evidence](../benchmark/evidence/2026-10-31-normal-stages/corrected-41167409525/validation.json).

Offline Python suite: 52 tests PASS, zero failures/skips. Added regressions check
numeric and geometry parity, unknown-label rejection, old/incomplete evidence
rejection and refusal to overwrite an existing report directory. Four figures
were rendered and visually inspected. Architecture/design-pattern review PASS:
stateless locale/presentation functions do not own runtime state or change any
protocol, durability, success, or statistics contract. Local Java build/tests
were NOT_RUN for this presentation-only change; remote build/fixture evidence
is explicitly bound to measured source `d301fd7`. No second rerun was dispatched.
