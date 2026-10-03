# Gate results for 2026-10-03

Gate status in the inventory is lifecycle, not pass/fail. These are the commands actually executed on this working tree, with JDK 21 supplied through `JAVA_HOME`. The benchmark module was not included or run.

| Command | Result | Scope |
|---|---|---|
| `./gradlew clean build` | PASS, 53 tasks in 7m; 137 non-benchmark tests reported zero failures | Snapshot before `ReplicaInboxBackpressureTest` and the last acceptance additions; integration module had 98 tests |
| `./gradlew :hyperraft-integration-test:test --tests io.hyperraft.integration.RaftSemanticAcceptanceTest --tests io.hyperraft.integration.AeronDisciplineAcceptanceTest` | PASS, 7/7 | Current integration source: five real-Aeron semantic and two Aeron discipline cases |
| `./gradlew :hyperraft-runtime:test --tests io.hyperraft.runtime.architecture.ArchitectureBoundaryTest` | PASS, 1/1 | Fast module dependency boundary gate |
| `./gradlew :hyperraft-replication:test --tests io.hyperraft.replication.ReplicationSafetyTest` | PASS | Focused replication rule tests, including the new follower commit cap and non-regression case |
| `./gradlew :hyperraft-runtime:test --tests io.hyperraft.runtime.replica.ReplicaInboxBackpressureTest` | **FAIL**, 1/1 | Expected explicit inbound overload was not reported |
| `./gradlew :hyperraft-runtime:test --tests io.hyperraft.runtime.architecture.ArchitectureBoundaryTest --tests io.hyperraft.runtime.replica.ReplicaInboxBackpressureTest` | **FAIL**, 1/2 | Current fast architecture snapshot: module boundary passed; inbound overload failed |

## Failing gate: HR-BOUND-001

- **Expected:** after the 4,096-slot peer inbox is full, the next eligible peer message receives explicit `BACKPRESSURE` or another documented failure path. Accepted correctness-critical work must not silently disappear.
- **Actual:** `ReplicaInbox.receive` returns normally; its `messages.offer(message)` result is ignored. The targeted JUnit assertion failed at `ReplicaInboxBackpressureTest.java:41` with “expected RuntimeFailure to be thrown, but nothing was thrown.”
- **Reference:** [inventory HR-BOUND-001](reference-test-inventory.md) derives from HyperRaft's bounded-resource and no-silent-loss goals; Aeron failed-offer handling is documented in [A1/A4](reference-sources.md).
- **Reproduction:** targeted command above. No production code was changed to make this test pass.

This is a demonstrated production gap, not a harness defect. A full `clean build` after adding this failing gate is expected to be red until the production contract is resolved. Other `MISSING` inventory rows are unverified, not passing. Passing tests do not prove protocol correctness beyond their scenarios.

Inventory snapshot: 109 distinct gates (72 active, 25 future, 12 architecture). Fourteen active or architecture rows still have no mapped executable evidence, including three that need deterministic packet faults. A mapped test is not a blanket proof of the entire protocol.
