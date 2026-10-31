# Pre-change architecture screen

Before production edits, all 634 production Java files were lexically screened;
[the inventory](production-inventory.json) records file hashes and review hints.
Counts are not semantic defects or proof that the repository has no defects.
Manual review is scoped to the normal-write path described in
[Phase A](phase-a.zh-CN.md), storage contracts and frozen compatibility boundaries.
Unrelated control-plane/snapshot owners are not refactored merely because a
lexical count is high.

Priority order: P0 means safety blocker; P1 is a critical-path opportunity;
P2 is a secondary issue or observability gap. No new P0 safety defect is established
by this audit. Existing safety gates still require execution for every candidate.

| Category | Finding / decision | Priority |
|---|---|---|
| A Responsibility overload | FileLogStorage legitimately owns serialization and durability; its monitor also covers read I/O. Split bounded recent-entry ownership, not the durability invariant. | P1 |
| B State ownership violation | Keep immutable log cache inside storage, never StateMachine/Runtime protocol state. No current violation established in reviewed path. | — |
| C Primitive obsession | Index/term remain validated at owning log/protocol boundaries. Cache byte/count bounds belong to a cohesive cache, not scattered Runtime fields. | P2 design constraint |
| D Collection-as-domain-model | A raw cache map must not be added to FileLogStorage; RecentLogEntries owns accounting, eviction, range lookup and invalidation. Existing PeerSendQueue/Session own their invariants. | P1 |
| E Boolean / switch explosion | No new cache mode flags or protocol branches. Current ApplyStatus/role lifecycle preserved. | — |
| F Cross-layer dependency | Storage currently depends on Core/Tools. Diagnostics must not add Storage→Runtime/benchmark dependency. | P2 design constraint |
| G Lifecycle ambiguity | Any cache/channel optimization must specify poison, truncate, snapshot and reopen. No retained channel is introduced in Phase B. | P1 |
| H Error-string programming | Current task does not change error contracts; failures remain failures and cannot become benchmark successes. No new violation established. | — |
| I Metrics pollution | Cache counters must not live in Raft consensus state. Prefer benchmark observation or existing non-authoritative observer boundary. | P2 |
| J Diagnostic pollution | Existing stage spans are opt-in; async JFR sampling previously interfered with JRaft signal handling. Preserve explicit stage-only recording and validate absence of native dumps. | P1 evidence risk |
| K Queue ownership | CommittedApply already coalesces one pending task; storage has one pending operation; peer session one retained request. Increasing any bound requires explicit byte, failure and shutdown ownership. | P1 |
| L Construction / assembly | Add one internal cache owner with bounded defaults; no new public builder/constructor matrix or per-Group executor. | P2 |
| M Duplicate protocol logic | Do not reimplement quorum or durability gates in a cache or benchmark adapter. Existing replication owner remains authoritative. | — |
| N Wrong abstraction | “Disruptor is slow”, “Aeron is slow” and “stage 12 is pure disk” do not correspond to measured mechanisms. Retire these explanations. | P1 |
| O Missing abstraction | Recent immutable durable entries currently have no owner that permits bounded reuse independent of the long mutation monitor. | P1 |
| P Unnecessary abstraction | Do not introduce generic cache framework, new storage module or speculative multi-window Strategy before proving the local candidate. | P2 |

Implementation batches follow the user-authorized A–F order. Phase B first tests
bounded retrieval; Phase C separately evaluates send waiting, Phase D storage
publication, Phase E admission. A failed/noise-level result is not permission to
accumulate the candidate. Architecture and design-pattern review repeats after
implementation, in addition to tests.
