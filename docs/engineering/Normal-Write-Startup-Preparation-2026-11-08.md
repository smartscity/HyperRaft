# Startup preparation and symmetric preload comparison

The user authorizes B (both engines preload classes without business writes),
probe-free controls, an Actions comparison with cold first writes, preserved
bilingual twelve-position reports, and default HyperRaft startup preparation.
This changes initialization timing, not the Raft algorithm or success contract.

## Ownership and patterns

| Owner | Responsibility | Pattern decision |
|---|---|---|
| ReplicaWritePreparation | Initialize a finite, compile-time list of runtime-owned first-append value/work types during assembly | Reuse Factory/Assembler lifecycle; no state, pools, public API or benchmark dependency |
| AccountStateMachine / AccountComputation | Prepare application-owned computation types during account application construction, identically for H/J | Application initialization; Runtime must not load arbitrary application classes |
| FirstWritePreload | Explicit benchmark-only B catalog, with engine-specific classes and common account/codec classes | Immutable preparation plan / Value Object receipt; reflection is confined to the experiment |
| NormalSingleWriteCase | Record startup/preload boundaries, retain empty history and one measured request | Existing case orchestration / Observer |
| Offline matrix | Compare pinned old cold binary, candidate default startup, and candidate explicit B | Existing runner/reducer adapters; source and JAR identity per case |

No State/Strategy hierarchy is needed for production: preparation is unconditional
and JVM class initialization is once per classloader. No production feature flag,
generic classpath scan, fake command, application call, disk write or new thread.
Initialization/linkage failure fails assembly before client admission. Existing
work items retain outside-lock dispatch and terminal failure ownership.

Default preparation is intentionally bounded: the known first-use append carrier,
work item and reservation/replication-plan types. This does not promise all JVM
classes, lambdas, JIT code, user state machines or native libraries are warm.
The account example's startup initializes its own computation/model types; that
change belongs to the application and applies to both engines, not to Core.

## Comparison and acceptance

- A: pinned 674ec3a (same runtime/harness as the old atomic report), original cold.
- S: candidate with its unconditional production/application startup preparation,
  no explicit B preload. This measures the requested default behavior.
- B: candidate plus symmetric finite class initialization before fleet creation,
  for both engines. No encode/prepare/apply calls or business writes are used.
- 3 variants × 2 engines × 2 probe profiles × 3 independent trials = 36 requests.
  Alternate engine and rotate variant ordering; fresh JVM/fleet/files each time.
  Existing matched window 1, batch 32/48 KiB, SHARED and sync settings remain.
- One sequential Actions matrix, hard 600-second measurement budget and 90-second
  child bounds; expected 6–9 minutes. No automatic retry. Build/gates precede
  timing; preserve failure evidence. Hosted/single-machine/cold limits remain.
- Record total in-process startup-to-ready, explicit preload and unchanged request
  E2E separately. The old binary lacks the new startup markers: report N/A rather
  than inventing historical startup time. Do not add overlapping timings.
- Fresh full build/integration/gate checks are required because Runtime changes.
  Native fixtures cover S and B for both engines; empty business histories,
  zero preparation/application calls before issuance, complete replica agreement,
  exactly one request/index, no class initialization crossing the measured request
  for the specifically prepared classes, and all original stage sums remain.
- Keep old reports immutable; report per-trial 1.4, 3 and E2E changes against A
  on the same runner, plus default S versus explicit B. Report regressions and
  uncertainty; no promise that initialization removes the full JRaft gap.

## Architecture review scope

No existing runtime mutable fields or dispatch branches are added. Preparation
is owned by assembly and application construction, before acceptance/recovery
execution as appropriate. No changes to durable data, log ordering, capacities,
term transitions, callback outcomes or shutdown ownership are intended.

## Local qualification

Java 21 Runtime tests: 163 passed, zero failures/skips. Native first-write and
observer/readiness tests: 7 passed, including S/B on both engines. The native
gate checks that recorded loading of Appends/AccountComputation finishes before
readiness, and that no earlier business calculation occurs. All four fixture
reductions pass empty-history, preparation timing and parent/leaf closure checks.
Python suite: 132 passed. Distribution build passed; full clean build and complete
production gate evaluation are delegated to this task's fresh Actions job.

Final architecture review: two runtime changes (a preparation owner plus one
assembly call), no mutable fields or branches added to existing production
classes. Reuse assembly and application construction; no generic lifecycle API,
Strategy, worker, protocol state or registry is introduced. Class-only B may
perform classloader/native-library initialization internally; it performs no
business request or application/log mutation. Remaining lambda/JIT/native cold
work is not claimed to be eliminated.

## Download-only failure and corrected dispatch

Run 42465217105 at 377f07b passed 132 Python tests, then failed downloading the
Gradle 8.14.5 distribution at the wrapper's 10-second network timeout. No Java
tests or timed samples started. Preserve artifact 13611790581, SHA-256
`75402d4eedd3aebe9c54c095c51bc4bd8b201cdff5645688f338294025d39cb7`.
Revision 2 bootstraps the same wrapper distribution with a 60-second network
timeout, then restores the exact wrapper properties bytes before builds. It has
no download retry loop and changes no compiled input, runtime or measurement
option. The corrected dispatch still requires all fresh gates before timing.

Revision 2 run 42465487474 failed before tests: the distribution redirect returned
HTTP 504, so increasing timeout did not address the server failure. Artifact
13610879383 SHA-256 is
`354a54c319848e4fb3b6d32f3449ce66985d72474810d7d179e8b40e5aaaf39b`.
Revision 3 downloads the exact official release asset 414346820 through GitHub's
release API and checks official SHA-256
`6f74b601422d6d6fc4e1f9a1ab6522f642c2fdcbc15ae33ebd30ba3d7198e854`
before placing it in the wrapper cache. Wrapper properties remain byte-identical;
no Gradle version, source, dependency or timing option changes. Download is bounded
at 300 seconds with no automatic retry, outside the 600-second measurement budget.

## Request-scoped send ownership correction

Run 42466112398 at e271510 passed the fresh clean build, 153/153 gates,
198 integration tests and native S/B fixtures. JUnit registered 783 standard cases
(778 passed, five conditional native placeholders skipped), plus six normal-stage
and seven single-write native cases passed; zero failures/errors. Python: 132.
The timed matrix stopped after 20/36 cases because the old cold JRaft trace also
recorded a later new-leader send: request index 2 completed at 35.767164 ms, final
snapshot remained term 1 / index 2 on all replicas, while another node sent index 3
at 94.439 ms. The recorder closes after the fleet, so lifecycle work remains visible.
This is later higher-index activity, not this request's leader or measured work.

The single-write reducer now separates only unbound SEND/SENT events strictly
after request completion whose first index is higher than the sole request index.
It preserves those raw events and lists them in the summary. All in-request sends,
later sends covering the request index, unknown/lower indexes, bound business events,
and storage failures remain. Existing before/after leader, term, exact-once and
three-replica convergence gates remain mandatory. General sustained-load correlation
is unchanged. Regression tests cover both accepted exclusions and retained rejection
conditions; all 134 Python tests pass. The affected raw sample now closes all atomic
partitions with one documented exclusion; the incomplete matrix is not a final result.

Revision 4 reruns all 36 cases, never combines samples across runs. It inherits the
completed e271510 full gate only after verifying the exact artifact SHA-256, source,
clean state, JUnit counts and 153 gate results, and asserting that no production,
Java harness or build input changed. It reruns Python and both native task gates.
Only offline correlation, dispatch and documentation change, so another full Java
suite is not presented as fresh. Artifact 13612167613 SHA-256:
`6c876204d7420dc57f9d48bb3134838c4bec4dd5819b9a9f89f8f0b3252e7fa0`.

## Completed comparison and acceptance outcome

Final run 42468333347 at d81961d succeeded: all 36 requests and 18 atomic traces,
396.776913 seconds for the timed matrix, independent remote and local reductions
identical. Artifact 13612971683 is 117760711 bytes, SHA-256
`88cbc5d9aac398bb063082e6b13dba69c87e73a3007e1dfefb912a03e711f73d`.
Fresh 134 Python and 13 native tests pass; the e271510 full clean build and 153
full gates are inherited only after unchanged-source and pinned-artifact checks.

Named Runtime/account initialization before readiness: PASS in all S/B diagnostic
trials, without business warmup. H diagnostic means: 1.4 A/S/B =
17.772/2.509/0.648 ms; position 3 = 31.988/3.378/2.672 ms.
Probe-free H means = 52.163/54.626/41.579 ms; J = 20.059/17.771/14.730 ms.
Default S has an observed +4.72% H mean regression; stable real first-write gain
is NOT_VERIFIED. B's observed H mean improvement is 20.29%, with one trial slower
and H still 2.82 times J. Neither default parity nor a universal speedup is claimed.
The remaining task-carrier and codec first-use initialization, handoff/polling and
commit-file dependencies are documented as separate NOT RUN candidates.

Reports preserve every old artifact, all twelve positions, complete leaf indexes,
per-trial data, startup costs and bilingual diagrams. All 94 SVGs render, exported
Mermaid labels are portable SVG text, local links and English-language checks pass.
Architecture/design-pattern review remains PASS: no additional production change
since the initial bounded preparation; the follow-up fix is offline request-scope
ownership, with original raw events and strict leader/term/history checks retained.

- [Chinese report](../benchmark/analysis/2026-11-08-preload/README.zh-CN.md)
- [English report](../benchmark/analysis/2026-11-08-preload/README.en.md)
- [Verification receipt](../benchmark/evidence/2026-11-08-preload/42468333347/validation.json)
