# Publication and independent verification / 发布与独立复验

[Chinese report](../README.zh-CN.md) · [English report](../README.en.md) ·
[Actions 43479903307](https://github.com/smartscity/HyperRaft/actions/runs/43479903307)

本轮测量与正确性验证完成，但 **2 倍性能目标 NOT_MET**。最终候选在两种固定负载下的 Mean、P99 均高于 JRaft；没有将工作流成功写成性能达标。

Measurement and correctness checks completed; **the 2× performance target is NOT_MET**. Both fixed workloads miss Mean ≤ half of matched JRaft and P99 ≤ JRaft. The candidate remains an experiment, not an adopted performance improvement.

## Source and execution

- Common measured source: `cc881fb07940fc1566e9311b902b2c4e404bca7a`; final production checkpoint: `711a1a799b8a726dd10f7061b4d51ab0ad0708dd`.
- Three complete HyperRaft checkpoints plus matched JRaft 1.4.1, concurrency 64, W1 per peer, 32 entries / 49,152 bytes per RPC, actual account Apply result; 36 steady and 12 cold cases.
- Fresh Java 21 clean build: PASS, 17m45s; 901 JUnit execution records, 896 passed, five ordinary-task native skips, zero failed/errors. Dedicated native tasks passed 6/6 and 7/7. Integration: 203/203; Runtime: 224/224.
- Python: 236/236; ACTIVE 131/131; ARCHITECTURE 22/22; MISSING_TEST=0. These checks do not prove all possible Raft failure schedules.
- [Actual run, export mode and correctness evidence](remote-recovery/README.md); [JUnit details](remote-recovery/correctness-summary.json).
- [First run and failed artifact export](remote-attempt-1/README.md) are retained unchanged. No artifact deletion or automatic timed retry occurred.

## Raw reconstruction and numerical checks

- Required log export succeeded with artifact upload explicitly disabled. This is not a claim that a GitHub artifact was uploaded.
- Complete original job log: 257,963,487 bytes. Restore: 482 files / 2,155,411,794 raw bytes; frame, terminal marker, archive, every file and original manifests passed integrity checks.
- [Local original-reducer replay](local-raw-revalidation.json): steady and cold validators passed; all five regenerated analysis JSON files are byte-identical to preserved remote outputs.
- [Independent cold/source verification](independent-cold-source.json): 1,648 checks passed, zero failures; [exact execution and input hashes](independent-cold-source-execution.json). This checks all 206 steady + 56 cold manifest entries, run/source identity, twelve cold cases and twelve parent positions in six cold traces. It does not prove atomic-child attribution or the steady performance target.
- [Independent steady recomputation](independent-steady.json): 175,850 checks passed, zero failures; 98,304 fixed-work requests and 24,576 diagnostic requests, pooled quantiles/resources, parent intervals and exact per-request partitions verified. Both workload targets independently evaluate FAIL (reported as NOT_MET), separately from evidence PASS. The six retained NOT_APPLICABLE records are JRaft positions 10/11 over three repetitions. [Execution receipt](independent-steady-execution.json).
- [R5 owner-turn source review](r5-owner-turn-source-review.md) confirms the control-flow condition and identifies the real-Agent test coverage gap; its contribution to the measured regression remains UNKNOWN.
- [Actual browser rendering](render-results.json) and [image-by-image visual review](visual-review.json): 6/6 PASS. Every source hash still matches the rendered report. [Standalone SVG/PNG export hashes](figure-exports.json). Both Markdown reports have 50 valid table blocks and all twelve positions.
- View the [Chinese resource comparison](../exports/overview.zh-CN.png), [English resource comparison](../exports/overview.en.png), [Chinese timed flow](../exports/flow.zh-CN.svg), [English timed flow](../exports/flow.en.svg), [Chinese mechanism](../exports/mechanism.zh-CN.svg), and [English mechanism](../exports/mechanism.en.svg).

## Local raw retention

[Retention receipt](local-raw-retention.json) records a complete, unmodified copy of the recoverable job log under the workspace's ignored `benchmark-results/2026-11-14-path-optimization-43479903307/` directory, outside `/tmp`. It is not checked into Git. The small published receipts do not replace that log or the raw archive.

From the repository root, restore into a new output directory:

```sh
python3 -B scripts/benchmark/evidence_log_archive.py restore \
  --log benchmark-results/2026-11-14-path-optimization-43479903307/job-ranged.log \
  --output /absolute/new/output-directory
```

Historical delivery fixtures and the synthetic delivery run are explicitly marked OLD_FIXTURE_ONLY / delivery-only; none is current performance evidence. Previous reports remain unchanged. No merge, tag, release or deployment was performed.

## Publication review

[Final checks](publication-verification.json): all 236 Python tests passed again after presentation fixes; the measured production/build are unchanged. Post-measurement edits affect documentation, report presentation and independent verification only. Independent bilingual review passed after repairing table headers and separating UNKNOWN from N/A. No additional Java build or timed run is implied by this publication check.
