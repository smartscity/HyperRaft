# Failed correctness prerequisite — preserved, no timed samples

[Actions 42497328987](https://github.com/smartscity/HyperRaft/actions/runs/42497328987),
source `a12b13766907e2907747416e0db499e9bcae926b`, failed the full build:
806 executions, 800 passed, 1 failed, 5 conditional native placeholders skipped.
All 202 integration cases and explicit native fixtures passed. Python: 140 passed.
The gate-rendering and timed steps did not run. No performance sample is reused.

Failure: `NormalMatrixTest.nativeReplicationWindowsPreserveCompleteHistory`,
window 4, `MatrixAccountFleet.verifyHistory`: `matrix history mismatch`.
The original message did not identify which field/replica differed, so the
exclusive cause of this hosted occurrence remains UNKNOWN.

The unchanged four window cases pass locally. Source review identified a separate,
concrete verifier race: the HyperRaft fleet compared each replica against a new
read of replica zero, allowing old/old/new snapshots to each match a reference
that advanced during the scan. The deterministic moving-reference test fails the
original comparison and passes a fixed immutable reference. JRaft already holds
one reference per scan. The fix retains all history/count assertions, changes no
production or request-completion behavior, and adds actual mismatch fields to
future failures. Passing the new regression does not retroactively prove the
exclusive cause of this old, underspecified failure.

Original job log and all 185 JUnit XML files are retained. Artifact identity is in
[artifact.json](artifact.json); the independently verified original ZIP remains
`/tmp/hyperraft-delivery-failed-42497328987.zip`. SHA-256:
`31266d10ba62488abd660fae23f7d9b1db1a74e2b80f0436284eb3a4c7433754`.

A fresh full prerequisite is required before the authorized 36-case experiment.
