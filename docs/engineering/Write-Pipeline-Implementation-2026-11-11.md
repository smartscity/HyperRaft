# Write pipeline implementation without execution gates

> Follow-up: validation and Actions Benchmark are now authorized. See
> [current validation evidence](Write-Pipeline-Validation-2026-11-11.md).
> The source-only status below records the preceding implementation checkpoint.

Status: **IMPLEMENTED_UNVERIFIED** (source changes only). Build, tests, static checks, architecture
acceptance, Benchmark and Actions: **NOT_RUN**, explicitly deferred by the user.
No performance improvement or correctness acceptance is claimed. Historical
reports and unrelated workspace edits remain unchanged. Changes stay uncommitted
until the deferred verification requirement is resolved.

## Authorized scope

On 2026-11-11 the user requested implementation of all changes in the preceding
write-path optimization analysis, without running any verification or Benchmark.
This includes bounded protocol progress, accepted-memory replication, storage
channel reuse and recoverable metadata journal, State wakeup, and striped result
delivery with indexed deadlines and reduced copying. Existing window defaults,
business execution, election rules and success/failure meanings are retained.
There is no merge, release, deployment or new performance-run authorization.

The persistent metadata redesign is the explicitly identified design change in
the approved scope. Its compatibility and migration contract is documented
separately before implementation; it must never silently let an old reader use
a stale checkpoint to truncate acknowledged entries. Old formats remain readable
by the new reader, while an old binary must reject an activated new format.

## Owners and collaboration

| Owner | Responsibility and invariant | Execution boundary |
|---|---|---|
| Accepted leader-log collection | Bounded immutable accepted prefix and term identity for replication; does not redefine durable lastIndex | Replica protocol owner |
| Replica progress round | Bound completion/ACK work and coalesce repeated commit/replication decisions | Existing Replica dispatcher |
| OrderedStorageQueue | Ordered durable work, batching and retained-work credits | Shared managed storage workers |
| Metadata journal and active segment | Force ordering, bounded journal/checkpoint recovery and file-handle lifetime | Storage I/O workers, exclusive recovery/close |
| State work signal | Remember a wake permit for an existing stripe; never execute business work on a publisher | Producers signal, State stripe consumes |
| Result stripe | Own Group receipts, readiness, indexed deadlines and terminal delivery; no user callback on State/Replica | Fixed server-managed workers |
| Server resource owner | Close owned log handles after accepted Runtime and State work stops, including assembly failures | Existing server lifecycle |

Replica/Server facades remain orchestrators. The new mutable collections and
file resources belong to cohesive owners, not additional state bags in those
facades. Core remains infrastructure-free and no Group receives its own thread
or executor. Existing public write APIs and wire payloads retain their behavior.

## Pattern decisions before code

| Problem | Pattern | Decision |
|---|---|---|
| Accepted-prefix bounds, identities and retirement | Domain collection / Value Object | Central owner of contiguity, term and credits |
| Completion and State wakeup | Observer / signal | Nonblocking notification only; reuse existing workers |
| Per-round batching and fair progress | Policy object / existing typed Commands | Bound work and merge redundant decisions, not failure receipts |
| Durable metadata updates | Journal / explicit lifecycle / Storage Adapter | Central recovery and failure ownership, versioned activation |
| Fixed result execution stripes | Composition / Factory / existing lifecycle | Assemble once from existing bounds; no per-Group pools |
| Request deadlines | Indexed domain collection | Bound retained entries and avoid per-completion linear search |
| Runtime and Server entry points | Existing Facades | Delegate to owners instead of accumulating algorithms |
| Strategy / Abstract Factory / Builder | No new general hierarchy | No new selectable performance modes or product family |
| Chain / Composite / Specification | Not introduced | No new handler chain, component tree or variable rule language |
| Diagnostics | Existing Decorator / Observer | No new timing run or protocol-owned diagnostic state |

## Safety boundaries retained by the implementation intent

Sending accepted memory entries is distinct from granting a local durable vote.
Commit still requires the current term and legal durable quorum, capped by local
durability. Commit progress must itself be durable before Apply. Apply remains
ordered and client success still requires the original term, deadline, local
Apply/result and failure checks. Timeout or a closed receipt does not cancel
committed business work. Stop and I/O failure must terminate accepted local
receipts and release bounded resources; no late success may revive them.

State wakeup binds its worker before its first drain. Every successful mailbox
publication signals after publication, and quiesce signals after stopping
publication. LockSupport's retained permit covers publication immediately before
parking; publication before worker binding is observed by the first drain.
The signal creates no thread and a shutdown signal cannot execute queued work.

Persistent log handles add a concrete resource-retirement requirement. Dynamic
Group withdrawal first stops the Replica and drains its accepted storage work,
then stops State admission and crosses a FIFO State retirement barrier before
closing the owned log. The barrier has one separately reserved mailbox slot per
Group lifetime; it cannot consume Apply/query/auxiliary credits. Shutdown uses
the stripe's terminal completion if publication has already stopped. A bounded
HostedLogs collection owns handles across assembly, dynamic hosting and server
shutdown. Assembly has a reverse-order rollback scope until ownership transfers
to the server lifecycle. No protocol or State worker waits for a file close.

## Owning designs and implementation records

- [Replica](../05-Code-Level-Design/08-Runtime/02-Replica.md) and
  [replica implementation record](Write-Pipeline-Replica-2026-11-11.md).
- [Storage format](../05-Code-Level-Design/05-Storage/07-Segmented-Log-Format.md)
  and [storage implementation record](Write-Pipeline-Storage-2026-11-11.md).
- [State / Storage](../05-Code-Level-Design/08-Runtime/03-State-Storage.md).
- [Result implementation record](Write-Pipeline-Results-2026-11-11.md).
- [Write flow](../06-Core-Flows/07-Write-Flow.md).

These are implementation records, not another performance report. Deferred
verification must cover normal/boundary/overload/stop paths, lost wakeups,
term/conflict changes, early ACKs, storage rejection and failure, journal crash
points/migration, callback isolation and multi-Group fairness before acceptance.

## Delivered source changes

| Requested area | Written implementation | Acceptance |
|---|---|---|
| Protocol progress and actual batching | Bounded owner completion/ACK/refill loops, coalesced commit/send intentions, owner submission scope for idle storage consumer | NOT_VERIFIED |
| Continuous replication | AcceptedLeaderLog with bounded immutable entries; sending progress independent of local durable commit qualification | NOT_VERIFIED |
| Storage hot path | ActiveSegmentWriter and bounded versioned LogMetadataJournal; ordinary append data force then journal force, commit journal force | NOT_VERIFIED |
| State handoff | StateWorkSignal replaces the timed idle park; publication and quiesce wake the existing worker | NOT_VERIFIED |
| Result delivery | Fixed result stripes, ready Group scheduling, identity-indexed deadlines, admission withdrawal and callback isolation | NOT_VERIFIED |
| Repeated response copy | Encode the RPC response from one defensive body copy; existing cross-module/public defensive ownership remains | NOT_VERIFIED |
| Resource lifetime | HostedLogs, reverse assembly rollback, Replica and State retirement before close, retained lease when I/O exit is unproven | NOT_VERIFIED |
| Future diagnostics | Finite method plans and accepted-memory source classification updated; 1–12 parent boundaries retained | NOT_VERIFIED |

The previously implemented default startup initialization and shared history
strategy remain. Existing window/batch configuration is not indiscriminately
raised. No business calculation is moved before consensus in this ordinary-write
change. State still publishes results at its existing ordered Apply boundary.

Tests for the new replica, storage and result collections were authored or
adapted, but none were executed. State wakeup and lifecycle retirement likewise
have no new execution evidence. No build, compiler, formatter/linter, static
gate, test runner, crash injection, performance run, report generator or GitHub
Actions command was run. No local commit, push, merge, tag or release was made.

### Compatibility and remaining uncertainty

- The new reader opens legacy data. Opening a storage directory with the new
  implementation upgrades its metadata to the guarded journal format. An old
  binary then rejects it; an offline downgrade converter is not implemented.
  No actual user data directory was opened or migrated in this source-only task.
- LogStorage adds an idempotent close contract, with a default no-op for existing
  adapters. Server-owned file implementations now retain handles until drainage.
- Lost-wakeup races, partial-start/shutdown, stale/partial ACKs, journal crash
  recovery, snapshot/truncation, multi-Group fairness and future diagnostic
  compatibility still require the explicitly deferred verification phase.
- No percentage gain, tail improvement or advantage over JRaft is established.
  Historical passing builds and reports apply only to their old snapshots.
