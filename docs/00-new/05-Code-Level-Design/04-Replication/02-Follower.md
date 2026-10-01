# Follower

```java
public interface FollowerReplication {
    ReplicationResult accept(Replication replication);
}
```

`FollowerReplication.accept(...)` handles the follower-side Raft replication decision for one `Replication` payload.

Runtime converts the result into:

```text
Response<ReplicationResult>
```