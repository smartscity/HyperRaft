# Commit

```java
public record CommitDecision(
        long commitIndex,
        boolean advanced
) {}

public interface Quorum {
    boolean reached(Set<NodeId> acknowledged, Membership membership);
}

public interface CommitPolicy {
    CommitDecision evaluate(
            long currentTerm,
            long currentCommitIndex,
            List<ReplicationMatch> matches,
            Membership membership);
}

public record ReplicationMatch(
        NodeId nodeId,
        long matchIndex,
        long matchTerm
) {}
```
