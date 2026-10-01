# Election Flow

## Goal

Validate Follower -> Candidate -> Leader.

```mermaid
sequenceDiagram
    participant C as Candidate Replica
    participant M as Effective Membership
    participant D as NodeDiscovery (hyperraft-discovery)
    participant MS as MetadataStorage
    participant EP as ElectionPolicy
    participant F1 as Follower A
    participant F2 as Follower B

    C->>C: election timeout
    C->>C: term++
    C->>MS: save(currentTerm, votedFor=self)
    C->>C: role = CANDIDATE
    C->>M: eligible voter NodeIds
    M-->>C: peer NodeIds
    C->>D: find(peer NodeId)
    D-->>C: Node(endpoint)

    par Vote A
        C->>F1: Request<Vote>
        F1->>EP: evaluate(Vote, ElectionState)
        EP-->>F1: VoteDecision
        F1->>MS: persist vote if granted
        F1-->>C: Response<VoteResult>
    and Vote B
        C->>F2: Request<Vote>
        F2->>EP: evaluate(Vote, ElectionState)
        EP-->>F2: VoteDecision
        F2->>MS: persist vote if granted
        F2-->>C: Response<VoteResult>
    end

    C->>C: quorum reached
    C->>C: role = LEADER
```

## Key Invariants

- `Vote.candidateId` identifies the candidate.
- `GroupScope` identifies the Group.
- Higher term always invalidates stale leadership/candidacy.
- Discovery supplies peer Endpoints only; Membership and Consensus decide voter eligibility and quorum.
