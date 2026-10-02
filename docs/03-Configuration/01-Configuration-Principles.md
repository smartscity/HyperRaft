# Configuration Principles

## 1. Configuration Is Not Runtime State

Configuration answers:

```text
Which Cluster does this process belong to?
Who is this Node?
Which logical GroupIds exist?
How are Nodes discovered?
Where is local storage?
```

Runtime Raft answers:

```text
Which Replica is Leader?
What is the current term?
What is the persisted Membership?
What are commitIndex and appliedIndex?
```

Do not mix the two.

## 2. Desired Group Assignment Is Calculated

Do not manually configure:

```text
Node-1 hosts Group-1001
Node-1 hosts Group-1002
```

Instead:

```text
Configured GroupIds
        ↓
Control Plane Placement
        ↓
desired GroupId -> ClusterId and Replica Nodes
        ↓
authorized initial Membership or reviewed MembershipChange
        ↓
effective Membership
```

The current Node hosts a Group Replica only when effective Membership includes it. Recalculating desired Placement does not change that Membership.

## 3. Leader Is Group-Local Runtime State

Leader/Follower/Learner belong to a Replica, not to a Node.

```text
Node-1
├── Group-1001 Replica -> LEADER
├── Group-1002 Replica -> FOLLOWER
└── Group-1003 Replica -> LEARNER
```

There is no Node-global Leader role and no Cluster-global Leader.

## 4. Group Membership Is Not User Configuration

Brand-new Group Membership is derived from:

```text
Group Placement
+
Cluster Nodes
+
Replica Policy
```

Existing Group Membership is recovered from durable Raft state.

Ordinary user configuration contains no per-Group initial Member list.

## 5. Existing Domain Types Are Reused

Use existing:

```text
ClusterId
NodeId
GroupId
Node
Endpoint
Member
MembershipRole
Membership
```

Do not create duplicate configuration-domain wrappers for Groups or Membership.

## 6. Spring Is an Adapter

Core configuration contracts do not depend on:

```text
Spring
@ConfigurationProperties
Micrometer
Actuator
YAML
```

The Spring Boot Starter converts external properties into Core types.
