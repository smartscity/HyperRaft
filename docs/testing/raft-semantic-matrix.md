# Raft semantic matrix

The oracle is Raft safety and observable Client/StateMachine behavior.
The [inventory](reference-test-inventory.md) owns exact Gate-to-method mappings;
the [generated report](gate-results.md) owns execution results for the recorded
source snapshot. This matrix describes coverage, not an independent PASS claim.

| Invariant / boundary | IDs | Acceptance boundary | Current evidence |
| --- | --- | --- | --- |
| Election safety and quorum | ELECT-001–003, 007–011 | Minority cannot elect; majority can; persisted votes and stale replies cannot manufacture quorum. | Real-Aeron election/semantic tests, persisted-vote test and ElectionSafetyIntegrationTest. |
| Leadership change | ELECT-004–006, 012; HEART-001–003 | Failover, rejoin, minority non-commit and convergence after partition healing. | RaftElectionIntegrationTest and FaultRaftAcceptanceTest with bounded FaultNetwork around real Aeron. |
| Log matching and completeness | LOG-002–009 | Repair conflicting suffixes; duplicate/reordered delivery cannot replace committed history or duplicate apply. | LogReplicationIntegrationTest, FaultRaftAcceptanceTest and RecoveryAcceptanceTest. |
| Commit boundary | COMMIT-001–006 | Local durability is not commit; no quorum cannot acknowledge success; prior-term entries obey the current-term rule. | Real-Aeron no-quorum cases plus ReplicationSafetyTest. COMMIT-004 is explicitly an internal unit Gate, not a separate distributed fault proof. |
| Apply boundary | APPLY-001–007 | Committed order, failure boundary, no duplicate normal-lifecycle apply, Group isolation. | ApplyPipelineIntegrationTest, typed-write acceptance and deterministic business histories. |
| Client contract | WRITE-001–006 | Success follows commit and Leader apply; lost side-effect responses remain UNKNOWN_OUTCOME; overload is explicit. | TypedWriteIntegrationTest and test-owned LostResponseClient; TypedBusinessResultIntegrationTest adds direct business results. |
| Linearizable read | READ-001–010 | Write/read ordering, current-term confirmation, apply barrier, no quorum and no silent local downgrade. | QueryIntegrationTest and SnapshotReadIndexIntegrationTest. ReadIndexCoordinatorTest covers batching and stale/duplicate/wrong-term ACKs as internal units. |
| Multi-Group and resources | LOG-010; APPLY-007; MULTI-001–005; ARCH-004 | Independent histories and failures; bounded shared workers for 1/10/100 Groups. | MultiGroupIntegrationTest, FaultRaftAcceptanceTest, typed-write tests and ResourceOwnershipAcceptanceTest. |

## Assertion rules and remaining evidence limits

- Observe Client responses, business histories and published views. Internal
  unit Gates remain labeled as such; they do not become external acceptance
  merely because they pass.
- A timeout proves bounded non-success, not absence of append or apply.
  Check committed history and business state separately.
- Leader apply may precede follower apply. Require convergence within a
  bounded deadline rather than immediate equality.
- Exactly-once normal-lifecycle apply at a log position does not promise
  durable business deduplication after an unknown client retry.
- FaultNetwork is implemented. Delay, duplication, old-term delivery and
  partition scenarios are no longer future adapter work.
- There is no concurrent operation-history linearizability checker or broad
  seeded randomized/long-soak campaign in this acceptance. Counter equality
  and finite Gates do not prove all possible Raft executions.
- Benchmark and performance Gates remain outside this phase.
