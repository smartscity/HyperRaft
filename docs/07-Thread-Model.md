# HyperRaft Thread Model

Runtime execution units use the Aeron-style Agent model.

These Agents are HyperRaft runtime components, not Aeron framework classes.

## ReplicaAgent — Raft Protocol Driver

Drives multiple local Replicas:

- polls API / peer input;
- drives election, heartbeat, Log Replication, and commit protocol processing;
- handles protocol timers;
- coordinates bounded handoff;
- propagates explicit backpressure.

It does not execute application StateMachine logic or blocking storage IO.

## StateAgent — Managed State Executor

Owns application-state execution:

- coordinates ManagedState;
- executes `StateMachine.apply(state, command)`;
- executes safe `StateMachine.query(state, query)`;
- advances applied progress;
- captures a consistent Snapshot through ManagedState;
- restores ManagedState during recovery.

## StorageAgent — Persistence Executor

Owns physical durability work:

- Log append;
- batch IO;
- force / fsync;
- durability completion;
- persistent data access required by Recovery.

## SnapshotAgent — Snapshot Worker

Owns expensive background Snapshot processing:

- serialization / preparation;
- verification coordination;
- background Snapshot work.

The exact file-IO boundary between SnapshotAgent and StorageAgent follows Storage ownership.

## Runtime Flow

```text
ReplicaAgent
    │
    ├── StorageAgent
    │      └── Log / durability
    │
    └── StateAgent
           ├── StateMachine
           └── ManagedState
                  │
                  └── Snapshot
                         │
                         ▼
                   SnapshotAgent
                         │
                         ▼
                   StorageAgent
```

## Rules

- single-owner mutation;
- no one thread per Group;
- bounded cross-Agent handoff;
- no hidden executor;
- explicit backpressure.
