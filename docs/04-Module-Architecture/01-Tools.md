# 04.01 hyperraft-tools

## Responsibility

Owns reusable infrastructure-neutral binary and bounded concurrency
primitives. It has no HyperRaft project dependency and contains no Raft state.

| Package | Current owner |
| --- | --- |
| `io.hyperraft.tools.binary` | `BinaryReader` and `BinaryWriter` for bounded binary fields. |
| `io.hyperraft.tools.concurrent` | `ExecutorFactory`, `BoundedExecutorFactory`, `ExecutorSpec`, `ManagedExecutor`, and `ShutdownPolicy`. |
| `io.hyperraft.tools.concurrent.mailbox` | `BatchMailbox` and its factory/spec; the Disruptor adapter stays inside this package. |

Every framework-owned worker uses one bounded `ManagedExecutor` handle. A
caller owns its admission, completion, and close lifecycle. Mailboxes are
bounded and caller-driven; no worker is created per Group. No compression,
checksum, time, number, collection, or validation package exists in this
baseline. Do not add generic helper packages for domain behavior.


## Retained earlier design text

The material below is retained for traceability. Current implementation facts
above take precedence; retaining a sketch does not approve or implement it,
and this alignment does not declare Architecture Freeze.

<details>
<summary>Earlier design text (preserved verbatim)</summary>

# 04.01 hyperraft-tools

## Responsibility

Reusable non-domain binary utilities and shared execution infrastructure.

## Initial Structure

```text
binary
compression
checksum
time
number
collection
validation
```

Compression belongs here as a package, not a standalone Gradle module.

Initial compression types:

```text
NONE
LZ4
```

Future:

```text
GZIP
ZSTD
SNAPPY
```

## Boundary

Allowed:

```text
BinaryReader
BinaryWriter
Bits
Endian
Checksums
Time helpers
Number helpers
Compression primitives
Collection helpers
```

Forbidden:

```text
RaftUtils
GroupUtils
MembershipUtils
SnapshotUtils
SinkUtils
```

## Package Layout

```text
io.hyperraft.tools
├── concurrent
├── binary
├── compression
├── checksum
├── time
├── number
├── collection
└── validation
```

### Package Rules

- `io.hyperraft.tools` contains no Raft/domain semantics.
- Subpackages must remain independently reusable.
- Domain-specific helpers are forbidden.

## Shared execution infrastructure

`io.hyperraft.tools.concurrent` owns the stateless `ExecutorFactory` creation template
and its default bounded implementation. Pool specifications define name, parallelism,
queue capacity, and shutdown policy. `ManagedExecutor` owns one returned pool's
lifecycle; Client/Server retain and close their handles. No global pool registry,
per-Group pool, metrics, or domain scheduling belongs here. This extends Tools beyond
stateless byte utilities only for the explicitly shared execution infrastructure.

## Shared batch mailbox infrastructure

`io.hyperraft.tools.concurrent.mailbox` owns `BatchMailboxFactory` and the
Disruptor adapter. It has no domain dependencies and starts no threads. Mailbox
owners supply shared managed workers and retain lifecycle responsibility.
The contract and resource bounds are defined in
[Batch Mailbox](../05-Code-Level-Design/01-Tools/04-Batch-Mailbox.md).

</details>
