# Vote and VoteResult

**Purpose and usage.** Raft election request/result bodies, separate from the common communication envelope and from the internal VoteDecision. **Package:** `core.election`; **module:** `hyperraft-core`. Candidate ReplicaAgent supplies Vote through `Request<Vote>`; voting ReplicaAgent returns `Response<VoteResult>` only after any granted term/vote is forced. See [Header](../message/01-Header.md), [election algorithm](../../14-Code-Level-Design/05-Election-Algorithm.md) and [election flow](../../flows/05-Election-Flow.md).

| Body | Field | Type | Meaning |
|---|---|---|---|
| `Vote` | `term` | `long` | Proposed Raft term |
| `Vote` | `candidateId` | `NodeId` | Candidate identity, verified against Header source |
| `Vote` | `lastLogIndex` | `long` | Candidate last Log index |
| `Vote` | `lastLogTerm` | `long` | Candidate last Log term |
| `Vote` | `electionId` | `long` | One election across distinct peer requests; not requestId |
| `VoteResult` | `term` | `long` | Responder current term |
| `VoteResult` | `granted` | `boolean` | True only after durable grant |
| `VoteResult` | `electionId` | `long` | Echoed election context |

For full v1 PreVote, the election phase is validated with electionId and term. Header.requestId correlates each peer exchange independently. A higher term fences old leadership immediately; term/vote persistence precedes a positive response. Duplicate or stale votes do not count twice.
