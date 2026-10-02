# Group Placement

## Goal

Define the boundary between logical Groups and physical Cluster/Node placement.

## Two-Level Placement

Placement conceptually contains two steps:

```text
GroupId
    ↓
Group Placement
    ↓
ClusterId
```

then:

```text
ClusterId + GroupId
    ↓
Replica Placement
    ↓
Member Nodes
```

## Group To Cluster

A Group belongs to exactly one Cluster at a time.

Example:

```text
Group-1001
    ↓
PROD-HK-03
```

All Replicas and election participants for Group-1001 must be inside `PROD-HK-03`.

Cross-Cluster Leader election is forbidden.

## Example: 5 × 5

```text
25 physical Nodes

PROD-HK-01 = 5 Nodes
PROD-HK-02 = 5 Nodes
PROD-HK-03 = 5 Nodes
PROD-HK-04 = 5 Nodes
PROD-HK-05 = 5 Nodes
```

If 80 GroupIds are configured:

```text
80 Groups
    ↓
Placement
    ↓
approximately 16 Groups / Cluster
```

Each Group still has its own independent Leader.

Therefore one Cluster may contain many Group-local Leaders.

## Replica Policy

Replica Policy describes how many Replicas of each role a Group should have.

Examples:

```text
5 VOTER / 0 LEARNER
```

or:

```text
3 VOTER / 2 LEARNER
```

Ordinary user configuration must not declare per-Group Membership.

Replica Policy is an internal/advanced placement policy.

## Brand-New Group

Initial Membership is computed:

```text
GroupId
    ↓
assigned Cluster
    ↓
Cluster Nodes
    ↓
Replica Policy
    ↓
Set<Member>
    ↓
Membership.stable(...)
```

## Existing Group

Persisted Membership always wins:

```text
persisted Membership exists?
    ├── YES -> recover persisted Membership
    └── NO  -> use Placement to bootstrap
```

Placement must never overwrite a recovered Membership.

## Topology Change

A new desired Placement cannot directly replace current Membership.

Required path:

```text
desired Placement
    ↓
diff current Membership
    ↓
MembershipChange
    ↓
Joint Consensus
```

## Determinism

If first-version Placement is computed locally, it must be stable and reproducible.

```text
same GroupId
+
same topology
+
same policy
=
same placement
```

Do not depend on:

```text
Random
startup order
wall-clock time
temporary local state
```
