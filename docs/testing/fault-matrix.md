# Fault × capability matrix

Prioritize safety, durability, leadership and client-visible ambiguity. A cell records a targeted scenario, not an assertion that it already passes. Every randomized case will print its seed, operation history and final node/group views on failure.

| Fault | Capability / IDs | Required final invariant | Mode and current state |
|---|---|---|---|
| Stop leader, majority survives | ELECT-005; LOG-008; WRITE-006 | Higher-term leader; committed commands preserved; writes resume | Real Aeron, existing tests plus new election gate |
| Stop followers until only minority remains | ELECT-002; COMMIT-006; READ-002 | No successful new commit or linearizable read | Real Aeron, new no-quorum write and existing query gate |
| Old leader rejoins | ELECT-006; LOG-008 | Cannot reclaim old term; committed history converges | Existing election test; typed business recovery is future |
| Minority/majority network partition | ELECT-012; LOG-007; READ-002 | Minority cannot commit/read; majority leads; heal converges | Deterministic fault adapter required; stop-node is not partition |
| Delay and reorder vote replies | ELECT-009–010 | Stale round cannot elect leader | Deterministic fault adapter required |
| Duplicate replication | LOG-005; APPLY-004 | No duplicate log position or business apply | Deterministic fault adapter required |
| Delay and reorder replication | LOG-006; LOG-002 | Newer log cannot be overwritten by stale request | Deterministic fault adapter required |
| Slow follower | LOG-004 | Catch-up and convergence after recovery | Real Aeron stop/start evidence exists; controlled slow delivery missing |
| Slow StateMachine | APPLY-006; READ-004; BOUND-005 | No skipped apply; read waits; bounded scheduling | Existing apply/query integration tests |
| Saturated outbound / backpressure | AERON-002; AERON-006–007 | No silent loss of admitted correctness work | Existing overflow test; pressure-recovery scenario missing |
| Crash at persistence boundary | RECOVERY-008; ELECT-007 | Recovered state is Raft-valid or explicitly fails | Active recovery and election gates |
| Snapshot corruption | SNAPSHOT-006 | Never serve corrupt state | Future snapshot gate |
| Lost client response after send | WRITE-003 | `UNKNOWN_OUTCOME`; no automatic side-effect resend | Existing typed-write test |

The first seeded randomized suite should combine write, stop leader/follower, restart, and heal only after typed recovery and deterministic fault injection are available. It must compare committed business histories, not merely final counters. It is a correctness suite, not a benchmark.
