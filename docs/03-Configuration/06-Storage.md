# Storage

## Goal

Define the stable local storage root while keeping Node and Group isolation automatic.

## User Configuration

Ordinary configuration provides only the storage base directory:

```yaml
storage:
  directory: ./data
```

## Node Isolation

The runtime derives a Node-local directory:

```text
./data/node-1
./data/node-2
./data/node-3
...
```

Different Node processes must not share the same Raft data directory.

## Group Isolation

The runtime further isolates local Group Replicas:

```text
./data/node-1/group-1001
./data/node-1/group-1007
./data/node-1/group-1020
```

Only Groups actually hosted by the current Node get local storage.

## Storage Content

Each local Group may own:

```text
log
metadata
snapshot
```

Exact physical file layout remains an implementation detail.

## Recovered State Is Not Configuration

Recovered:

```text
term
votedFor
Membership
log
snapshot
commit/apply progress
```

must never be represented as user configuration.
