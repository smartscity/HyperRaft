# Normal-write admission and commit progress

## Authorized scope

The user approved continuing the ordered follow-up on 2026-11-05: measure stages
1 and 9 more precisely, split phase 5 into independent controls, optimize bounded
progress, complete GitHub Actions correctness and Benchmark, and retain bilingual
reports beside the unchanged November 4 report. Test-branch push and workflow
execution are part of this delivery; merge, release and deployment are excluded.

Owning contracts: [Replica Runtime](../05-Code-Level-Design/08-Runtime/02-Replica.md),
[Leader replication](../05-Code-Level-Design/04-Replication/01-Leader.md), and the
[five-change design](Normal-Write-Five-Changes-2026-10-31.md).

## Model and safety review

- ReplicaInbox retains bounded admission and terminal ownership. ReplicaAgent
  remains the single protocol/lifecycle orchestrator, without new mutable fields.
- ReplicaStorage retains exactly one durable operation. Leader commit advances
  metadata monotonically without replacing/truncating the durable log. Only this
  additional operation may permit memory replication and validated head ACKs;
  election, snapshot, membership and destructive operations remain barriers.
- LeaderReplicationSession continues to own bounded flights and local-durability
  qualification. No ACK or sent entry bypasses quorum, current-term or local
  durable limits. Apply still waits for successful commit persistence.
- The owner may consume at most one safe head ACK before ordinary inbox work.
  It never scans past higher-term/conflict/control messages. If processing starts
  storage work, normal admission waits. No unlimited drain or dedicated worker.
- Ordinary append admission still waits for an empty storage slot. Its index
  reservation uses durable lastIndex; pipelined index reservation is not introduced.
- Benchmark-only advice records scalar request boundaries at server entry,
  mailbox publication and extraction. Offline reduction owns per-request joins;
  production objects gain no diagnostic state. Events distinguish clone/monitor/
  admission work from mailbox residence, not fabricated pure lock time.

| Problem | Pattern decision | Reason |
|---|---|---|
| Storage operation eligibility | Reuse explicit operation capability | One slot owns the permission; no distributed feature flags |
| Inbox scheduling | Reuse typed Command and bounded owner pass | Preserve FIFO peer eligibility and completion ownership |
| Diagnostics | Benchmark Interceptor/Observer | Same common harness on controls and candidate; no mutation |
| Factorial controls | Reproducible source variants | No experiment toggles in production APIs/configuration |
| Construction / lifecycle | Reuse factories and lifecycle | No new objects requiring factories or state hierarchies |
| Abstract Factory / Builder / Facade / Composite / Specification / Chain | Not introduced | No new product family, API, tree or validation chain |

Repository-wide structural inventory is reviewed for the affected dependency
direction; unrelated historical architecture issues are not refactored here.

## Validation and experiment

1. Preserve November 4 baseline. Add complete request-boundary validation, rejecting
   missing/duplicate/out-of-order events. Distinguish slot overlap from physical I/O.
2. Reconstruct four phase-5 combinations from pinned R4/R5 sources, with explicit
   source hashes and patches. Verify each common-harness fixture before timing.
3. Test safe ACK prioritization and memory replication during held commit I/O,
   including no early Apply, no ordinary append admission, failure and destructive
   barriers. Run Runtime regressions, native probes and full correctness gates.
4. Compare baseline, the four controls, candidate windows 1/2/4, and JRaft SHARED
   on the same runner with identical payload/history/inflight and common harness.
   Use three forward/reverse/rotated rounds; 4,096 requests for each empty/history
   cell, 2,048 for diagnostics, and a separate 512-request warmup fleet per sample.
   All children serial; three replicas and driver in one JVM, Java 21, 1 GiB heap,
   native synchronous durability, GitHub-hosted Ubuntu 24.04.
5. Measurement budget 4,200 seconds; child limit 120 seconds; workflow limit 120
   minutes including builds. Expected elapsed time 45–90 minutes. Exact variant
   count is frozen at 90: F00/F10/F01/R5 baseline, ACK_ONLY, COMMIT_ONLY,
   candidate windows 1/2/4 and JRaft SHARED. No automatic timing
   retries. Stop on correctness failure, timeout, incomplete requests/traces,
   source/binary drift, unknown environment or native signal diagnostics.
6. Report E2E and all twelve stages, same-request 1+9+12, factorial interactions,
   allocation/GC/CPU, pre-send waits and window bounds. Percentiles and nested
   intervals are never added. Compare only same-runner controls; historical
   reports remain context, not a cross-run speedup denominator.

Status: local and hosted correctness PASS; 90-case hosted Benchmark execution and
raw revalidation PASS. Combined-candidate broad performance acceptance NOT_MET;
empty-history E2E regresses. See the final evidence below.

## Source-control construction

The four factorial cells substitute only ReplicaAgent (continuation axis) and
ReplicaInbox (unlock axis) from pinned R4 `3e4935c` and R5 `dccd501`. Storage and
replication flow remain R5. ACK_ONLY uses the new Agent; COMMIT_ONLY uses the new
Storage/LeaderReplicationFlow. Candidate uses all changes. The unlock axis
includes typed extraction and clone-before-monitor from the original phase 5.
No synthetic switch affects the production runtime.

Each control is materialized from a Git archive into a temporary standalone
repository, with file source commits, SHA-256 and a clearly labelled derived
local commit. Only its Runtime JAR is rebuilt/replaced; every other dependency
and the common harness are copied byte-for-byte from the candidate distribution.
Compatibility fixtures run against all seven runtime roots before any timing.

## Initial correctness evidence

Native diagnostic tests passed (1m18s), including complete 128-request coverage
of all three new admission markers. Runtime regressions passed (2m09s) before
the final completion recheck. The final targeted owner/storage tests then passed
(12s), including later ACK promotion without another response during held commit
I/O. These initial checks are superseded by the final clean build and 85 analysis
tests recorded below.

Architecture review: no new mutable production fields, public APIs, protocol
types, persistent format, queues, threads or pools. The storage operation owns
memory-progress permission; the existing Agent orchestrates one bounded pass.
Append reservation still uses durable lastIndex and cannot cross a busy slot.
JFR advice and offline correlation stay in Benchmark. Exact physical force /
volatile publication / future-ready boundaries are not newly claimed by the
admission decomposition; existing post-I/O overlap retains its boundary caveat.

## Final local gate

`JAVA_HOME=/Users/liyunlong/.sdkman/candidates/java/21.0.12+1.1-tem ./gradlew
-PincludeBenchmark=true clean build :hyperraft-benchmark:normalStageTest
:hyperraft-benchmark:installDist --continue --console=plain` passed in 30m34s,
100 tasks executed. Standard JUnit: 762 tests, zero failures/errors, four skips;
198 integration and 146 Runtime tests included. Six explicit native probes pass
separately. All 153 current gates pass, no missing/misclassified tests. Python
Benchmark analysis: 85 passed; gate generator: six passed. Both engines correlate
128/128 fixed requests, and all HyperRaft admission partitions are complete.

The owner priority test also proves that a head vote cannot be skipped to reach
later ACKs and one opportunity cannot drain the ACK backlog. A read-only thread
snapshot was taken only during the long correctness suite, not timed measurement.
Source inventory: 659 production Java files scanned for Core infrastructure
imports, no findings in that limited check. This is not a whole-protocol proof.
Markdown/link validation: 292 documents, 1,472 links, zero errors. Report SVG and
Mermaid rendering will be checked after real measurement artifacts exist.

[Local evidence](../benchmark/evidence/2026-11-05-owner-progress/README.md).

## Hosted result and final review

[Actions 41953438472](https://github.com/smartscity/HyperRaft/actions/runs/41953438472)
completed successfully on measured source `2f685ce4f9be82ec5aa80a54524c8143950a923f`.
Implementation: `a071c8b`; dispatch: `2f685ce`. Remote clean build took 17m04s:
762 standard JUnit tests, zero failures/errors, four skips; 198 integration and
146 Runtime tests included; six additional native probes pass. All 153 gates
and 85 analysis tests pass. Each of seven runtime roots passed a 128-request
compatibility fixture before measurement, not a full suite on every control.

All 90 cases completed without a retry. The timed matrix step took 24m54s,
including its final reducer; the execution receipt records 1,415.452 seconds.
The 80,233,448-byte artifact matches GitHub SHA-256. Local raw validation passes,
and all five generated report files reproduce byte-for-byte. The final reports
add explicit interpretation and a corrected left/right Mermaid layout; the
unaltered generated files remain in the raw artifact. Both SVG and Mermaid
languages are rendered and visually checked before final delivery.

[Chinese step-by-step report](../benchmark/analysis/2026-11-05-owner-progress/final-report.zh-CN.md)
and [English report](../benchmark/analysis/2026-11-05-owner-progress/final-report.en.md).
The November 4 report, charts and data remain byte-identical.

Performance decision: retain the experimental candidate on the test branch for
review; do not promote the combined ACK-priority/commit-overlap change as a
universal gain or increase the default window. Probe-free empty-history mean
regresses 15.82%; history mean improves 16.03% but P99.9 regresses 53.99%.
Diagnostic stage 9 mean improves 15.76%, while stage 1 mean regresses 3.05%.
COMMIT_ONLY is a useful next isolated control, not an accepted stable winner.
No new timed rerun, merge, release or deployment followed this outcome.

Final architecture/design-pattern review: the single storage operation owns
memory-progress eligibility, the owner performs bounded ACK selection, and no
additional mutable production fields, threads, queues, public API, wire or
persistent formats were introduced. Durability and Apply success semantics are
unchanged. Complete probes remain benchmark-owned. The final follow-up only
clarifies the owning flow documentation and a storage Javadoc sentence; executable
production behavior is unchanged from the measured SHA. Next-round suggestions
are proposals, not implemented capabilities or new acceptance evidence.
