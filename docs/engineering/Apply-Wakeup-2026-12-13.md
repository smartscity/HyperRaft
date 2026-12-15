# State stripe wakeup

## Decision before implementation

The current [State stripe](../05-Code-Level-Design/08-Runtime/03-State-Storage.md#current-state-stripe-mailbox)
parks for 1 ms after an empty drain. The existing
[storage wakeup](Normal-Write-Commit-Wakeup-2026-11-05.md) signals the
Replica dispatcher. The State worker has a separate lifetime and can still
be idle when a committed command arrives. The interval of interest here
starts after durable commit publication. Time inside the previous commit
force cannot be saved by waking this worker.

At stripe construction, `-Dhyperraft.experimental.applyWakeup=true` selects
a notification strategy. Leave it unset to keep timed polling. The option
is independent of the journal and the replication window. One worker still
drains each [mailbox](../05-Code-Level-Design/01-Tools/04-Batch-Mailbox.md).
The Server owns the same managed executor.

### Architecture screen

At base `0fb9972` the structural screen covered 684 tracked production Java
files, including 21 in Runtime State. It detected no direct Aeron, file
channel, RocksDB or Netty imports in Core or Consensus. The targeted risks
below concern idle scheduling only.

| Priority and audit areas | Risk and owner |
| --- | --- |
| P0 B G K M | A wakeup must never advance a Group. The existing mailbox owns accepted commands. The stripe serializes callbacks, handles interruptions and rejects queued work after shutdown or failure. |
| P1 A C D E N O | Keep the wait mechanism beside the worker. One binary permit per stripe coalesces producers and prevents an unbounded notification backlog. No waiter per Group. |
| P1 F H L | Construct the idle policy once in Runtime. Keep the existing lifecycle, typed failures, Tools mailbox adapter and group assignment. |
| P2 I J P | Add no protocol metrics, diagnostic callbacks, timer thread or other queue of State commands. |

## Pattern opportunities

| Problem | Candidate pattern | Decision |
| --- | --- | --- |
| Default and optional idle behaviour | Strategy and factory method | Select once during construction. The idle strategy knows nothing about Group identities, commands or storage. |
| Publication and close race with sleep | Observer and binary signal | Use a JDK synchronizer with one waiting consumer and one retained permit. No application callback runs on a signalling producer. |
| Ordering and capacity | Command and Adapter | Reuse typed StateWork, CommittedApply and the bounded Tools mailbox. No wrapper per publication or new admission credit. |
| Shutdown and failure | State | Keep the existing stripe lifecycle. A second lifecycle, builder or public scheduling API would duplicate ownership. |

## Handoff and acceptance

Publish an Apply, Query or auxiliary command before signalling. Publish
closure before signalling shutdown. A producer between the last empty poll
and the wait leaves a permit. Concurrent publications may share that permit
because every return from waiting leads to a new lifecycle check and a
drain. A stale permit costs one extra pass. A 10 ms fallback rechecks the
queue even if a producer stalls after publication. Signalling never acquires
a business lock or interrupts a callback.

Exercise pre-signalling, multiple producers, parking, interruption, overload,
bounded reentrant Apply, FIFO order across Groups, callback failure and
terminal rejection. Compare publication-to-business execution and process CPU
separately from commit persistence. No conclusion about the time spent in
storage follows from this mechanism.

## Architecture and design pattern review

`StateStripe` retains its existing lifecycle and credits. All three successful
publication paths now use the same private handoff. No rejection produces a
notification. The worker still executes at most the mailbox drain budget
before returning to its loop. A hot Group that exhausts its Apply budget
queues its next command at the tail.

`StateStripeIdle` selects either the existing polling behaviour or one
per-stripe binary synchronizer. The JDK synchronizer handles the single
consumer's timed wait and interruption. Concurrent producers set the same
ready state. They cannot accumulate permits or select the next command.
No application object, Group reference or dedicated worker is stored
in the notification. No persistent format, Raft rule, public contract,
module dependency or existing mutable field count changed.

`StateStripeWakeupTest` exercises the permit before and during a wait,
isolates stripes and checks reentrant FIFO order against a cold Group
and Query. It inherits the existing interruption, failure, overload
and shutdown cases with notifications enabled. The unmodified original
tests continue to exercise the default strategy.
