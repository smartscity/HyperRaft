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

    void toCandidate();

    void toLeader();
}
```

`ApplyCommittedFlow.apply(...)` applies committed log entries up to `commitIndex`.

`FollowerAppendFlow` orchestrates follower-side replication handling.

`RoleTransition` owns Replica role transitions.

Transport envelopes are handled outside these flows; Runtime operates on protocol payloads.