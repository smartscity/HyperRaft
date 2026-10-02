# StateMachine

## Goal

Define the application integration point for each local Group Replica.

## StateMachineFactory

Keep:

```java
public interface StateMachineFactory {

    StateMachine<?> create(
            GroupId groupId);
}
```

Server API:

```java
HyperRaftServer.create(
        ServerConfig config,
        StateMachineFactory stateMachineFactory);
```

The factory is passed directly to Server creation; no intermediate application binding or type-based factory lookup is needed.

## Creation Rule

Only when effective Membership includes the current Node as a Group Replica, after recovery or explicitly authorized first creation:

```text
local Group Replica
    ↓
StateMachineFactory.create(groupId)
```

A Group not hosted by the current Node must not create:

```text
StateMachine
Replica runtime
Group storage directory
```

## Isolation

Every local Group Replica receives its own mutable StateMachine instance.

Example:

```text
Node-1
├── Group-1001 -> AccountStateMachine A
├── Group-1007 -> AccountStateMachine B
└── Group-1020 -> AccountStateMachine C
```

Mutable instances must not be shared between Groups.
