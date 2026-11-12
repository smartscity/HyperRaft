# Admission probe schema v2

Status: IMPLEMENTED; Python and current-runtime native qualification PASS.
Complete historical-runtime/current-harness qualification remains NOT RUN pending
the final comparison matrix.
This is an opt-in Benchmark observation change, not a production protocol change
or a timed performance result. It supports the authorized staged write-pipeline
review without changing positions 1–12 or overwriting historical artifacts.

## Problem and boundaries

The legacy `MAILBOX_DRAIN` marker is emitted once per request by exit advice on
`AppendMailbox.drain`. Reflection, account-ID decoding and event publication for
preceding requests shift later markers in the same batch. Consequently the old
`mailboxResidence` span includes offer/drain execution and observation, as well as
actual queue residence. It is not exclusive queue waiting, lock wait or CPU time.

The new advice captures `System.nanoTime()` as its first exit action, before any
per-request observation. Every request returned by that invocation records that
same value. The timestamp still follows the real mailbox drain; it does not claim
the exact ring extraction instruction, eliminate all observer effects or prove
that a scheduling pause inside a call was CPU execution.

## Object ownership and patterns

| Owner | Responsibility / lifetime |
|---|---|
| `AdmissionStageAgent` | Installs existing method-boundary advice, captures the common batch timestamp, and reads scalar account identity. |
| `ClassValue<Method>` in the agent | Caches the payload accessor per request class; owns no requests and does not retain obsolete runtime class loaders. |
| `AccountStageTrace.StageEvent` | Owns one immutable-in-use recorded observation. Adds two diagnostic fields, with no network or persisted-log schema change. |
| `normal_admission_analysis` | Qualifies schema, identity, order, batch ownership and alternative partitions. |
| `normal_atomic_analysis` | Preserves old cold-write regions and attaches the separately qualified admission views. |

Reuse Observer/Decorator advice and the existing JFR Adapter. No new State,
Strategy, Factory or Builder hierarchy is needed: there is one observation
algorithm, and old/new schemas are decoding contracts rather than runtime product
modes. The metadata cache is lifecycle-owned by ClassValue instead of an unbounded
request registry. No Core/Runtime state, queue, executor, public production API,
wire type or persistence format changes. Failed reflection emits
`ADMISSION_PROBE_FAILED`; it cannot authorize or alter protocol progress.

## Schema and compatibility

The original `SERVER_SUBMIT`, `MAILBOX_OFFER`, `MAILBOX_DRAIN` stages and their
`startNanos`/`endNanos` meanings remain. Version 2 adds fields to those existing
AccountStage events; it does not double the number of per-request events:

- `admissionSchema = 2` on all three admission stages.
- `batchDrainedNanos` is the shared exit timestamp on `MAILBOX_DRAIN`, zero on
  the other admission stages.
- Other AccountStage types retain default zero values for these unused fields.
- The existing generic JFR exporter retains both fields.
- Historical artifacts with absent/zero schema fields decode as schema 1. A
  partial/mixed/unknown declaration fails instead of silently falling back.
- Schema 2 requires every request's batch field, original three markers,
  reservation index, exact one-batch coverage and the same Java thread ID as its
  `RESERVED` batch. All requests in that reservation batch must share a timestamp.
- The common current harness must instrument complete before/current runtime
  distributions; baseline binaries must not be replaced with just one Runtime JAR.

## Reducer output and arithmetic

`schemaVersion` identifies the decoded schema. Existing `spans` retain the old
four-position partition. Schema 2 additionally emits `correctedSpans`:

1. `driverToRuntime`: request start → server submit marker.
2. `serverToOffer`: server submit → legacy offer marker.
3. `offerToBatchDrain`: offer marker → common batch-drain timestamp.
4. `batchDrainToReserved`: common timestamp → original reservation boundary.

Each view separately sums exactly to original position 1 for each request.
`drainMarkerLag` is legacy per-request drain marker minus the common timestamp.
It explains the boundary difference, not a CPU cost or a prediction of agent-free
savings. It must not be added to either complete partition. It moves from the
legacy residence segment into the corrected post-drain segment; the request's
parent duration remains unchanged. Cold atomic output exposes the same data as
`admissionBoundaries`, while its original numbered `regions` remain unchanged.

## Qualification

- Python contracts cover legacy decoding, unchanged legacy values, alternative
  parent closure, per-batch common time, missing/invalid/new fields, mixed schema,
  duplicate batches, missing coverage and mismatched thread ownership.
- A focused real-JFR unit test checks one supplied batch timestamp on multiple
  original markers. A malformed request shape must emit an invalid observation
  without changing caller execution.
- `NormalStageTest` verifies every real HyperRaft admission marker's schema and
  correlates all 128 native requests with real reservation batches and owner IDs.
  Existing real JRaft history and timeline checks remain unchanged.
- Native current-runtime, cold-write and complete historical-runtime/common-
  harness results are recorded below once executed. No timed sample is needed to
  qualify the diagnostic contract.

Architecture and pattern review: state remains inside the observer and reducer;
no production owner expands, no protocol branch changes, and no request objects
are retained beyond the observed call. Extra event fields and cached metadata
are explicit. The new subview does not replace or shorten the original parent
measurement. Observer effects remain part of diagnostic evidence.

## Executed evidence

Evidence: [probe gate](../benchmark/evidence/2026-11-12-five-stages/probes/gate.json).

- Python contract suite: **155 PASS**, no failures.
- Java/native gate: **15 PASS**, no failures/errors/skips: 2 admission observer,
  6 normal-stage/storage-read, and 7 single-write/readiness/atomic tests.
- Benchmark application `installDist`: **BUILD SUCCESSFUL** in the same invocation.
- Actual exported native fixtures reduced successfully: 128 requests for each
  engine; cold and class-preload single writes for each engine. All HyperRaft
  admission views declare schema 2 and pass complete batch/owner qualification.
- Three historical HyperRaft cold fixtures from run `43063882810` decode as
  schema 1. Removing the new `admissionBoundaries` output yields the exact
  previously stored atomic output for each fixture. This is historical-artifact
  compatibility, not old-runtime/current-harness execution evidence.
- Timed Benchmark: **NOT RUN** by this probe task. Native fixture timings are
  correctness evidence only and are not reported as performance improvements.

The native gate used stage-2 production source (subsequently committed as
`ac5871f`) and the probe source hashes captured in the gate. The final common
harness still needs the complete pinned before-runtime distribution, so that
new instrumentation is not compared against historical probe boundaries.
