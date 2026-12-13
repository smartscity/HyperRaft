# Replica shutdown and durable ownership

## Failure and acceptance

On `6ae4606`, observing a higher term invalidates pending ReadIndex futures
before submitting the new term. A synchronous completion can call
`stopAndDrain()` in that gap. Sampling an empty storage slot at that point
allowed the old dispatcher to enqueue a term-2 write after a new lifetime
had durably recorded term 3. Both write modes shared this risk.

After a successful drain, no operation of that lifetime may modify the
directory. An already accepted operation must settle, including a save that
fails. A stopped replica sends no pending vote grant. If the term change
was never submitted there is no reply and recovery uses the prior durable
term. Do not infer persistence from the in-memory term.

## Design before implementation

* Use the existing Replica lifecycle as the single owner of termination.
  Publish a single completion before any synchronous rejection callback.
  Callers observe independent views so cancellation cannot complete or cancel
  the shared proof. Avoid an additional public API, thread or retry queue.
* The dispatcher closes storage and ingress admission synchronously. If
  shutdown reenters an active dispatcher turn, finish teardown on return from
  that turn. This includes reentry from an executor accepting a task before
  the storage owner has installed its completion handle.
* Keep single-flight I/O and late failure handling in `ReplicaStorage`.
  Seal the executor port for every operation kind. Transfer the actual task
  completion to the existing Leader and Follower snapshot owners before
  detaching continuations. Preserve their installation and cleanup barriers.
* Reuse the lifecycle State, the existing storage command boundary and
  completion-stage composition. A separate election policy or special-case
  ReadIndex workaround would leave other callbacks unprotected.

## Verification plan

Use the real file adapters and deterministic storage handoff for ordinary
and reentrant shutdown, then replace the runtime twice on the same directory
and check term and vote. Cover delayed work on a real executor, failure,
repeated shutdown, cancelled observations, and snapshot ownership. Run the
existing runtime and integration gates. This fix does not change the log
format, quorum rules or write scheduling.

## Architecture and pattern review

`ReplicaLifecycle` publishes one terminal state with its completion.
`ReplicaAgent` tracks whether it owns an active dispatch turn, and leaves
the actual I/O and snapshot cleanup with their existing owners. The closed
storage port and sealed ingress queues use their original admission state.
There is no per-request future for this mechanism and no additional worker,
protocol field or disk format. The State and command boundaries already
cover the failure. A separate per-callback strategy would duplicate them.

`ReplicaElectionPersistenceTest` covers the two write modes, same-directory
replacement, term and vote, reentry during handoff, and a delayed or failed
save on a real worker. `FollowerSnapshotLifecycleTest` checks a late image
with nested and cancelled waiters. These tests preserve the existing
shutdown ownership of the snapshot reader and prepared image.

## Distribution replay

Recompiled the original `DrainProbe` and `RestartProbe` against the Java 21
benchmark distribution built from source fingerprint `db9e69e0bd02`.
For each probe, exercised both storage layouts, ordinary and ordered write
admission, and direct and reentrant stop three times per combination.
All 24 drain schedules had zero late mutations. In all 24 replacement
schedules the new owner's durable term 3 survived the old task and the
next restart. These controlled interleavings cover the previously observed
failure. The maintained regression is in `ReplicaElectionPersistenceTest`.
