# Remote correctness passed; diagnostic qualification corrected

Run: https://github.com/smartscity/HyperRaft/actions/runs/43603656916

Source: `fa8b267c1626a66b82797247d13a9113df4c5f7f`. Workflow: **FAIL before timing**.
Fresh full clean build/native fixtures PASS (19m16s), Python 344 PASS, mapped gates 153/153 PASS.
All seven complete HyperRaft runtimes and JRaft passed their 128-request basic qualification.
The subsequent deeper reducer rejected an initial observation gap; all 96 timed cases were skipped.

## Actual cause and correction

The a2 fixture has three requests, each with 3.146152 ms before the first observed
window state. The notice fixture has six, each with 1.261898 ms. The preceding
window state was not recorded. This is not proof of a full window or an idle thread.

An explicit new-experiment option retains those prefix intervals as UNKNOWN.
Later states are never backfilled. Entirely missing peers/queue probes, absent
independent gate checks, truncated recordings and nonclosing intervals still fail.
Historical strict defaults are unchanged. Known/unknown observation coverage closes
for every request; different coverage domains overlap and cannot be added.

## Verification of the correction

69 focused and 353 complete Python tests PASS. All eight **original remote**
128-request cohorts pass the complete checkpoint validator after the correction,
including native options, raw timelines, send/ACK, actual publication, delivery
barriers and retirement operations. No new timed execution and no Java change.

The full job log was recovered with ETag/range/length checks; archive END, SHA and
361 original file hashes verified. The log is 218,539,632 bytes; the raw tree is
1,711,602,155 bytes. Recovery is **RESTORED_GATE_FAILURE_NOT_RUN**. Raw evidence is
retained at `/tmp/hyperraft-write-performance-recovery-43603656916/raw`; the original
GitHub job log and checked archive permit recovery without artifact storage.
Download/restore receipts, failure excerpt, JUnit per-file hashes and corrected
reductions are retained here. A new Actions run remains necessary for performance.
