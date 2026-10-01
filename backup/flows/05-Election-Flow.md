# Raft Election Flow — Per-Group Authoritative Sequence

Each Group elects independently. All counting uses the **effective voting configuration**, including both required majorities in joint consensus. PreVote is an advisory eligibility check; it does not persist or increment the receiver's term.

```mermaid
sequenceDiagram
    autonumber
    participant C as Eligible Voter Replica
    participant CFG as Effective GroupMembership
    participant S as StorageAgent
    participant P as Peer Voting Replicas
    Note over C: Election timer expires without recognized valid Leader
    C->>CFG: resolve eligible voters and quorum rules
    C->>C: check local log and campaign eligibility
    C->>C: create Election(electionId, PRE_VOTE, proposedTerm)
    C->>P: Request<PreVote>, one requestId per Peer, same electionId
    P-->>C: Response<PreVoteResult> with observed term and same electionId/phase
    alt PreVote quorum and still eligible
        C->>S: persist incremented term and self vote
        S-->>C: durable term/vote completion
        C->>C: continue Election(electionId, VOTE, persisted term)
        C->>P: Request<Vote>, one requestId per Peer, same electionId
        Note over P: Peers enforce log freshness and persist granted term/vote before reply
        P-->>C: Response<VoteResult> after durable grant, or reject / higher term
        alt effective quorum including self vote and term still current
            C->>C: become Leader, initialize per-peer progress
            C->>P: Request<Replication> with empty entries, then current-term no-op
            Note over C: Do not use read barrier until current-term entry committed
        else higher term or election interrupted
            C->>S: persist observed higher term before voting/responding if required
            C->>C: step down / wait for next election opportunity
        else no quorum before election timeout
            C->>C: remain candidate or restart per election timer
        end
    else PreVote rejected or stale eligibility
        C->>C: await Leader or next randomized election opportunity
    end
```

**TimeoutNow transfer path:** authorized transfer may bypass the ordinary randomized election delay and, where the protocol explicitly specifies, the normal PreVote stage. It **never** bypasses Vote, durable term/vote, up-to-date log checks or effective quorum. A learner cannot vote or campaign. Peer replies from a prior term/configuration or a completed earlier PreVote round are not reusable election votes. Header.requestId, authenticated Peer, electionId, phase, term and Group membership all have to match the pending Election; a higher term is processed before ordinary stale-correlation rejection.
