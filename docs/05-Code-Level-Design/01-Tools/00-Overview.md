# 05.01 hyperraft-tools

## Package

```text
io.hyperraft.tools
├── binary
├── compression
├── checksum
├── time
├── number
├── collection
└── validation
```

Binary utilities are stateless and contain no domain semantics. The shared execution
infrastructure described in Module Architecture additionally provides an ExecutorFactory
base and individually owned ManagedExecutor handles.

The caller-driven batch mailbox package is `io.hyperraft.tools.concurrent.mailbox`.
Its [contract](04-Batch-Mailbox.md) owns publication, capacity, and shutdown semantics.
