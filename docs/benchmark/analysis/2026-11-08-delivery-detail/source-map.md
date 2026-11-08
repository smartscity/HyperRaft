# Source and timing boundaries

- [PendingWrites](../../../../hyperraft-server/src/main/java/io/hyperraft/server/write/PendingWrites.java): `admit` reserves credit, invokes the receipt factory, then records deadline/metrics/subscription. The old clipped 1.1 method-self bucket ends at SERVER_SUBMIT inside that factory; it does not include all later statements of the complete invocation. `finish` preserves seven ordered operations, each observed separately.
- [GroupWrites](../../../../hyperraft-server/src/main/java/io/hyperraft/server/write/GroupWrites.java): the WRITE_RESULT_RESERVE span brackets `apply.reserveWrite` before append, with the same request identity and eligibility predicate.
- [PendingApplyResults](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/PendingApplyResults.java): result ledger, bounded credits and exact release. Construction prepares result types; it does not reserve credit or apply a command.
- [WriteApplication](../../../../hyperraft-runtime/src/main/java/io/hyperraft/runtime/state/WriteApplication.java): initializes notification and enum types at owner construction. Encoding, publication, original eligibility, byte-copy and terminal state behavior remain unchanged.
- [ClientObservation](../../../../hyperraft-observability/src/main/java/io/hyperraft/observability/metric/ClientObservation.java): binds a static decrement function before constructing its disabled singleton. AtomicLong CAS update and zero floor are unchanged.
- [WriteCompletionTracker](../../../../hyperraft-server/src/main/java/io/hyperraft/server/write/WriteCompletionTracker.java): invokes the existing pure status classifier at construction to prepare the compiler enum-switch table. Success still requires the original receipt outcome checks; classification alone sends no response.
- [WriteReceipt](../../../../hyperraft-server/src/main/java/io/hyperraft/server/write/WriteReceipt.java): closes result/notice registrations, then creates a delivery task. Diagnostic scopes only carry identity; no result payload or protocol state is retained in probes.
- [AtomicWriteStageAgent](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/diagnostics/AtomicWriteStageAgent.java): finite original method/callback advice. Synthetic method exclusion is disabled only within the selected plan; bootstrap/type exclusions remain. The underlying [Byte Buddy documentation](https://github.com/raphw/byte-buddy/blob/master/byte-buddy-dep/src/main/java/net/bytebuddy/ByteBuddy.java) explains the synthetic default.
- [Focused reducer](../../../../scripts/benchmark/normal_delivery_analysis.py): exact request-relative segment union, same-thread exclusive partitions, strict original callback presence, complete-call CPU and separate JVM overlays. Hidden lambda ClassLoad events are not assumed available.
- [Matrix](../../../../scripts/benchmark/normal_delivery_matrix.py): pinned P/D, candidate S, rotated 36-case plan, aligned settings and independent source/binary/history checks.
- [Previous notification source map](../2026-11-08-notification/source-map.md): unchanged Apply-publication/term/failure/RPC semantics and pinned JRaft mechanisms.

JRaft's native task closure returns actual encoded account results after FSM Apply.
Its child boundaries do not correspond to H's receipt ledger. No independent
J receipt-retirement timing is invented. JDK Future internals remain uninstrumented;
callback advice exposes application boundaries, not every internal CAS or allocation.

The final candidate also fixes a post-work Matrix fleet validation race, outside
the NormalSingleWriteCase timed path. HyperRaftMatrixFleet now holds one immutable
history reference for each scan, as the JRaft matrix verifier already did. The
[failed prerequisite and deterministic regression evidence](../../evidence/2026-11-08-delivery-detail/failed-42497328987/README.md)
remain separate from the successful run and cannot be counted as timed samples.
