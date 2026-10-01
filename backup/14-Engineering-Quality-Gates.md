# HyperRaft Engineering Quality Gates

This document is the Source of Truth for production-code construction constraints. It absorbs still-valid engineering gates from earlier HyperRaft reviews without restoring old architecture or class names.

## Single responsibility

- one class has one primary reason to change;
- a class whose fields naturally split into independent groups should be split;
- orchestration classes coordinate owners but do not absorb Storage, Codec, Raft, State, Snapshot or Sink internals;
- do not create generic `Manager`, `Context`, `Task`, `Plan` or `Result` types without one precise responsibility;
- composition is preferred over inheritance.

## Size / complexity review gates

| Gate | Initial limit |
|---|---:|
| production Java class | 300 lines including comments/blank lines |
| method | 30 lines |
| method parameters | 5 |
| nesting depth | 3 |
| cyclomatic complexity | 10 |
| top-level types per file | 1 |
| public methods per class | 10 |

These are review/automation gates, not permission to build a 299-line God Class. A second independent responsibility requires decomposition earlier. Generated Codec/SBE code may be exempt only as generated output.

## Hot-path ownership

Every mutable Hot Path field has one identifiable writer. Cross-owner mutation is forbidden; communication uses `08-thread-model/09-Queue-Handoff.md`.

## API / domain modeling

- public APIs use domain names rather than anonymous same-type primitive lists;
- inclusive logical progress uses `*Index`, cross-system composite identity uses `*Position`, local physical address uses `*Location`;
- one capability has one canonical SPI unless a real compatibility requirement is documented;
- Core never parses application schema;
- low-level byte layouts remain behind their owning Codec/Layout.

## Binary format ownership

Every stable Wire/Persistent format has exactly one owner defining version, byte order, length, reserved bits, checksum/hash coverage, reader/writer and compatibility policy. Format changes are explicit version changes. Unknown/incompatible versions fail closed.

## Thread / executor rules

All HyperRaft-owned threads and bounded Executors are created through the runtime resource facility. No raw hidden Executor, unbounded queue, `CallerRunsPolicy`, or per-Group thread creation is allowed. External callbacks never mutate Agent-owned state directly.

## Failure handling

Impossible protocol/storage states become explicit Group error/quarantine states with reason/progress context. Hot Path code does not catch-and-ignore invariant failures or silently repair authoritative history.

## Construction vs validation phase

Per `13-Delivery-Phases.md`, production design/code is completed before unit/integration test implementation. Compilation and architecture/static checks are required during construction but are not correctness acceptance.

## Review checklist

- Can every mutable field name its writer?
- Does every async buffer/handle state its lifetime/generation?
- Does every cross-Agent record publish atomically?
- Is every queue bounded with explicit full behavior and return-path credits?
- Is every stable format owned/versioned/validated?
- Does every new abstraction remove real complexity?
- Is performance-specific complexity backed by a planned benchmark?
- Can recovery prove its boundary rather than infer it from local bytes?
