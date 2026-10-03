# Batch Mailbox

## Ownership

`BatchMailboxFactory.create(MailboxSpec)` is the shared construction template.
`DisruptorMailboxFactory` returns an independent `BatchMailbox<T>` backed by a
multi-producer Disruptor RingBuffer and a caller-driven EventPoller. The adapter
alone imports Disruptor; consuming modules depend on the Tools contract.

`MailboxSpec` records an owner name, exact logical capacity, and maximum work per
drain. Backing storage is rounded to a power of two; atomic admission credits
preserve the requested capacity. Construction allocates slots but creates no
threads, executors, timers, metrics, or global registry.

## Publication and consumption

- `tryPublish` rejects null values and returns false when full or closed.
- Publication uses atomic admission and nonblocking ring claims. It does not call
  user code or wait for consumer capacity. An admitted publisher always publishes
  its claimed sequence before leaving the admission gate.
- Exactly one owner calls `drain`; concurrent or reentrant drains are unsupported.
- A drain opportunistically handles up to the configured batch budget; it does not
  delay the first item to fill a batch.
- A slot is cleared and released before its consumer callback. Reentrant publication
  is supported, including a coalesced apply command scheduling its next turn.
- A throwing callback is considered consumed. The exception reaches the caller;
  later work remains available for explicit failure or a subsequent drain.
- `close` atomically stops admission and waits for admitted producers to finish the
  short publication section. It invokes no callbacks and does not discard work.
  The consumer owner must then drain remaining work to execution or rejection.

## Current integration

Runtime StateStripe uses this mailbox for typed StateWork, with one existing
managed State worker per stripe. The stripe owns query credits and shutdown;
its single worker serializes Apply and Query, processes bounded batches, and idles
when no published work is available. Shutdown lets an executing callback finish
and rejects remaining work. Group count does not create additional worker pools.

ReplicaInbox remains independently bounded and fair between peer and append lanes.
ReadIndexBatches is dispatcher-owned and uses a plain collection; it needs no
cross-thread queue. Neither is mechanically replaced by a Disruptor.

No performance result is implied by this integration. Benchmark execution is
outside this task.
