# Rebalance Executor

This document owns the Rebalance reconciliation contract. The
[Placement design](02-Placement.md) owns target selection; the
[Membership design](../03-Consensus/04-Membership.md) and
[Membership flow](../../06-Core-Flows/11-Membership-Change-Flow.md) own quorum and
configuration transitions. A target is desired state, never a replacement for
the effective log-backed `GroupMembership`.

The [Rebalance convergence flow](../../06-Core-Flows/18-Rebalance-Convergence-Flow.md)
shows the action ordering without redefining those owners.

## Object model and ownership

| Object | Responsibility and state owner |
|---|---|
| `GroupPlacementTarget` | Immutable desired 3V+2L placement selected by Placement Planner. |
| `RebalanceObservation` | Short-lived copy of the actual effective Membership, current Leader, commit index, hosted Replica inventory, availability, and Leader match indices. It is rebuilt after each action. |
| `RebalancePlanner` | Pure deterministic current-to-target decision; returns exactly one `RebalanceAction` from one observation. |
| `RebalanceAction` | Typed one-shot administration command, wait reason, or completion result. Mutations delegate through `RebalanceAdministration`. |
| `GroupRebalanceOperation` | One admitted Group target, completion future, and diagnostic phase. Its phase is never a safety authority. |
| `ActiveRebalances` | Bounded same-Group admission, global slots, per-Node pressure, and recent status views. No pending queue. |
| `RebalanceExecutor` | Shared-worker reconcile loop; executes a command, reobserves actual state, and chooses again. |
| `RebalanceAdministration` | Port for actual-state query, Replica Lifecycle, Membership, Leadership Transfer, and replication progress. |
| `RebalanceClientAdministration` | Production adapter that queries the known Node inventory and routes mutations through `ControlClient`. It fails closed if inventory cannot be observed. |

Actual Membership belongs to the Raft log and `MembershipLog`; actual Replica
lifecycle belongs to Server and Runtime; match indices belong to Leader
replication; current leadership belongs to election. `RebalanceObservation`
holds only a momentary immutable view. The Executor persists no workflow step,
Membership copy, catch-up progress, or target override.

## One-action reconciliation

The planner rejects an unknown, unavailable, or cross-Group target. It waits
while the effective Membership is Joint, while a configuration entry is not
committed, or while another Membership operation is in progress. It requires a
known current Leader before issuing administration commands. Selection uses
lexical `NodeId` order after preferring a non-Leader source Voter.

1. For each missing target Voter, ensure its Replica exists, add it as a
   Learner, and wait for the Leader-observed match index to reach the current
   commit-index barrier. The Membership subsystem must independently establish
   and recheck its own barrier before Joint append, because the observation can
   be stale. Replace only one source Voter at a time with Joint then Stable.
   The replacement may retain its source as a target Learner for a role swap.
2. If the source is the current Leader, transfer to a healthy retained target
   Voter, reobserve the actual Leader, and only then replace or remove source.
3. After target Voters are present, ensure and catch up each target Learner.
   Remove surplus Learners only after target Learners are ready.
4. When Stable Membership matches the target, ensure any missing target
   Replica and clean hosted nonmembers only when the Lifecycle owner reports
   cleanup safe. Complete only when the hosted Replica set also matches.

Each command is a request to its existing owner. An RPC response, timeout, or
exception alone does not establish its effect. The next decision always reads
the actual Membership and Replica state. A lost response after promotion or
replacement is therefore harmless to the decision sequence. Joint Membership
cannot be mistaken for final convergence.

## Failure, retry, and bounded execution

The same Group and target attach to one active operation; a different target
fails with `TARGET_CHANGED`. Global and per-target-Node admission are bounded;
excess requests fail with `BACKPRESSURE`. One shared managed worker lane runs
admitted Groups. Workers use stage-specific limits for Replica operations,
Membership changes, Leadership Transfer, and catch-up waits. A timeout never
rolls back Raft state. Transient leadership and in-progress errors trigger a
new observation. A terminal failure releases admission so an identical target
can be resubmitted after restart or repair. Shutdown stops admission and
reports `SERVER_STOPPED` for accepted work without undoing an in-flight Raft
transition.

No automatic Placement scheduler, persistent operation journal, per-Group
pool, background target regeneration, snapshot byte transfer, Joint quorum
algorithm, or leader-balancing policy is introduced.

## Integration ownership

`ServerReplicaLifecycle` durably records hosting intent, assembles a new
Replica with the Server's existing transport and shared workers, and tombstones
former hosting only after stable removal. The source may not receive its own
final configuration after removal, so the current Leader supplies a
quorum ReadIndex confirmation before cleanup. The confirmation is an internal
trusted administrative guard, not a cryptographic certificate. The Source
checks its Group and local Node identity and rejects an older configuration.
Deployment must restrict the Admin RPC endpoint to trusted clients.

`ControlClient` owns one Aeron endpoint, one managed poller, a fixed pending
request bound, correlated responses, and timeouts. The Server's Admin request
execution has its own fixed admission bound and shared managed workers. The
Control Plane never constructs a Replica or changes Membership directly.
Snapshot installation and replication remain with the existing Raft owners.

## Pattern review

`RebalanceAction.Mutation` uses Command dispatch to the administration port.
`GroupPlacementTarget`, observations, actions, and statuses are immutable Value
Objects. `GroupRebalanceOperation` centralizes diagnostic phase transitions;
it does not mirror the Raft state machine. `RebalanceExecutionPolicy` owns
bounds and stage timeouts. A separate Factory is unnecessary because one
bounded Executor has simple construction. No existing Core or Runtime class
gains Rebalance state or conditional branches.
