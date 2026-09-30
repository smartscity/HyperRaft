# GroupMembershipConfig

**Only** a single Raft Group's voter/learner membership value; not NodeConfig, Group runtime parameters or generic `Configuration`. Commit via the Raft membership protocol; persisted committed state is authoritative (bootstrap files are not).

| Field | Type | Required | Description |
|---|---|---|---|
| `voters` | immutable `Set<NodeId>` | Yes | Hosting Nodes whose **Group Replica** has voting rights |
| `learners` | immutable `Set<NodeId>` | Yes | Hosting Nodes whose **Group Replica** replicates but does not vote |

Invariants: disjoint sets, valid non-empty stable voter set, unique logical identities, one Replica per Group per Node. Membership **version** is derived from committed configuration entry position/term, not a second independent counter. `Membership` models joint transition explicitly; neither collection alone encodes old/new joint quorums.
