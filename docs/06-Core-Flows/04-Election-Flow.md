# Election Flow

## Goal

Validate a Group VOTER Replica moving through FOLLOWER, PreVote, formal candidacy, and LEADER. The three `ReplicaRole` values are FOLLOWER, CANDIDATE and LEADER. CANDIDATE is derived from the durable formal election round.

```mermaid
sequenceDiagram
    participant R as Local VOTER Replica
    participant M as Effective Membership
    participant D as HyperRaftDiscovery Registry
    participant MS as MetadataStorage
    participant EP as ElectionPolicy
    participant F1 as Group VOTER Replica A
    participant F2 as Group VOTER Replica B

    R->>R: election timeout
    R->>R: preVote()

    R->>M: verify candidate and peer VOTER eligibility
    M-->>R: peer NodeIds

    R->>D: registry().nodes().get(peer NodeId)
    D-->>R: Node(endpoint)

    Note over R: PreVote uses Vote with phase = PRE_VOTE<br/>currentTerm unchanged<br/>role remains FOLLOWER

    par PreVote A
        R->>F1: Request<Vote phase=PRE_VOTE>
        F1->>EP: evaluate(Vote, ElectionState, GroupMembership)
        EP-->>F1: boolean granted
        F1-->>R: Response<VoteResult(term, granted)>
    and PreVote B
        R->>F2: Request<Vote phase=PRE_VOTE>
        F2->>EP: evaluate(Vote, ElectionState, GroupMembership)
        EP-->>F2: boolean granted
        F2-->>R: Response<VoteResult(term, granted)>
    end

    alt any response term exceeds currentTerm
        R->>MS: persist higher term and clear stale vote
        R->>R: cancel candidacy, remain FOLLOWER
    else pre-vote quorum reached from granted responses
        R->>R: term++
        R->>MS: save(currentTerm, votedFor=self)
        R->>R: durable formal round, publish role CANDIDATE
        R->>R: requestVote()

        par Vote A
            R->>F1: Request<Vote phase=ELECTION>
            F1->>EP: evaluate(Vote, ElectionState, GroupMembership)
            EP-->>F1: boolean granted
            F1->>MS: persist vote if granted
            F1-->>R: Response<VoteResult(term, granted)>
        and Vote B
            R->>F2: Request<Vote phase=ELECTION>
            F2->>EP: evaluate(Vote, ElectionState, GroupMembership)
            EP-->>F2: boolean granted
            F2->>MS: persist vote if granted
            F2-->>R: Response<VoteResult(term, granted)>
        end

        alt any response term exceeds currentTerm
            R->>MS: persist higher term and clear stale vote
            R->>R: cancel candidacy, remain FOLLOWER
        else vote quorum reached from granted responses in current term
            R->>R: role = LEADER
        else vote quorum not reached
            R->>R: remain FOLLOWER with formal election pending until retry or higher term
        end
    else pre-vote quorum not reached
        R->>R: remain FOLLOWER
    end
```

## Message Model

PreVote uses the same `Vote` and `VoteResult` protocol types as a formal election; `Vote.phase` distinguishes the phases.

Election uses the [Vote / VoteResult and VotePhase](../05-Code-Level-Design/03-Consensus/01-Election.md) protocol model. Formal candidacy is owned by ElectionRound. The durable formal round projects `ReplicaRole.CANDIDATE`; effective quorum then produces LEADER.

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
- PreVote does not create another Replica role.
- PreVote evaluates whether the candidate would be eligible to receive a vote for the proposed next term.
- Formal election starts only after the PreVote phase reaches quorum.
- Entering formal election increments `currentTerm`, persists `votedFor=self`, and marks `formalElectionInProgress`; the public role becomes CANDIDATE only after successful self-vote persistence.
- A granted formal vote must be persisted before its successful `VoteResult` is returned.
- `VoteResult.term` is the responder's current term. Only `granted = true` from a distinct effective VOTER for the active request/phase counts toward quorum; a formal grant must report the candidate's current election term. A PreVote reply may report a lower current term than the proposed next term.
- If any response carries a term higher than `currentTerm`, persist the higher term, cancel candidacy, and step down to FOLLOWER before counting grants. Rejection reasons are internal diagnostics only.
- Higher term always invalidates stale leadership or candidacy and causes the local Replica to return to `FOLLOWER`.
- Election quorum is calculated from the effective voter membership.
- During Joint Consensus, election quorum must satisfy the effective membership quorum rules rather than a single flat voter majority.
- Registry supplies peer Endpoints and Cluster/Node topology only; Membership and Consensus decide voter eligibility and quorum.
- PreVote failure or timeout leaves the Replica in `FOLLOWER` and must not advance the term.
- Vote failure or timeout leaves the VOTER Replica in FOLLOWER with its formal election pending until retry or a higher term is observed.
- Candidate, voter peers, and the resulting Leader belong to effective Group Membership. Cluster placement is a Control Plane policy, not an election input. A LEARNER cannot start an election or grant a vote.
