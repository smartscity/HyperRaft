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

## Experimental write journal

For an isolated experiment, set `-Dhyperraft.experimental.journalV2=true`
on each server before opening a **fresh, empty** replica directory. Keep
the flag for every restart of that directory. Use a pre-existing durable
storage root. This process option is independent of ordered write admission.
It does not convert existing v1 or legacy logs. Disabling it cannot downgrade
a journal. Never mix binaries against a journal or delete its guard to bypass
recovery. See [format and failure handling](../05-Code-Level-Design/05-Storage/08-Publication-Journal.md).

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
