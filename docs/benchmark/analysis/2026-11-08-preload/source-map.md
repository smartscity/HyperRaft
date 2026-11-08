# Source and evidence map

Measured candidate: `d81961d81de8a19d311ec6aa37c10ba0752aea73`.
Production and Java harness match full-gate source `e271510`; only the offline
request-scope reducer, dispatch and documentation changed between those commits.
Control `674ec3a` matches the previous atomic report's Java/runtime implementation.

| Responsibility | Source | Evidence / limit |
|---|---|---|
| Runtime default initialization | [ReplicaWritePreparation](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaWritePreparation.java), [ReplicaAssembler](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/ReplicaAssembler.java) | Assembly prepares four owned types before recovery/admission; no business command |
| Application initialization, both engines | [AccountComputation](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountComputation.java), [AccountStateMachine](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/account/AccountStateMachine.java) | Constructor preparation, not a generic Runtime loader for arbitrary applications |
| Explicit B catalog | [FirstWritePreload](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/FirstWritePreload.java) | Finite 34 H / 30 J types; not all classes, lambdas or JIT code |
| Native receipt and startup bounds | [NormalSingleWriteCase](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/NormalSingleWriteCase.java), [NormalSingleWriteTest](../../../../hyperraft-benchmark/src/test/java/io/hyperraft/benchmark/NormalSingleWriteTest.java) | Empty histories, no earlier calculation, exactly one request and converged replicas |
| A/S/B schedule and independent validation | [normal_preload.py](../../../../scripts/benchmark/normal_preload.py) | 36 requests, fixed control and JAR identities, no automatic retry |
| Request versus lifecycle send ownership | [normal_single_analysis.py](../../../../scripts/benchmark/normal_single_analysis.py) | Later unbound higher-index sends are retained separately; in-request changes and target replays remain rejectable |
| Positions 1–12 and JRaft 1.4.1 paths | [Previous source map](../2026-11-08-atomic-write/source-map.md) | Timing endpoints and underlying protocols unchanged; do not treat unmatched J markers as zero |
| Startup placement | [startup-evidence.json](startup-evidence.json) | JFR loading ends before readiness beyond measured alignment uncertainty in S/B |
| Scope and architecture review | [Startup preparation design](../../../engineering/Normal-Write-Startup-Preparation-2026-11-08.md) | No state/queue/thread/protocol/format expansion; optional catalog stays in Benchmark |

Report generators preserve the old sources. The leaf renderer only adapts hidden
JVM class names for readability; SVG export disables HTML labels so raster/native
exports contain the same text as the browser view. Timings remain receipt-derived.
