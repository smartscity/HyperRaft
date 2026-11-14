# Stage 4 Runtime architecture and source review

Result: **PASS for Runtime-owned architecture and reviewed source paths**, after
the three corrected findings in [verification](verification.md). Final combined
build / integration and Benchmark qualification belong to the root task.

| Review area | Decision and evidence |
|---|---|
| Object ownership | `ReplicaDispatcher` is the compatibility facade; `ReplicaDispatchGeneration` owns a single execution lifetime and real exit proof; `ReplicaSchedule` owns ready/timer ticket transitions. Protocol owners retain their own deadlines and eligibility decisions |
| Patterns | Composite scheduling duty with a generation lifecycle; explicit ticket State transitions; readiness Adapter. A new process-global registry and a per-Group executor were rejected because Server already owns endpoint lifetime and managed execution |
| Boundedness | One reusable ready ticket and at most one indexed-heap timer per registered Replica; coalesced producer signals; logarithmic timer update/removal; count/time-bounded duty start and original per-Replica turn limits |
| Lock order | Schedule monitor never calls Replica step, deadline calculation, lifecycle operations or wake callbacks. A protocol producer may signal while holding its own owner lock; the scheduler never takes that owner lock in the opposite direction |
| Race handling | RUNNING signals become RESIGNALLED; finish cannot overwrite them with an older computed deadline. Detach marks the exact ticket STOPPED; late callbacks cannot address a replacement generation |
| Legacy API compatibility | Existing constructors/start/add/remove/close remain. Independent restart requires the prior generation's actual exit, repairing unsafe overlap from Future cancellation. Close-before-start remains supported. New driven ownership is single-lifetime and cannot reopen or switch modes |
| Termination | Close stops claims without waiting for owner/storage work. A read-only completion stage prevents external cancellation from forging exit. Accepted queued tasks and active duty must finish before proof completion; throwing close wake callbacks cannot omit the proof's final check |
| Wake coverage | Inbox/storage, read ingress/completion, transfer/governance ingress, membership effect completion, follower freeze/restore, leader publication failure and snapshot-baseline handoff all publish readiness without advancing protocol state on producer threads |
| Timer coverage | Election eligibility, heartbeat and executable Append retry, Snapshot chunk/failure retry, all ReadIndex batch states, source/recovery transfer, quorum probes, prepared governance and state-publication maintenance |
| Barriers | Exclusive storage suppresses only ineligible owner work. Storage completion restores opportunity. Read expiry and legal heartbeat work remain eligible. Snapshot ownership suppresses obsolete Append timers while retaining their flights |
| Safety scope | Durable-log publication, local-durable commit qualification, Apply completion, term fencing and existing window/byte/entry caps remain unchanged. Snapshot failed-publication retry gains bounded backoff using the existing heartbeat interval; chunk ACK timeout stays unchanged |
| Diagnostics | `ReplicaRuntime.step` and `ReplicaAgent.step` remain the actual execution path. Production has no new benchmark hook or diagnostic-state dependency. New scheduling method spans are nested diagnostics, not additive write stages |

Static review does not prove full protocol correctness. Component tests and their
failed fixture iterations are preserved separately; final qualification must use
the combined source snapshot and final XML rather than adding overlapping counts.
