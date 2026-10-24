# Membership

## Purpose

The single membership model supplies immutable identity, voter eligibility and
Stable/Joint quorum rules to all Raft consumers, including startup configuration.

## Ownership

Core owns the schema and invariants. Each local Replica's `MembershipLog` owns the
reconstructed effective view; Storage owns durable bytes. Control desired plans,
Discovery endpoints, hosting catalogs and live Replica inventory are not membership
authorities. See [module ownership](../../04-Module-Architecture/16-Membership-Ownership.md).

## Data structures

```java
public record GroupMembership(
        MembershipConfiguration configuration, long configurationLogIndex) {}
public sealed interface MembershipConfiguration permits StableMembership, JointMembership {}
public record StableMembership(GroupMembershipConfig members) implements MembershipConfiguration {}
public record JointMembership(GroupMembershipConfig previous, GroupMembershipConfig next)
        implements MembershipConfiguration {}
public record GroupMembershipConfig(Set<NodeId> voters, Set<NodeId> learners) {}
```

These declarations show data shape; implementation also supplies validation,
`voters()`, `learners()`, `participants()` and `hasQuorum(...)` behavior.
`GroupMembership.isVoter`, `isLearner` and `contains` are read-only derived queries.
No persisted role fields duplicate the two identity sets.

## Usage

Server bootstrap uses `Map<GroupId, GroupMembership>` with Stable values, normally
`GroupMembership.bootstrap(new GroupMembershipConfig(voters, learners))` at index zero.
A nonzero Stable seed is used only by existing verified hosting/recovery paths.
Joint is recovered from authoritative Snapshot/log history, never flattened into a
Stable bootstrap. The hosting catalog rejects Joint input and retains its existing
versioned voter/learner bytes. Spring voter-list configuration stays unchanged.

Election, replication commit and ReadIndex read the same effective configuration.
Stable requires a strict voter majority. Joint requires strict majorities of both
`previous.voters` and `next.voters`; one majority of the union is insufficient.
During Joint an identity in either voter set is eligible; effective learners exclude
those identities. No learner acknowledgement counts toward quorum.

## Lifecycle

`configurationLogIndex` is the Raft log index of the current effective configuration,
or zero for bootstrap. A configuration becomes effective on **durable local append**,
regardless of commitment. This activation rule is unchanged by the model cleanup.

A voter change appends Joint, waits for its commitment, then appends Stable(next).
The latter is effective on append; operation completion waits for its commitment.
Learner-only changes append Stable without changing voters. A new Leader reconstructs
uncommitted configuration entries and completes an inherited Joint transition only
after a current-term entry commits under Joint quorum. This barrier also applies when
the inherited Joint itself was already committed; `MembershipChangeFlow` checks the
term at the durable commit index before admitting reconciliation.

Suffix replacement/truncation rebuilds the view from the verified Snapshot and retained
configuration entries before protocol acknowledgement. Capture stores the configuration
at its included **applied** index, which can precede the current uncommitted rule.
The Snapshot retains `configurationLogIndex` even when that entry is compacted away.
Before install publication, `MembershipLog` compares a matching checkpoint with the
known local configuration and index. Startup checks any matching retained configuration
evidence before log reconciliation can compact it; inconsistent or missing Snapshot
membership fails closed. A configuration index naming a retained non-configuration entry
is also rejected. Compacted or unknown remote history is not invented from topology.
Install restores the validated baseline and scans any matching retained suffix before admission.
This includes shutdown after publication but before live activation: restart uses the
published checkpoint, not the abandoned transfer's term or volatile phase. A Joint
checkpoint with a matching uncommitted Stable suffix recovers Stable as effective;
subsequent truncation of that suffix reconstructs Joint and its two-majority rule.
Transient membership-operation state is never required for recovery.

## Invariants

- NodeId is independent of network address; identity sets are immutable and disjoint.
- Each single configuration has at least one voter. Joint sides are valid and differ in voters.
- Stable and Joint are mutually exclusive sealed variants; transitions reject illegal history.
- Encoded duplicate identities, cross-role overlap, zero voters, corruption and unknown versions fail closed.
- Configuration metadata cannot refer beyond the Snapshot included index.
- Missing/corrupt history never silently restores membership from desired/live topology.
- Learners cannot vote, campaign or lead; runtime lifecycle is not a membership role.

## Related Flow

[Membership change](../../06-Core-Flows/11-Membership-Change-Flow.md),
[election](../../06-Core-Flows/04-Election-Flow.md),
[Snapshot capture](../../06-Core-Flows/12-Snapshot-Capture-Flow.md),
[Snapshot install](../../06-Core-Flows/13-Snapshot-Install-And-Catchup-Flow.md).
