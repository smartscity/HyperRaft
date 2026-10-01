# Leadership Transfer Flow — Planned, Per Group

Target preference comes from Control Plane policy; election authority stays in the Raft Group. `TimeoutNow` **triggers** an election and is not a role assignment. Transfers are serialized, fenced by current Leader epoch, deadline-bound and best effort.

```mermaid
flowchart TB
    R[Authorize and register idempotent transfer request] --> P[Read current Leader, term and effective membership]
    P --> T{Target supplied?}
    T -->|Yes| V[Validate requested target as eligible voting replica]
    T -->|No| S[Select voter using health, lag and placement policy]
    S --> V
    V --> C{Eligible under all active quorum rules?}
    C -->|No| X[Reject request without changing Leader]
    C -->|Yes| G[Catch target up to safe transfer boundary]
    G --> U{Still same Leader epoch, target eligible and caught up?}
    U -->|No| Z[Mark failure or ambiguous outcome, reconcile actual Leader]
    U -->|Yes| D[Bounded write-admission gate, preserve accepted in-flight results]
    D --> N[Current Leader sends fenced TimeoutNow]
    N --> E[Target starts expedited Request<Vote> election]
    E --> O{Observe target as actual Leader in a new term?}
    O -->|Yes| Y[Refresh routing, release old gate and mark success]
    O -->|No or deadline| W[Release gate only if safe, reconcile term/actual Leader]
    W --> Z
```

**Safety:** target must have an up-to-date log and be a voter under the **effective configuration**; membership transitions must respect both quorums. No transfer result is successful without observed postcondition. If a prior Leader loses authority during the gate, it must not reopen writes. Timeout or `TimeoutNow` delivery is ambiguous: do not blindly resend without reconciling real Group term and Leader. `TimeoutNow` can bypass the ordinary randomized wait (and only the PreVote step allowed by the defined transfer protocol), never durable election voting.
