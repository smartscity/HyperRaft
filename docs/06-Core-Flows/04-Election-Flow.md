# Election Flow

## Goal

Validate Follower -> PreVote -> Candidate -> Leader while keeping PreVote as an election phase rather than a separate domain model.

```mermaid
sequenceDiagram
    participant R as Replica
    participant M as Effective Membership
    participant D as NodeDiscovery (hyperraft-discovery)
    participant MS as MetadataStorage
    participant EP as ElectionPolicy
    participant F1 as Follower A
    participant F2 as Follower B

    R->>R: election timeout
    R->>R: preVote()

    R->>M: eligible voter NodeIds
    M-->>R: peer NodeIds

    R->>D: find(peer NodeId)
    D-->>R: Node(endpoint)

    Note over R: PreVote uses Vote with phase = PRE_VOTE<br/>currentTerm unchanged<br/>role remains FOLLOWER

    par PreVote A
        R->>F1: Request<Vote phase=PRE_VOTE>
        F1->>EP: evaluate(Vote, ElectionState)
        EP-->>F1: VoteDecision
        F1-->>R: Response<VoteResult>
    and PreVote B
        R->>F2: Request<Vote phase=PRE_VOTE>
        F2->>EP: evaluate(Vote, ElectionState)
        EP-->>F2: VoteDecision
        F2-->>R: Response<VoteResult>
    end

    alt pre-vote quorum reached
        R->>R: term++
        R->>MS: save(currentTerm, votedFor=self)
        R->>R: role = CANDIDATE
        R->>R: requestVote()

        par Vote A
            R->>F1: Request<Vote phase=ELECTION>
            F1->>EP: evaluate(Vote, ElectionState)
            EP-->>F1: VoteDecision
            F1->>MS: persist vote if granted
            F1-->>R: Response<VoteResult>
        and Vote B
            R->>F2: Request<Vote phase=ELECTION>
            F2->>EP: evaluate(Vote, ElectionState)
            EP-->>F2: VoteDecision
            F2->>MS: persist vote if granted
            F2-->>R: Response<VoteResult>
        end

        alt vote quorum reached
            R->>R: role = LEADER
        else vote quorum not reached
            R->>R: remain CANDIDATE until retry or higher term
        end
    else pre-vote quorum not reached
        R->>R: remain FOLLOWER
    end
```

## Message Model

PreVote does not require separate `PreVote`, `PreVoteRequest`, `PreVoteResult`, or `PreVoteDecision` domain types.

Election uses the shared `Vote` / `VoteResult` protocol model and distinguishes the phase explicitly.

```java
public enum VotePhase {
    PRE_VOTE,
    ELECTION
}
```

```java
public record Vote(
        NodeId candidateId,
        long term,
        long lastLogIndex,
        long lastLogTerm,
        VotePhase phase
) {
}
```

The election implementation may expose intention-revealing methods such as:

```java
void preVote();
void requestVote();
void handleVote(Vote vote);
void handleVoteResult(VoteResult result);
```

`preVote()` and `requestVote()` describe election behavior. They do not introduce additional Replica roles or persistent election entities.

## Key Invariants

- `MessageHeader.groupId != null` identifies the Group; `Vote.candidateId` identifies the candidate Node.
- `Vote.phase = PRE_VOTE` represents the PreVote phase.
- `Vote.phase = ELECTION` represents the formal election phase.
- PreVote does not increment `currentTerm`.
- PreVote does not persist `votedFor`.
- PreVote does not change the Replica role to `CANDIDATE`.
- PreVote evaluates whether the candidate would be eligible to receive a vote for the proposed next term.
- Formal election starts only after the PreVote phase reaches quorum.
- Entering formal election increments `currentTerm`, persists `votedFor=self`, and changes the local role to `CANDIDATE`.
- A granted formal vote must be persisted before its successful `VoteResult` is returned.
- Higher term always invalidates stale leadership or candidacy and causes the local Replica to return to `FOLLOWER`.
- Election quorum is calculated from the effective voter membership.
- During Joint Consensus, election quorum must satisfy the effective membership quorum rules rather than a single flat voter majority.
- `NodeDiscovery` supplies peer Endpoints only; Membership and Consensus decide voter eligibility and quorum.
- PreVote failure or timeout leaves the Replica in `FOLLOWER` and must not advance the term.
- Vote failure or timeout does not create a new Replica role; the Replica remains `CANDIDATE` until the election is retried or a higher term is observed.
