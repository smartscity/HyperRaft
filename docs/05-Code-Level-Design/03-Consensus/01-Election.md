# Election

```java
import io.hyperraft.core.membership.model.GroupMembership;

public enum VotePhase {
    PRE_VOTE,
    ELECTION
}

public record Vote(
        long term,
        NodeId candidateId,
        long lastLogIndex,
        long lastLogTerm,
        VotePhase phase
) {}

public record VoteResult(
        long term,
        boolean granted
) {}

public final class ElectionPolicy {
    boolean evaluate(Vote vote, ElectionState state, GroupMembership membership);
}

public record ElectionState(
        long currentTerm,
        NodeId votedFor,
        long lastLogIndex,
        long lastLogTerm,
        boolean formalElectionInProgress
) {}
```

Protocol usage:

```text
Request<Vote>
Response<VoteResult>
```

```mermaid
classDiagram
    class Vote
    class VoteResult
    class ElectionPolicy {
        +evaluate(Vote, ElectionState, GroupMembership) boolean
    }
    ElectionPolicy ..> Vote : evaluates
    Vote --> VoteResult : paired protocol response
```

`candidateId` is part of `Vote`; its Group request header carries `clusterId` and a non-null `groupId`.

`VoteResult.term` is the responder's current term. `VoteResult.granted` is the only protocol-level vote decision. The candidate correlates each response with its pending request and counts a granted response from each effective VOTER at most once in that request's active phase. A formal election grant must report the candidate's current election term. A PreVote response reports the responder's current term, which may be lower than the proposed next term. If `result.term() > currentTerm`, the candidate persists the higher term, cancels candidacy, and steps down to `FOLLOWER` before any quorum decision. A rejected vote conveys no reason on the wire. Stale term, prior vote, log freshness, candidate eligibility, and voter eligibility are `ElectionPolicy` implementation details; diagnostics may record them internally without adding a protocol enum. The responder persists any formal term/vote update required for a grant before returning `granted = true`.

For a formal Vote request, the responder processes any required term transition before constructing `VoteResult`, including on rejection. PreVote does not advance the responder's current term.

Only an effective voter NodeId may start or win an election, and only an effective VOTER may grant a vote. Consensus derives peer eligibility and quorum from effective Group Membership, not desired Placement or Discovery. PreVote and formal candidacy are phases owned by `ElectionRound`. `ReplicaElection.role()` derives `CANDIDATE` from the durable formal round; PreVote and pending self-vote persistence remain `FOLLOWER`. `ElectionState.formalElectionInProgress` is a read snapshot of that same round, not independent state. `ReplicaElection.becomeLeader()` requires both a durable self-vote and the effective (joint, when applicable) quorum before changing the role to `LEADER`. A higher term cancels candidacy. Cluster placement policy belongs to the Control Plane as described in [Group Placement](../../03-Configuration/04-Group-Placement.md).
