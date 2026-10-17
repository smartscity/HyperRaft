# StateMachine

The application supplies one `io.hyperraft.core.state.StateMachineFactory`
for `HyperRaftServer.createTyped` when Group-local StateMachine instances
must be constructed during recovery or dynamic hosting. Its current contract
is `StateMachine create(GroupId groupId)`; `StateMachine` is non-generic.
Existing `createTyped` overloads also accept an explicit map of Group IDs to
StateMachine instances. The [Server class design](../05-Code-Level-Design/10-Server/01-Server.md)
lists the current assembly entry points.

Only a locally hosted Group receives a StateMachine. A factory may be shared,
but it must return a distinct mutable instance for each Group; null or reused
instances fail assembly. Runtime serializes that Group's apply, query, and
Snapshot callbacks on one shared State stripe. Implementations must not make
business state mutation depend on wall-clock time, randomness, network calls,
or asynchronous work. An unhosted Group does not create a StateMachine,
Replica, or Group storage directory.

## Retained earlier design text

The material below is preserved for traceability. Where it differs from the
current implementation described above, it is historical or proposed design,
not the current API or evidence of implementation approval. This alignment
does not approve a future design or Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

# StateMachine

The current typed `StateMachine` supports command apply and query. A single-Group Spring application may provide one `StateMachine` Bean; multiple hosted Groups provide a `StateMachineFactory` Bean that returns distinct instances. Server assembly also accepts an explicit `Map<GroupId, StateMachine>` through `createTyped`. One optional `CommandCodec` serves the application, defaulting to deterministic record encoding. Startup restores a published Snapshot when present, then replays only the committed log tail before protocol admission. A StateMachine that supports Snapshot capture/restore implements the optional `SnapshotStateMachine` capability; business code owns its image encoding and stable captured state. Groups without that capability continue to use committed-log replay when their full history is retained.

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
        StateMachineFactory stateMachineFactory,
        Collection<PayloadCodec<?>> applicationPayloadCodecs);
```

The factory and application payload codecs are passed directly to Server creation; no intermediate application binding or type-based factory lookup is needed. The [PayloadCodec contract](../05-Code-Level-Design/06-Transport/03-Message-Codec-Handler.md) handles concrete wire payloads outside deterministic StateMachine apply; it does not create or share StateMachine instances.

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

</details>
