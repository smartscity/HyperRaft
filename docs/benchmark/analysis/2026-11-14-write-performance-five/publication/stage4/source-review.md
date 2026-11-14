# Stage 4 independent architecture and safety review

Status: **source review PASS after corrections**. Runtime 256, Server 32 and all 203 integration tests
have passed on the combined source, with zero failures/errors/skips. This document
is not a timed performance result or a proof of all Raft behavior.

| Owner | Responsibility and reviewed boundary |
|---|---|
| ProtocolShard | One node-endpoint task composes bounded receive, Replica work and publication. The same node pool is retained; storage, State and result work stay independent. No protocol call occurs inside the native receive callback |
| ReplicaDispatcher / ReplicaDispatchGeneration | Compatibility facade and one execution generation. Old tasks/tickets capture their original generation. Close refuses new work; only actual exit satisfies the read-only proof |
| ReplicaSchedule | One deduplicated ready identity and indexed timer per registered Replica. No owner call or wake callback under its monitor; signals during a turn win over stale deadline publication |
| Existing protocol owners | Election, read, transfer, governance and Snapshot retain their state and deadlines. Scheduling consumes eligible maintenance times instead of inventing a second protocol state machine |
| AeronPeerDuty / AeronPeerGeneration | Single-caller native duty and generation-scoped handles. Active native calls defer release; legacy restart requires successful previous release; stopped old tasks cannot use replacement handles |
| AeronPeerOutbound | Original bounded accepted-send ownership. One priority queue schedules eligible attempts fairly; retries retain immutable frame identity and original expiry. Publication still does not mean remote ACK or commit |
| PeerTransportRelease | One actual native release attempt/result, independent from protocol and storage exit. Reentrant close callbacks cannot join themselves; release failure never becomes successful proof |
| ServerLifetime / ServerLifecycle | Explicit startup/stop/close and entered-hosting ownership, composed with resource actions outside monitors. Owner/self-close is finalized on the existing bounded administration lane; external callers await the same completion |
| HostedReplicas / existing retirement objects | Routing withdrawal and retained accepted-I/O retirement identities. Execution exit alone cannot release log handles or the hosting lease |

Patterns: additive capability and Strategy for driven/legacy providers; Composite
for network/Replica duty; explicit generation and scheduling State; readiness
Adapter. No new executor, per-Group worker, generic Manager or protocol state bag
was introduced. Three related mutable lifecycle fields were not appended to the
public facade: the lifecycle transition and completion invariants have explicit
owners instead.

## Findings corrected before acceptance

1. Waiting for dispatcher exit under an execution or public Server monitor could
   deadlock an owner callback that reentered close. State claims and waits are now
   separated. Native close, startup and hosting callback reentry have dedicated
   tests. Existing serial ensure/destroy admission is drained before resource close.
2. A Snapshot publication that synchronously failed could immediately resignal
   itself indefinitely. Both the deadline and actual resend decision now enforce
   the existing heartbeat interval from the attempt time; the chunk ACK timeout
   is unchanged. Continuous failure is tested through the real Dispatcher path.
3. A peer owned by Snapshot could retain an expired Append flight that no longer
   had an executable retry. Timer aggregation excludes both needs-Snapshot and
   already-transferring peers without deleting flights early. The transition from
   Append through compaction to Snapshot is tested.
4. An external wake callback exception could skip the no-active-task exit check.
   The check now runs in finally; the exception still propagates and cannot forge
   or indefinitely omit the actual exit proof.
5. A terminated legacy Dispatcher could leave independent peer admission marked
   healthy. The strategy observes its captured exit proof and retires the endpoint
   on unexpected exit. It reports a generic failure because the existing proof
   intentionally carries exit, not the worker's original exception.

## Preserved safety and measurement limits

- Same local-durable commit qualification, term fencing, current-term quorum,
  original window/entry/byte bounds, committed Apply and business-result rules.
- Same persistent bytes, DATA/journal force order and metadata publication. Unified
  WAL is not implemented. Native successful publication remains distinct from ACK.
- Stop drains accepted storage before closing resources. Cancellation is not exit.
  Failed native close or unproved storage drain retains handles/lease and reports
  failure rather than claiming shutdown completed.
- The 100 microsecond requested idle/retry wait is not an OS wake-latency guarantee.
  One entered Replica turn is not forcibly preempted by the outer turn budget.
- The four-worker protocol/I/O pool is unchanged. One formerly occupied loop slot
  becomes available; this topology difference must accompany the performance data.
- The existing receive decode still creates byte arrays. This stage does not claim
  zero allocation, whole-path zero copy, lower CPU, or a twofold performance gain.

The component failure iterations, corrected fixtures and final XML must remain
available. Overlapping repeated test counts are not summed. Final combined
integration and hosted Benchmark evidence are recorded separately.
