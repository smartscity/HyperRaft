# Typed write result and Example gap review

## Authorized scope

Implement `Command<R>`, synchronous `<R> R StateMachine.apply(Command<R>)`, direct typed
Client execute, bounded response encoding, and public write retry selection. No business
envelope, receipt query, result cache, Sink workaround, new persistence format or benchmark run.
Write RPC version 4 rejects the previous version rather than silently downgrading.
The Example exposed a separate ReadIndex failure after Snapshot compaction; the owning
Runtime now anchors confirmation to the committed index and term.

## Object model and ownership

- Business owns immutable/stable R and deterministic transformation on every replica/recovery.
- `PendingApplyResults` owns bounded ephemeral correlation by full immutable LogEntry identity.
- `WriteApplication` owns pre-append binding, eligible encoding, terminal state and one release.
- `WriteReceipt` owns Leader-term/deadline/applied-progress response eligibility.
- Transport owns status/body encoding, byte bounds, and outbound queue admission.
- `RecordResultCodec` owns the shared record-value dialect without manufacturing Queries.
- Client exchange owns retry policy and typed decoding. Default BOOTSTRAP is preserved;
  NONE permits only one target attempt. Ambiguous successfully offered writes are never resent.

ReplicaRuntime gained a delegating append overload, not result state or an encoding algorithm.
ApplyGroup gained one cohesive result ledger. No existing core class gained three mutable fields.
No network send or user continuation runs from WriteApplication on the State stripe. Application
codec execution is synchronous and must honor the bounded/nonblocking callback contract.

## Pattern opportunities and review

| Problem | Pattern | Decision |
|---|---|---|
| Native application payload/result | Adapter | Reuse TypedStateMachineApplier and codec boundaries |
| Local waiting lifecycle | State/value owner | Explicit enum in one small cohesive owner; no class per state |
| Retry choice | Policy | Two closed named policies; no new generic retry framework |
| Result correlation and credits | Domain collection | Encapsulate exact-entry map and admission semaphore |
| Shared result dialect | Composition | Shared codec, no artificial Query wrapper |
| Observability | Decorator | Existing observed applier forwards the new operation |
| Construction | Factory/Assembler | Reuse existing assembly; no dependency bag |

ReadIndex message construction remains in the peer adapter, with log term supplied by the
composition root. The follower's compacted-prefix validation and current-term correlated
voter-success gate are unchanged. No membership, commit or durable-write guarantee is weakened.

## Verification and limits

Focused units and real Aeron typed-write tests cover direct business acceptance/rejection,
three-replica execution, valid-waiter-only encoding, fast single-node registration, oversize
results, exact-entry identity, expiry/close/credit reuse, malformed result decode and NONE retry.
SnapshotReadIndexIntegrationTest covers all-voter compaction, reading at the snapshot boundary,
then another write/read. Full-build execution is reported separately from these design claims.

This is a public Java and write-wire compatibility break. Deploy clients and servers together;
custom applications must implement the generic apply contract and appropriate result codec.
Existing command log payloads and snapshots retain their formats. Tests provide evidence, not
proof of protocol correctness. No performance/latency/throughput target has been verified.
