# Raft configuration protocol

This document owns the configuration activation and transition ordering used by
HyperRaft. It follows Section 6 of the [Raft extended paper](https://raft.github.io/raft.pdf).
Current module ownership is in [Membership MVP module ownership](../04-Module-Architecture/16-Membership-Ownership.md).

The effective membership of a Replica is the latest configuration entry in its
durable log, even when that entry is uncommitted. A newly appended configuration
therefore governs subsequent election, commit, and ReadIndex decisions. A
conflicting suffix replacement or truncation must recompute the rule from the
latest retained configuration or the Snapshot baseline before the Replica
processes another protocol event. Bootstrap configuration is used only when no
persisted configuration or Snapshot exists.

Voter changes use two entries: `Stable(previous) -> Joint(previous, next) ->
Stable(next)`. The Joint entry is committed with both old and new voter
majorities. Only after it commits may the leader append the final Stable entry.
The final entry takes effect when appended and commits under the new voter
majority. A leader removed by the final config steps down after that entry
commits. A new voter is first replicated as a learner and must reach a fixed
log catch-up barrier before the Joint entry is appended.

Learner-only changes use a single Stable configuration entry because the voter
quorum is unchanged. A new leader recovering a Joint configuration first
establishes a current-term committed entry, then proposes the final Stable
configuration derived from the effective Joint entry. An administrator retry
reconciles against effective membership; volatile operation state is never
required to restore safety.

Snapshot metadata carries the effective configuration at its included index.
Recovery and InstallSnapshot install that baseline, then scan retained
configuration entries in order. If the Snapshot/log boundary or a configuration
entry is invalid or inconsistent, startup fails closed.

Configuration payloads use one bounded, versioned, checksummed encoding owned
by Storage. The durable log adds `CONFIGURATION` entries in format v4 while
reading earlier log versions. Peer replication adds the configuration kind in
wire v3 while reading v2. Snapshot manifests add membership in v2; install
chunks carry that same configuration and its log index. A legacy Snapshot
without membership is accepted only before any persisted configuration has
become effective.

Bootstrap may preprovision a new node as a Learner with existing voters so it
can host the Group before the Leader commits `addLearner`. Bootstrap is not a
second effective membership truth after persisted configuration or Snapshot
metadata exists. Discovery provides endpoints and Cluster eligibility, never
quorum authority.

A retained voter may have missed the entries that elected a newly added
Leader. Transport admission therefore permits replication and Snapshot traffic
from a known Cluster endpoint even when that sender is not in the lagging
Replica's current configuration. Vote requests, election eligibility, commit,
and ReadIndex remain governed only by the local effective log configuration.
The Snapshot's configuration describes its included index and may predate the
sender's election; the retained tail supplies later configuration entries.
