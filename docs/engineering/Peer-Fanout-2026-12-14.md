# Reusing replication bodies during Leader fan-out

## Scope and audit before implementation

Baseline `b111a0c`. The earlier [polling profile](Write-Tuning-2026-12-13.md#sampling-scope)
identified the Replica dispatcher among CPU consumers. The
[write lookahead traces](../benchmark/analysis/2026-12-13-write-lookahead/final-report.en.md#logical-batches-force-calls-and-replication-ranges)
recorded 12 data sends from six logical batches in the all-options case.
These counts cannot establish a CPU share or prove identical requests.
The production send path currently calls `RaftPeerCodec.encode` once per
peer, even when the same immutable body would suffice. That includes
iterating the entries twice and obtaining defensive payload copies.

The repository-wide structural screen examined 688 tracked production Java
sources. It found no screened infrastructure imports in Core or Consensus.
LeaderReplicationFlow already has 454 lines. Keep the encoding choice,
body matching and byte ownership outside that orchestration object.

| Priority and categories | Scope and safeguards |
| --- | --- |
| P0 B G K M | Retain one window admission, correlation ID, send, completion and observation per peer. Share no transport buffers, futures, ACKs or commit decisions. Stop and transport rejection remain effective at every send. |
| P1 A D E N O | A call-local sender owns at most two encoded bodies for an append and its optional continuation. No cross-turn cache, lifecycle flag or collection of peer state. |
| P1 C F H L | Reuse the full immutable Replication value and the existing codec and PeerMessage adapter. Keep typed errors and existing payload bounds. Do not change the wire, protocol, persistent format or public API. |
| P2 I J P | Keep observations per request. Use test-only counting around the real encoder and the existing comparison harness. |

## Pattern opportunities

| Problem | Candidate pattern | Adopt and reason |
| --- | --- | --- |
| Per-turn encoding | Strategy and factory method | Yes. The channel samples the opt-in once, then selects direct sending or a scoped sender for multi-peer append plans. |
| Repeated serialization | Decorator and Value Object | Yes. A dispatcher-local sender reuses a successfully encoded body only on full request equality. The immutable request protects term, leader, prefix, commit, entry kinds and content. |
| Sender lifecycle | Adapter and Command | Reuse the peer adapter, existing plan and session requests. A fresh peer envelope copies the bytes on every send. No additional queue, observer, handler chain, state machine or retry policy. |
| Assembly | Builder and Abstract Factory | No. No new public options object, construction graph, facade or family of adapters is needed. |

## Decision and validation plan

`hyperraft.experimental.peerFanout` defaults to false. Only a call to
`sendAppend` or `sendContinuation` with multiple offers may use a new
sender. It keeps up to two bodies of at most 64 KiB each until that
synchronous loop returns. Additional distinct values are encoded normally.
Failed encoding never installs a body. Each transport call keeps its own
copied payload, endpoint and completion. Heartbeats, retries, catch-up,
votes, snapshots and ReadIndex remain direct. The
[Replica write contract](../05-Code-Level-Design/08-Runtime/02-Replica.md#shared-publication-pipeline)
and [peer SPI](../05-Code-Level-Design/06-Transport/01-SPI.md) still apply.

Check the default and enabled selections, two-body reuse, mismatched
requests, the size limit, codec failures, independent envelopes and
out-of-order transport completions, rejection and close. Verify the
real Leader path with multiple peers. Compare CPU per transfer alongside
throughput and P99. Fewer body encodings alone cannot establish an
end-to-end gain.

## Architecture and design pattern review

* `ReplicaPeerChannel` selects a `ReplicationSender` for the current
  plan. It retains one immutable startup choice. The direct path still
  uses the existing codec independently per offer.
* `ReplicationFanout` decorates that path. Its two private slots are
  confined to the dispatcher's stack for one loop. The peer envelope
  takes a defensive copy, so no asynchronous completion or retry
  retains the sender. Any further distinct body uses the ordinary
  encoder without eviction. Exceptions propagate at the same call site.
* `LeaderReplicationFlow` passes the selected strategy to its existing
  per-peer admission and transmission steps. It gains no state, cache
  logic, branch or constructor dependency. Session tracking still
  precedes transport. There is no additional consensus decision,
  lifecycle, executor or change to the receiver.
* `ReplicationFanoutTest` counts calls to the real encoder for two
  bodies across four offers. It separately checks startup isolation,
  different header fields, payloads and entry kinds, a third distinct
  body, the codec size limit, independent rejection and stop. This
  deterministic test cannot measure a reuse rate under load.
