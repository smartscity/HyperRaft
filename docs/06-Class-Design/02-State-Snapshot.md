# State and Snapshot Classes

## StateMachine / ManagedState

```mermaid
classDiagram
class StateMachine~S~ {
  <<interface>>
  +apply(S, Command)
  +query(S, Query) Response
}
class ManagedState~S~ {
  +state() S
  +capture() Snapshot
  +restore(Snapshot)
  +close()
}
class Snapshot {
  +index
  +term
  +membership
  +applicationState
}

StateMachine --> State : apply / query
ManagedState --> State : owns state / snapshot boundary
ManagedState --> Snapshot : capture / restore
```

`StateMachine` owns application behavior.

`ManagedState` owns application-state lifecycle.

`Snapshot` is the recoverable state produced and consumed by ManagedState.

## Snapshot

Snapshot is a single recoverable model:

```text
Snapshot
├── index
├── term
├── membership
└── applicationState
```

The application-state representation is selected by ManagedState.

Physical serialization and persistence remain Runtime / Codec / Storage responsibilities.
