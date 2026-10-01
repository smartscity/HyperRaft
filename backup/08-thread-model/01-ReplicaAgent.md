# ReplicaAgent

`ReplicaAgent` is the single-writer protocol executor for many local Replicas.

## Owns

| State / Work | Ownership |
|---|---|
| Replica role | Exclusive |
| `currentTerm` / `votedFor` | Exclusive |
| election / heartbeat timers | Exclusive |
| peer replication progress | Exclusive |
| `commitIndex` | Exclusive |
| ReadIndex / Lease safety state | Exclusive |
| Aeron client/peer subscription polling | Execution owner |
| protocol-side backpressure | Execution owner |

It does not own Application State mutation, blocking disk IO, Snapshot serialization, Kafka/S3 calls, or Control Plane work.

## Thread Configuration

| Config | Default | Meaning |
|---|---:|---|
| `hyperraft.runtime.replicaAgents` | `1` | ReplicaAgent threads per Node |
| `hyperraft.runtime.replicaAgent.maxGroups` | `0` | `0` means no artificial count cap; capacity is governed by measured load |
| `hyperraft.runtime.replicaAgent.batchLimit` | `64` | Maximum bounded ingress/completion items processed per duty-cycle phase before fairness rotation |

Groups are assigned deterministically to one ReplicaAgent owner. Ownership does not move implicitly.

## Duty Cycle

```mermaid
flowchart TD
    RA["ReplicaAgent"]
    P("Poll bounded Aeron ingress batch")
    T("Process due protocol timers")
    C("Process client / peer messages")
    D("Publish durability records")
    R("Publish replication frames")
    X("Consume bounded completion batch")
    G{"Commit conditions satisfied?"}
    S("Publish committed range to StateAgent")
    B("Apply backpressure / idle strategy")

    RA --> P --> T --> C --> D --> R --> X --> G
    G -->|"Yes"| S --> B
    G -->|"No"| B
```

`Commit conditions satisfied?` is a protocol decision, not a `CommitGate` class.

## Commit Conditions

Local durability and replication may proceed in parallel.

```mermaid
flowchart LR
    E["LogEntry"] --> L["Local Durability"]
    E --> R["Follower Replication"]
    L --> G{"Durability + Raft commit conditions satisfied?"}
    R --> G
    G -->|"Yes"| C("Advance commitIndex")
```

Local durability and replication may proceed in parallel.

`commitIndex` advances only after all applicable conditions are satisfied:

- the Leader's local Log through candidate index `N` is durable according to the configured durability policy;
- a voting quorum has durable replication progress through `N`;
- for direct advancement by the Leader, `log[N].term == currentTerm`;
- Joint Consensus, when active, satisfies both required quorums.

The Leader's own replication progress through `N` is credited only after its local durability completion for `N`. A Follower ACK that advances `matchIndex` is emitted only after the Follower durability condition for that Log range is satisfied.

## Precomputation and Reuse

ReplicaAgent prepares reusable protocol state before the per-entry Hot Path where practical:

- GroupId → local Replica owner lookup;
- peer publication/session lookup;
- Configuration quorum metadata;
- fixed codec/flyweight views;
- reusable batching buffers;
- timer-wheel/deadline state.

Do not rebuild peer collections, quorum sets, codec objects, or temporary maps per message.

## Data Structures

Single-writer mutable Replica state uses ordinary owner-local structures or primitive collections.

`ConcurrentHashMap` is allowed for genuinely cross-thread registries/directories, but is not the default for Replica-owned state.

Cross-Agent communication uses the bounded ring-buffer records defined by `12-Queue-Handoff.md`; do not replace single-writer ownership with concurrent maps.

## Aeron and Compression

ReplicaAgent polls HyperRaft Aeron subscriptions/publications. Aeron Media Driver owns socket/network worker threads.

Hot-path wire compression/decompression may execute inline only when enabled by policy and only with bounded LZ4 work. GZIP is forbidden here.

## Leader → Follower Replication / Commit Propagation

ReplicaAgent starts local durability and peer replication independently. Each durability completion or peer response updates only its own progress and triggers a new quorum check; it never waits for all peers before committing an eligible current-term entry. A higher term fences the old Leader immediately. See `../flows/02-Write-Commit-Apply-Flow.md` and `../uml/04-Write-Sequence.md` for cross-component sequencing.

After commit, the Leader propagates `leaderCommit` in normal `Request<Replication>` traffic, including empty heartbeat-style messages. A Follower keeps received-but-uncommitted entries out of StateAgent. Under the initial RPO=0 policy, it advances local `commitIndex` only through the minimum of `leaderCommit`, the current Leader's verified matching prefix and its local durable Log high-water mark, then dispatches the newly committed range `(oldCommitIndex, newCommitIndex]` for ordered Apply. A pending durability completion triggers reevaluation of a previously received higher `leaderCommit`.

`matchIndex`, `commitIndex`, and `appliedIndex` must never be collapsed into one progress field.

## Unified resource policy

The logical ReadBatcher executes **inside** the owning ReplicaAgent; it shares the same single-writer execution context and uses bounded pending-read credits. See `13-ReadIndex-Batching.md`. Ring/queue and memory budgets are defined in `12-Queue-Handoff.md`; all threads must use `Thread-Resource-Factory.md`. Values are benchmark-to-validate starting points, not independently tunable promises.

## Progress Semantics

```text
Follower durable matchIndex
    >= follower commitIndex
    >= follower appliedIndex
```

`matchIndex` means durable replication progress used by the Leader for quorum accounting in the initial RPO=0 policy. Receiving bytes or appending only to memory does not advance this value.

`leaderCommit` is propagated in normal `Request<Replication>` traffic, including heartbeat-style empty `Replication.entries`. A Follower may hold durable uncommitted entries; it dispatches only the newly committed range `(oldCommitIndex, newCommitIndex]` to StateAgent.
