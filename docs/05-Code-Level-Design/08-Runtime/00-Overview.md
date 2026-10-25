# 05.08 hyperraft-runtime

```text
io.hyperraft.runtime
├── group
├── replica
├── state
├── storage
├── snapshot
├── sink
└── recovery
```

Naming rule:

```text
Runtime     = runtime state + entry point
Flow        = use-case orchestration
Coordinator = cross-component coordination
Executor    = focused execution capability
```

The optional [result-replication lane](09-Result-Replication.md) is a caller-driven
business extension authorized on 2026-10-25. Ordinary commands continue to use the
same typed apply path and independently benefit from bounded storage batching.
