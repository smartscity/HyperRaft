# Storage

## Goal

Define the stable local storage root and log segment size while keeping Node and Group isolation automatic.

## User Configuration

Ordinary configuration provides the storage base directory and an optional log segment size:

```yaml
storage:
  directory: ./data
  segment-bytes: 16777216
```

`segment-bytes` defaults to 16 MiB. It must be between 64 KiB and 1 GiB, inclusive. Changing it affects future segment rotation; existing segment files retain their contents. This setting controls physical rotation and does not change Raft durability or commit semantics.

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
