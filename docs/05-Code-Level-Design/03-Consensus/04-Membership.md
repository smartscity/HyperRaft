# Membership

Consensus uses the effective `GroupMembership` from Core for election and commit decisions. Stable and Joint quorum behavior belongs to `MembershipConfiguration`; Consensus delegates to that domain rule. Runtime owns durable configuration transitions and the transient membership change operation.

```java
GroupMembership.hasQuorum(acknowledgedNodeIds)
ElectionPolicy.evaluate(vote, state, effectiveGroupMembership)
Quorum.reached(effectiveGroupMembership, replicatedNodeIds)
```

The configured voter set and Joint majority rule are read from the same effective log-backed membership. Learners are never counted for election or commit. No second Consensus-owned membership state exists.
