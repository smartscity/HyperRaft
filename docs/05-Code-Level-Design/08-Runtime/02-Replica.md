# Replica Runtime

The following interface sketch is historical, not the current implemented API.
Current election ownership and role semantics are described below and in
[Leadership](../03-Consensus/02-Leadership.md); there is no implemented
`ReplicaRole.LEARNER` or `RoleTransition.toLearner()` API.

```java
public final class ReplicaRuntime {

    public Replica replica();
    public ReplicaRole role();
    public long currentTerm();
    public long commitIndex();
    public long appliedIndex();
}

interface ApplyCommittedFlow {

    void apply(long commitIndex);
}

interface FollowerAppendFlow {

    ReplicationResult execute(
            Replication replication);
}

interface RoleTransition {

    void toFollower(long term, NodeId leaderId);

    void toLeader();

    void toLearner();
}
```

`ApplyCommittedFlow.apply(...)` applies committed log entries up to `commitIndex`.

`FollowerAppendFlow` orchestrates follower-side replication handling.

`RoleTransition` owns Replica role transitions.

Only a current `MembershipRole.VOTER` may become Leader or campaign. A current LEARNER Member follows replication internally as FOLLOWER but cannot vote or campaign; formal candidacy remains an election phase tracked separately from `ReplicaRole`. The proposed read view labels the nonvoting member LEARNER and a durable formal candidate CANDIDATE.

For each local Group/Replica, Server assembly calls the shared `StateMachineFactory.create(groupId)` once before recovery and passes the returned `StateMachine` to Runtime. Runtime retains that instance for the Group alone and does not import the Server-owned factory type. Each instance owns independent `ApplicationState`/MemoryDB; the factory may be reused across Groups.

Transport envelopes are handled outside these flows; Runtime operates on protocol payloads.

For outbound replication, Runtime resolves each effective `Member.nodeId` through `io.hyperraft.discovery.HyperRaftDiscovery.registry().nodes()` and passes the resulting Core `Node.endpoint()` to the peer connection owner, which calls `TransportClient.connect(endpoint)` before replication traffic and retains the returned `Connection` with one associated `RpcClient`. Replication requests use that RPC client; the Connection moves only encoded bytes. Missing topology blocks that peer connection; it does not change Membership. The Replication module keeps peer progress by Core `NodeId` and does not import Client or Discovery.


## Current MVP collaboration boundaries

During `ReplicaAssembler.assemble`, `ReplicaRecovery` validates the Group's
election metadata and entire persisted log, replays only committed DATA entries,
and returns a `RecoveryResult`. `ApplyCoordinator` installs its actual replayed
position before starting State stripes; `ReplicaStorage` hands the recovered
term/vote to `ReplicaElection` when the agent starts. `ReplicaRuntime.start()`
does not scan storage or apply business commands. A recovery failure aborts
assembly before peer ingress or client RPCs start.

`ReplicaRuntime` is the stable facade over `ReplicaAgent`. Dispatcher ordering,
asynchronous storage continuations, and peer flows remain in `runtime.replica`.
The election state machine lives in `runtime.replica.election`: only
`ReplicaElection` crosses that package boundary; `ElectionRound` and
`ElectionDeadline` stay package-private. Term/vote mutation still belongs to this
single state machine, and persistence/send ordering belongs to `ElectionFlow`.

A newly persisted self-vote or granted vote starts a fresh election waiting
interval at successful persistence completion, before the formal request or grant
is sent. Disk latency must not consume the entire interval before peers can see
the vote. Failed persistence does not reset this interval or produce a grant;
shutdown cannot execute a pending persistence continuation. This changes neither
the configured timeout bounds nor the persist-before-grant safety boundary.

After pending I/O completes, the dispatcher checks due Leader heartbeats before
admitting another local append, so continuous writes cannot place every heartbeat
behind another durable operation. It then processes at most one accepted inbox
event. Follower election timeouts are checked after that event, unless it starts
I/O: a queued leader contact or correlated vote response gets a chance to update
election state before a delayed dispatcher starts a new round. These are distinct
ordering requirements, exposed as separate heartbeat/election steps by ReplicaProtocol.

For one higher-term formal Vote, `ElectionFlow` stages the term transition,
evaluates eligibility, and persists the resulting `(term, votedFor)` together in
one atomic metadata replacement. A rejected Vote still persists the higher term
with a cleared vote before replying. This eliminates the intermediate durable
`(newTerm, null)` write for an accepted vote without changing its wire or storage
format. Persistence failure stops the replica and never sends the staged grant.

Likewise, a Follower resumes its election waiting interval after an accepted
replication's log mutation succeeds, before acknowledging it. The interval must
not already be exhausted by the I/O that paused protocol dispatch. Empty
heartbeats with no storage mutation use their acceptance-time reset. Failed
writes never reset the deadline through a success continuation or send a success
ACK. Stale-term heartbeats never refresh the timer.
