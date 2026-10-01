# Election

```java
public record Vote(
        long term,
        NodeId candidateId,
        long lastLogIndex,
        long lastLogTerm
) {}

public record VoteResult(
        long term,
        VoteDecision decision
) {}

public enum VoteDecision {
    GRANT,
    REJECT_STALE_TERM,
    REJECT_ALREADY_VOTED,
    REJECT_LOG_BEHIND
}

public interface ElectionPolicy {
    VoteDecision evaluate(Vote vote, ElectionState state);
}

public record ElectionState(
        long currentTerm,
        NodeId votedFor,
        long lastLogIndex,
        long lastLogTerm
) {}
```

Protocol usage:

```text
Request<Vote>
Response<VoteResult>
```

`candidateId` is part of `Vote`; the request header uses Core `GroupScope` for `clusterId` and `groupId`.
