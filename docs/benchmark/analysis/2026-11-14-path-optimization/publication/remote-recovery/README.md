# Remote measurement evidence recovered from the complete job log

Run [43479903307](https://github.com/smartscity/HyperRaft/actions/runs/43479903307), source `cc881fb07940fc1566e9311b902b2c4e404bca7a`, job `132073387290`, completed successfully. This directory preserves transport, provenance and correctness evidence. Performance acceptance is determined separately from the raw populations; a green workflow does not establish the 2× target.

The selected mode was `artifactRequested=false`, `logBackupRequired=true`: the artifact-upload step and synthetic-delivery job were correctly skipped. The complete main job log was downloaded directly with 31 bounded ETag-checked ranges, without retries. No run was automatically repeated, cancelled or deleted by the monitor.

| Evidence | Verified result |
|---|---|
| Complete original job log | 257,963,487 bytes; SHA-256 `9ae45283d48e3de374549e2c45894a9e1a39f0aee2b31f2b272a1d0e27eb9434` |
| Transport | 1 BEGIN, 482 FILE frames, 15,583 CHUNK frames and 1 complete END; every frame/archive/file digest passed |
| Compressed archive | 191,481,168 bytes; SHA-256 `f8b74eb5471d5467f2a2a234a7402baa9a5dafd5917cd11d97d76ca6d34e1245` |
| Restored files | 482 files, 2,155,411,794 raw bytes; original measurement/cold manifests independently rehashed, 206 + 56 entries |
| Case execution | 36 steady + 12 independent cold cases, all exit 0; combined case wall time 777.733 seconds within the explicit 4,200-second budget |
| Regular JUnit `test` | 888 records: 883 passed, 5 skipped, 0 failures, 0 errors |
| Native `normalStageTest` | 6 passed, 0 failures/errors/skips |
| Native `singleWriteTest` | 7 passed, 0 failures/errors/skips |
| All JUnit tasks | 901 execution records in 201 XML files: 896 passed, 5 skipped; this is not a count of unique methods across tasks |
| Python / clean build | 236 passed; clean build succeeded in 17m45s |
| Gate inventory | 153/153 PASS; FAIL=0, MISSING_TEST=0, MISCLASSIFIED=0 |

`correctness-summary.json` includes task/module totals, all XML paths and hashes, explicit skipped test names, and exact job-log evidence lines. `gate-results.md` is the unmodified remote correctness-prerequisite report: its historical `Benchmark: NOT RUN` line describes when that gate was generated, before the timed steps. It is not a statement that later measurement did not run.

The immutable original log, Range parts and full raw files remain at `/tmp/hyperraft-path-recovery-43479903307/`; they are deliberately excluded from this repository directory. Restore output is `/tmp/hyperraft-path-recovery-43479903307/raw`. Reproduction uses `python3 -B scripts/benchmark/evidence_log_archive.py restore --log /tmp/hyperraft-path-recovery-43479903307/job-ranged.log --output NEW_EMPTY_OUTPUT_DIRECTORY`.

`restore-receipt.json` records original hashes at restoration. Subsequent local numerical revalidation can regenerate derived summaries; its evidence and performance verdict belong to the main publication, outside this transport receipt. Historical failed export and synthetic recovery preflight evidence are preserved in their existing directories.
