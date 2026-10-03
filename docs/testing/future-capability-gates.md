# Future capability gates

These are specifications, not ignored JUnit methods. The deterministic fault cases in the first section are already `ACTIVE_GATE` obligations with a missing test adapter. Recovery of persisted election metadata (`RECOVERY-001`) is also active and mapped in the inventory. The remaining recovery, snapshot, and membership sections are `FUTURE_GATE`: promote each ID when its capability is implemented, first adding an executable business/cluster scenario. No future scenario below is claimed to pass today.

## Deterministic fault mode

The current real-Aeron harness can stop and start nodes but cannot delay, drop, duplicate, reorder or partition individual peer messages. `ClusterHarness` builds `ServerConfig` with `AeronTransportConfig`; `ServerAssembler` constructs peer transport through `PeerTransportFactory` and requires that Aeron config for typed client service. No per-cluster test interception seam is exposed. A test-only transport adapter must own a bounded delivery queue and explicit fault schedule once the assembly contract permits injection. Its behavior must be seeded and printed on failure. Keep corresponding real-Aeron smoke acceptance after a deterministic case succeeds.

| IDs | Setup and action | Required observation |
|---|---|---|
| ELECT-012 | Start three voters, commit one Counter command; isolate leader from the other two; submit another command on old leader and one on the majority side; heal. | Old minority never returns committed success for its command; majority elects a higher-term leader; all healthy business states converge to the majority's committed history. |
| LOG-005–006 | Establish a leader and follower with a common prefix; duplicate one append and deliver an older append after a newer append. | One log position and one business apply per command; stale delivery cannot replace a newer valid suffix. |
| AERON-001–005, 007 | Force each negative publication result and sustained pressure through a test adapter, then restore a positive offer. | No negative result is counted as sent; each admitted critical message is retried within its bound or completes with explicit failure; no silent loss. |

## Recovery

Use real file storage and a tiny deterministic Counter/Append Ledger. Node stop/start must preserve the same Group storage path. A restart that currently reports `RECOVERY_REQUIRED` is a production gap, not an expected success result.

| IDs | Setup and action | Required observation |
|---|---|---|
| RECOVERY-002 | Append committed data; stop a typed node and restart from the same Group storage. | The log and commit boundary survive and become available to the restored runtime. Election metadata alone is covered by active `RECOVERY-001`. |
| RECOVERY-003–006 | Commit A and B; create uncommitted C on a minority old leader; crash/restart nodes and elect surviving majority. | Replay contains A/B exactly in order; C is absent from business state; state matches committed history. |
| RECOVERY-007 | Repeat stop/restart three times with no new writes. | Same state and indices every time; no duplicate apply. |
| RECOVERY-008 | Inject crash before and after metadata/log sync boundaries and separately corrupt persisted bytes. | Recovered state is a valid Raft state or startup fails explicitly; never guess success or silently skip corruption. |
| RECOVERY-009 | Keep follower offline during committed writes, restart it, wait for catch-up. | Its committed ledger equals healthy replicas in order. |

## Snapshot

Do not add executable ignored tests before capture/install exists. The oracle is the snapshot's applied-state boundary and subsequent committed tail.

| IDs | Setup and action | Required observation |
|---|---|---|
| SNAPSHOT-001–003 | Apply A–D, capture at a known applied index, append E–F, restart from snapshot plus tail. | Last-included index/term match the complete A–D state; replay yields A–F once. |
| SNAPSHOT-004–005 | Keep follower behind compaction boundary; restore it and install snapshot; append G. | Follower state equals leader after install and then receives G incrementally. |
| SNAPSHOT-006 | Corrupt snapshot manifest or payload before restart/install. | Reject snapshot and keep node out of service; no partially restored state. |
| SNAPSHOT-007 | Hold snapshot write incomplete, attempt log compaction, then complete snapshot. | Logs required for recovery remain until snapshot completion. |
| SNAPSHOT-008 | Snapshot Group A while Group B writes. | Group B indices, state and recovery are unaffected. |

## Membership and learner

Use an Append Ledger so quorum and membership changes cannot be confused with equal final Counter values.

| IDs | Setup and action | Required observation |
|---|---|---|
| MEMBER-001–003 | Add learner to three-voter Group, disconnect one voter and the learner, then reconnect learner. | Learner never votes or counts toward quorum and catches up in log order. |
| MEMBER-004–005 | Promote caught-up learner through old/new joint configuration while one voter from each side is unavailable in separate steps. | Promotion is persisted; commit/election follows both configuration quorums during transition. |
| MEMBER-006–007 | Remove one voter, then race a second membership request with the first. | Removed voter stops counting only after safe transition; at most one change is active for the Group. |
| MEMBER-008 | Transfer leadership or remove current leader during writes. | No acknowledged command disappears; a valid leader continues service when quorum survives. |
| MEMBER-009 | Crash and restart during joint consensus, then retry writes. | Recovered effective configuration enforces both quorums until transition completes. |

## Performance gates

Allocation, batching effectiveness, sequential IO amplification and preallocation are deferred. This task creates and runs no Benchmark. Their future methodology must use warmup, steady-state measurement and separate performance execution; they do not belong in ordinary `clean build` correctness gates.
