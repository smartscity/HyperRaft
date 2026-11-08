# Completed measurement and corrected qualification

Measured source: `951fedbf1fc44506e6f0c38d25b5045183e83ac4`.

[Actions 42499864129](https://github.com/smartscity/HyperRaft/actions/runs/42499864129)
completed the Java 21 clean build, explicit native diagnostic tests and all 36
independent first-write measurements. Its final conclusion is **failure**: the
original offline qualifier incorrectly required an event for a JDK class that can
load before recording. This conclusion is preserved, not relabeled.

[Actions 42502363093](https://github.com/smartscity/HyperRaft/actions/runs/42502363093)
is **success**. It checks the original artifact identity, restricted source diff,
all original prerequisites, 142 Python checks and the corrected reduction. It
executes **zero new timed requests**. All 36 samples and 18 diagnostic traces pass.
An independent local reduction is byte-identical to this hosted summary.

- [Artifact identities and hashes](artifact.json)
- [807 registered / 802 passed / 5 conditional skips / zero failures](test-counts.json)
- [153 passing correctness and architecture gates](gate-results.md)
- [36-process receipt, 343.124 seconds](receipt.json)
- [Pinned measurement manifest](manifest.json)
- [Read-only qualification receipt](qualification.json)
- [Original job log](job.log) and [qualification log](qualification-job.log)
- [Bilingual report and full source references](../../../analysis/2026-11-08-delivery-detail/README.en.md)

The 185 original JUnit XML files remain under `tests/`, preserving raw failures,
skips, counts and timestamps. Earlier failed prerequisite evidence is retained in
[failed-42497328987](../failed-42497328987/README.md); no timed case ran there.

The original artifact is 139,476,722 bytes, SHA-256
`4b0c2caceea7cbcf02e200fb1298ac0ea81fa8c6e2578c902e0132fe388a9d00`.
The corrected qualification artifact is 729,734 bytes, SHA-256
`f2d5735d28ea1bbbd7c75f0152a204d852eefc8526b74d461560d64ae64145fa`.
GitHub artifact retention is 90 days. Raw ZIP and extracted measurement files are
also retained locally at `/tmp/hyperraft-delivery-42499864129.zip` and
`/tmp/hyperraft-delivery-42499864129/`. The report preserves the complete reduced
36-sample data, exact method partitions and relevant pause/callback evidence.

These hosted, same-JVM, three-trial first writes are not a capacity, throughput,
P99 or distributed-failure performance baseline. Commit/Apply/failure behavior
is covered by the prerequisite tests; passing tests are not a protocol proof.
