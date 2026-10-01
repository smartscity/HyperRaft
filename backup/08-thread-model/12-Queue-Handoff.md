# Queue Handoff and Backpressure — v1 Initial Profiles

**Purpose / owner:** define bounded cross-Agent channels and their overload contracts. Sizes below are **provisional per-node / per-owner-lane budgets**, not proven production optimum; tune against agent count, payload retention and benchmarks. Each owner lane must have explicit producer cardinality. The queue's physical capacity, globally admitted work and reserved completions are separately accounted; a total budget of 4096 is **not** a promise that every owner pair gets 4096 slots.

| Channel | Structure / owner | Initial capacity budget | Full behavior |
|---|---|---:|---|
| Client ingress after Aeron poll | owner-local fixed ring to ReplicaAgent | 8192 | `BUSY` for new requests; never lose admitted work |
| Durability work | SPSC per actual Agent pair, MPSC only when topology requires | 4096 outstanding total | reserve one return-completion credit **before** accepting work; slow/reject new ingress |
| Durability completion | reserved SPSC per pair or proved MPSC | 4096 reserved total | no drop or Agent blocking; total guaranteed completion capacity >= max simultaneously admitted durability operations, including retries/cancellation completions |
| State work | bounded SPSC per owner pair | 4096 | defer dispatch of **already committed** work without discarding the range; stop admitting additional writes when required |
| State progress / request completion | reserved bounded SPSC per owner pair | 4096 reserved total | never drop; reserve capacity for each admitted request completion; monotonic applied progress can coalesce **only** if it cannot lose request-specific outcomes |
| Snapshot request / persistence | bounded SPSC or justified MPSC | 64 each | defer capture/persistence; keep immutable snapshot ownership until durable publication |
| Real-time Sink notification | bounded SPSC/MPSC by actual producers | 4096 | defer and rescan the durable event source; notification is **not** the event's sole copy |
| Async Sink notification | bounded SPSC/MPSC | 8192 | defer and rescan durable source |
| Archive work | bounded MPSC if multiple owners | 128 | defer archive; retain the local artifact |
| Read awaiting batch | owner-local bounded array/ring in ReplicaAgent | 4096 per ReplicaAgent | `REJECT_BUSY` **before** admission; shared across all its Groups |
| Confirmed read awaiting Apply | bounded wakeup registry owned by relevant StateAgent | 4096 per ReplicaAgent budget | reserve pending-Apply and completion capacity **before** starting a read barrier; release credits on success, expiry or cancellation |

## Handoff invariants

The read budgets above correspond to `hyperraft.read.queueCapacity` and `hyperraft.read.maxPendingApply`, with `hyperraft.read.overloadPolicy=REJECT_BUSY` for new read admission. The budgets are per ReplicaAgent and shared across its assigned Groups, even when the waiting-Apply registry is owned by a StateAgent. If several ReplicaAgents feed one StateAgent, its physical registry must cover the sum of their reserved credits or admission must be reduced to its actual capacity; validate this mapping at startup.

1. Each handoff has a single declared owner of mutable state; external callbacks enqueue records rather than calling another Agent's state-mutating methods. No partial publication: claim, populate, publish and release with correct memory ordering.
2. **Reserve return-path capacity at admission**; queue sizes alone never guarantee that completion cannot be lost. Track work credits, completion credits, pending durable ranges and payload retention separately. Under saturation, preserve outstanding correctness work, stop/defer new ingress, and never block a hot Agent on a queue or indefinitely hold a borrowed slot.
3. Distinguish lossy **notifications** (safe only with durable rescan) from non-droppable **work/completions**. For StateAgent, a full work queue must not stall already-committed progress indefinitely: retain the committed range and retry dispatch on available credit; alert on sustained inability to apply.
4. An asynchronous consumer that retains a payload must pin/copy it beyond ring-slot lifetime; slot reuse never invalidates a pending outbound send. Every record specifies producer/consumer, ownership, generation/lifetime, order and full policy in its domain data-structure document.

## Queue selection and optional Disruptor

Default to preallocated SPSC for single-producer/single-consumer Agent pairs; use bounded MPSC where there are actual multiple producers. ReadIndex Batching is **owner-local**, not a second Disruptor consumer. Do not introduce LMAX unconditionally. A benchmark-justified independent Disruptor bridge starts with `4096` slots, `ProducerType.SINGLE` for one producer or `MULTI` only for real multi-producer ingress, and `BlockingWaitStrategy` only on a dedicated **non-hot** consumer. ReplicaAgent runs owner polling / adaptive idle. Provide benchmark evidence and update ownership/consumer sequencing before opting in.

**Sizing / monitoring:** total memory = per-lane ring slots × padded record bytes + retained/pinned payload + all library buffers. Monitor queue fill, oldest age, credits, rejection/defer rates, completion lag, borrowed-buffer lifetime, and admission failures. Apply all resizing to the work **and** return path together. Thread creation is centralized in `Thread-Resource-Factory.md`; `13-ReadIndex-Batching.md` describes how the read budgets are consumed.
