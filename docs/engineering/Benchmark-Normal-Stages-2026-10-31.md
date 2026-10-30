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
Remote timed execution remains pending at this implementation checkpoint.


## Initial remote preparation failure

Run [41091635079](https://github.com/smartscity/HyperRaft/actions/runs/41091635079)
on `0acf1d7` passed the fresh build, both real-replica fixtures and 128/128
correlation per engine. The clean-source preflight then rejected the working tree
before launching the first timed JVM. Timed Benchmark: NOT_RUN. The initial
artifact digest was verified; raw evidence is retained in
[initial-preflight](../benchmark/evidence/2026-10-31-normal-stages/initial-preflight/status.json).

The initial artifact confirms a clean tree before the fixtures, but did not retain
the post-fixture dirty file list. Local execution exposed JRaft native signal dumps
in the source working directory. The pinned binary supports explicit diagnostic
output-directory properties; fixtures now route those dumps under build output,
and measured JVMs route them under the artifact root. Source cleanliness is still
mandatory; a post-fixture status file and preflight status are now retained rather
than weakening or ignoring the check. This is a preparation fix, not a performance
optimization or a rerun of measured samples.
