# Replica Runtime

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

Only a current `MembershipRole.VOTER` may transition between FOLLOWER and LEADER. A current LEARNER Member runs as a LEARNER Replica; formal candidacy remains an election phase tracked separately from `ReplicaRole`.

For each local Group/Replica, Server assembly calls the shared `StateMachineFactory.create(groupId)` once before recovery and passes the returned `StateMachine` to Runtime. Runtime retains that instance for the Group alone and does not import the Server-owned factory type. Each instance owns independent `ApplicationState`/MemoryDB; the factory may be reused across Groups.

Transport envelopes are handled outside these flows; Runtime operates on protocol payloads.

For outbound replication, Runtime resolves each effective `Member.nodeId` through `io.hyperraft.discovery.HyperRaftDiscovery.registry().nodes()` and passes the resulting Core `Node.endpoint()` to the peer connection owner, which calls `TransportClient.connect(endpoint)` before replication traffic and retains the returned `Connection`. Missing topology blocks that peer connection; it does not change Membership. The Replication module keeps peer progress by Core `NodeId` and does not import Client or Discovery.
