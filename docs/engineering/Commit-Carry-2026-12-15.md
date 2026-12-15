# Commit sharing behind a queued tail acknowledgement

## Scope and pre-change audit

Base `ff2bc94`. The prior [empty workload stage traces](../benchmark/analysis/2026-12-15-write-ablation/evidence/empty/raw.zip)
contain a standalone commit of index 34 on `node-3/group-1` in
`16-diag-cpu`. A second ACK of 34 followed about 0.49 ms after submission,
then entries 35 through 66 were reserved before the commit became durable.
Count `COMMIT_SUBMITTED` on the ACK dispatcher thread only. The storage
worker emits the same marker for a commit already sharing an append.
All three standalone submissions in this trace had another ACK of the
same index before `COMMITTED`. Only one also had a reservation beginning
at the next index. In `18-diag-after`, both standalone submissions had
another ACK but neither had that reservation. Queue arrival times are
unknown. These examples cannot predict the hit rate.

A structural screen covered 691 production Java files. Core and Consensus
have no screened infrastructure imports. The existing replication flow,
inbox and runtime facade each exceed 400 lines. Keep the new eligibility
rule and idle commit decision out of those owners.

| Priority and audit categories | Concern and action |
| --- | --- |
| P0 B G K M | Keep the existing single storage operation, current-term quorum, credit, durable commit and Apply requirements. No reply can grant a second vote or wait for a future arrival. |
| P1 A D E N O | Use a scoped, stateless decision on the dispatcher. Preserve message order and local control priority. No buffering, recursion or retained response. |
| P1 C F H L | Use the existing request identity, membership, append eligibility, assembler and bounded peer inbox. No new public API, storage record, wire field or protocol error. |
| P2 I J P | Retain per-reply ACK markers and the existing force observations. Do not infer the cause of a standalone force from a timing probe alone. |

## Pattern opportunities

| Problem | Candidate pattern | Decision |
| --- | --- | --- |
| A qualified tail faces one extra response | Strategy and Decorator | Select an optional idle-ACK handoff at assembly. Delegate the actual carrier decision unchanged. |
| Queue arbitration | Specification and Command | Check a single peer head, decode outside the producer lock and recheck identity and priority before ownership transfers. |
| Correlation | Value Object | Use the tracked data request, its sent boundary and exact peer, request ID and term. ReadIndex probes have independently allocated identities. |
| Composition | Factory, Adapter and Pipeline | Reuse the assembler, peer codec, durable log port and ordered publication mechanism. No new queue, State machine, handler chain, Facade, Composite, Builder or Abstract Factory. |
| Observation | Observer | Keep the original acknowledgement and storage markers without a new diagnostic state owner. |

## Decision and checks

`hyperraft.experimental.commitCarry` defaults to false and requires the
existing ordered write pipeline. Only a validated advancing response at
an idle Leader can use the policy. Before the ordinary handoff, require
a quorum that already covers the entire durable tail, a queued append,
no held reservation and no higher priority work. One additional queued
reply can be consumed only if it is the sole peer message and confirms a
live data request through that exact tail. Stale IDs, heartbeats, conflicts,
higher terms and ReadIndex replies retain their original handling. The
second observation cannot increase the already qualified index or submit
storage. The ordinary handoff rechecks queued work, term and deadline.
Any ineligible successor keeps the immediate standalone commit.

## Architecture review

- `ReplicaInbox` owns arbitration under the same producer monitor. Its
  shared head check releases the lock during decode and rechecks priority
  and object identity before removal. The existing FIFO and accounting
  remain authoritative.
- `LeaderReplicationSession` owns correlation and progress. The additional
  ACK cannot refer to a future index because the durable tail is already
  qualified. The dispatcher has no in-flight storage operation at this
  decision, so the tail cannot advance during the check.
- `LeaderAppendFlow` retains sealing, term pinning and receipt ownership.
  The first newly queued batch still obeys the configured seal, including
  the existing `commitSharing` option for due partial batches. The durable
  publication and Apply notification paths do not change.
- `ReplicationResponseHandler` forwards separate idle and post-commit
  callbacks. The extra final binding points to an existing owner. It keeps
  the optional peer check off storage continuations. The assembler selects
  the implementation once. No lifecycle state, worker, queue, resource
  budget, dependency direction or protocol contract changed.

## Design pattern review

`CommitCarry` decorates the original idle handoff as a dispatcher-only
Strategy. Five immutable collaborator references suffice. The existing
assembler, codec Adapter, session, bounded inbox and storage pipeline keep
their responsibilities. A State machine or an additional scheduler would
require a transition or future arrival to manage. This decision ends in
the same turn. No existing protocol switch grew and no mutable field was
introduced for this option.

## Correctness evidence

The targeted runtime run on 2026-12-15 passed 122 tests with zero skips,
failures or errors. This includes the 12 cases in
`PairedAcknowledgementTest.IdleCommitCarry` and a transfer arriving during
decode in both `ReplicaInboxBackpressureTest` and `LeanInboxTest`.

The manual storage executor held the worker while two responses through
index 33 and a successor were available. The journal observer saw the
following forces from the first data append through local persistence
of index 34. Both variants used `commitSharing` and the v2 journal.

| Selection at assembly | Force sequence | Durable tail | Durable commit |
| --- | --- | ---: | ---: |
| Off | DATA, METADATA, DATA | 34 | 33 |
| On | DATA, DATA | 34 | 33 |

The startup selection survived reversing the property after assembly.
Before worker execution the successor receipt stayed pending and commit
remained at 1. The opt-in journal reopened with commit 33 and tail 34.
Both variants needed a new quorum for 34, then a final METADATA force
with no successor. The journal reopened at commit 34 in each case.

Higher terms, duplicates, conflicts, malformed payloads, an extra queued
response, a missing successor, a stale term pin and a real ReadIndex probe
all preserved the standalone publication. Executor rejection failed the
receipt and left commit 1 on reopen. Shutdown waited for the accepted
publication and recovered commit 33 and tail 34. These checks establish
the controlled force sequence. They do not measure throughput or the
frequency of this opportunity under real traffic.
