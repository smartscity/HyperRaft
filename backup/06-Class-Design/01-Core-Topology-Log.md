# Core Topology, Log and Discovery Classes

## Topology Classes

```mermaid
classDiagram
class Cluster {
  +ClusterId id
}
class Node {
  +NodeId id
}
class Group {
  +GroupId id
}
class Replica {
  +GroupId groupId
  +NodeId nodeId
  +Role role
}
class Role {
  <<enum>>
  LEADER
  FOLLOWER
  CANDIDATE
  LEARNER
}

Cluster "1" o-- "*" Node
Cluster "1" o-- "*" Group
Node "1" o-- "*" Replica : hosts
Group "1" o-- "*" Replica : consists of
Replica --> Role
```

`Role` is a value type owned by Replica, not an independent subsystem.

## Log

```mermaid
classDiagram
class Log {
  +append(LogEntry)
  +entry(index) LogEntry
  +match(index, term)
  +truncate(index)
}
class LogEntry {
  +index
  +term
  +kind
  +payload
}

Log "1" o-- "*" LogEntry
```

`Log` is the aggregate.

`LogEntry` is one record in that aggregate.

## Protocol Capabilities and Classes

Election, PreVote, Vote, Heartbeat, Log Replication, Commit, Read, ReadIndex, and Lease are protocol capabilities or mechanisms.

Class design for these capabilities follows:

```text
Capability
→ Ownership
→ State
→ Lifecycle
→ Invariant
→ Responsibility
→ Class / Method
```

