# Verification and interpretation limits

Measured candidate: `30e6fc72a72ade5f641f6fe8de1eb0484b9c47a6`.
Polling control: `cfad698a1f57e05f27eb2c8f49eeee770a3a52ad`.
[Actions 42488636855](https://github.com/smartscity/HyperRaft/actions/runs/42488636855)
completed successfully. Both measured checkouts were clean; source trees and
binary digests remained unchanged across the matrix, and dependency hashes match.
The later report commit changes documentation/evidence only.

## Actual correctness checks

Fresh hosted Java 21 clean build:

```bash
./gradlew -PincludeBenchmark=true clean build :hyperraft-benchmark:normalStageTest :hyperraft-benchmark:singleWriteTest :hyperraft-benchmark:installDist --continue --no-daemon --console=plain
```

PASS in 18m 1s: **806 registered executions, 801 passed, 5 conditional native
placeholders skipped, zero failures/errors**. This includes 202 integration,
168 Runtime and 7 Server cases. The explicitly enabled native diagnostic tasks
pass all 6 normal-stage and 7 single-write cases; their standard-task placeholders
are not silently counted as executed. Python reducers: 136/136 PASS.
Existing gates: 131 ACTIVE + 22 ARCHITECTURE = 153/153 PASS, MISSING_TEST 0.

Tests cover the existing normal/failure contracts plus publication before
subscription, Apply progress before notification, original-term fencing,
encode/Apply/append failure, timeout and earlier-deadline wakeup, shutdown,
bounded admission and credit reuse, RPC step-down/retry behavior and State-thread
isolation from a blocking caller continuation. Passing these tests is not a
mathematical proof of all protocol interleavings or machine power-loss durability.

The first hosted prerequisite failed and is retained in
[failed-42486524431](../../evidence/2026-11-08-notification/failed-42486524431/README.md).
Its obsolete no-poll/no-completion admission assumption was corrected and a
deterministic native blocked-encoding test added. Its separate Rebalance transfer
preparation failure remains cause UNKNOWN; the unchanged test passes both the
isolated local check and this final full hosted run. No test is disabled, and no
timed sample from the failed run exists or is reused.

## Actual measurement and reduction

PASS: 24/24 independent first business writes, 12/12 complete diagnostic traces.
Receipt matrix wall time: **249.252 seconds**, below the 600-second bound.
Three trials per engine/revision/profile, rotated revision order and alternating
engine order, no automatic retries. Empty history, exactly one business entry,
exactly one Apply per replica, stable request term, real result delivery and
replica agreement are validated. Native signal/probe-interference checks pass.

The local independent reduction from downloaded raw evidence passes; its
`notification-summary.json` is byte-for-byte identical to the hosted reduction
and the published report summary. All diagnostic position hierarchies close,
including H's six new result-delivery intervals. The old default-startup H/J
trial-1 raw traces also reproduce their archived atomic results with the new
reducer, retaining historical boundary compatibility.

Artifact [13621685547](https://github.com/smartscity/HyperRaft/actions/runs/42488636855/artifacts/13621685547):
98,115,128 bytes; independently verified SHA-256
`7979838e77f2e1d413aeb95f969635d1f8f9e34d6df4576135a1f84e4ada390e`.
The original ZIP is `/tmp/hyperraft-notification-42488636855.zip`; GitHub retains
the artifact for 90 days. Keep a durable external copy for longer retention.

Runner: Ubuntu hosted Linux 7.0.0-1017-azure, 2 exposed CPU cores,
AMD EPYC 9V74, 8,317,935,616 bytes memory, ext4 `/dev/root`,
Temurin 21.0.13+9-LTS. Three replicas and the client share one JVM/host.
Default startup, no optional class preload or business warmup; one Group,
one inflight request, replication window 1 and batch limits 32 entries/48 KiB.
The main timed path is embedded, excluding client RPC network; production RPC
uses the same receipt completion and is separately covered by native tests.

## Report checks

All 64 SVGs render through Chrome/Sharp with Mermaid 11.17.2, pass XML parsing,
and contain no HTML `foreignObject` labels. Direct-chart text bounds pass.
Visual inspection covers the bilingual delivery diagrams, overall comparison,
admission/delivery children, core-resource overview and request timeline. A
multiline Mermaid title overlap was found and corrected before publication.
Both languages contain all twelve positions, complete leaf indexes and call
tables; local links and English text checks pass. Render receipts are retained
in [render-results.json](render-results.json).

Resource/leaf figures illustrate diagnostic trial 1; the overall P/N bars and
result-delivery Mermaid diagram use three-trial means. Individual trial values
remain visible, including the first probe-free H regression. H 5.1–5.6 are not
one-to-one matches for J's 5.1 or the previous H 5.2. Shared codec helpers encode
or decode both requests and results; their labels do not misclassify result work
as a second request. Parallel spans and JVM overlaps are never added together.

## Limits and remaining causes

Probe-free H E2E mean improves 53.033 → 41.538 ms; diagnostic H position 5
regresses 5.649 → 7.270 ms. These are different JVM requests and probe plans,
so the 11.495 ms probe-free reduction cannot be allocated exactly to a diagnostic
stage or exclusively to polling removal. No stable-speedup, P99/P99.9,
sustained-throughput, multi-machine capacity or SLA claim is made.

The measured 5.5/5.6 concentration and first-use class-load events locate work;
they do not exclusively explain the cross-engine difference. In particular,
`PendingWrites.finish` wall-minus-CPU residue remains UNKNOWN. N's expanded
instrumentation can contribute to diagnostic class-load wall time. The J adapter
normally completes its business result on the FSM callback chain before native
applied-index publication; H publishes applied progress and uses an isolated
result worker. These boundaries remain explicit, not optimized away for ranking.

## Retained evidence

- [GitHub identity](../../evidence/2026-11-08-notification/42488636855/github.json)
- [All JUnit counts](../../evidence/2026-11-08-notification/42488636855/test-counts.json) and [gate report](../../evidence/2026-11-08-notification/42488636855/gate-results.md)
- [Measurement receipt](../../evidence/2026-11-08-notification/42488636855/receipt.json), [raw manifest](../../evidence/2026-11-08-notification/42488636855/manifest.json), [job log](../../evidence/2026-11-08-notification/42488636855/job.log)
- [Focused call evidence](focus-evidence.json), [source boundaries](source-map.md), [reproduction](generation/README.md)
