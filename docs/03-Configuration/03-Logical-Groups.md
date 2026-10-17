# Logical Groups

## Goal

Define the logical Raft Groups that exist in the deployment.

## Explicit GroupIds

HyperRaft does not derive GroupIds from `group-count`.

The configured GroupId set is authoritative for the logical layout.

Example:

```text
group-1001
group-1002
group-1003
group-1004
...
```

If 80 GroupIds are configured:

```text
80 GroupIds
=
80 logical Raft Groups
=
80 independent Raft Logs
=
80 logical StateMachine partitions
=
80 independent Elections
=
80 Group-local Leaders
```

## GroupIds Are Global Logical Identities

The complete deployment GroupId set describes which logical Groups exist.
It is distinct from the node-local `ServerConfig.groups()` bootstrap map.
The optional Control process accepts its own configured Group inventory and
requires an explicit completeness attestation before Node drain. Numeric-looking
Group IDs remain String values; the examples below do not define a numeric API.

They do not mean:

```text
this Node hosts these Groups
```

For a brand-new Group, Control Plane Placement proposes Replica Nodes for the authorized initial Membership. For an existing Group, effective Membership determines local Replica ownership; recomputed desired Placement cannot change it directly.

## Business Routing

A business may route:

```text
accountId
    ↓
Business Router
    ↓
GroupId
```

For example:

```java
GroupId route(AccountId accountId);
```

Many accounts may map to the same Group.

HyperRaft Core does not own the business sharding algorithm.

This business key-to-`GroupId` mapping is separate from the Client SDK's internal `ClientRouter`, which selects a current Replica Node after the caller has supplied the `GroupId`. A Group move changes the latter state without changing the business GroupId.

## Stability

A `GroupId` is a stable logical identity and must not be reused for a different logical Group.
It is a Core String value object; numeric-looking IDs remain strings. See [Core Identity](../05-Code-Level-Design/02-Core/01-Identity.md).
