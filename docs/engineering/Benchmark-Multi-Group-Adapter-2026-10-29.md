# Multi-Group benchmark adapter and scale correctness

## Scope and acceptance

Continues the authorized code/correctness work with no new timed Benchmark.
Extend persisted cases to 500 Groups and the existing pinned JRaft adapter to
3/5 replicas and multiple Groups. Exercise real native TCP writes, separate
replica stores, Group-scoped stop/rejoin and globally bounded client admission.
Scale correctness uses bounded operations; it is not throughput evidence.
Distributed deployment, component measurement and formal baselines remain
separate outstanding work, not implied by this increment.

## Ownership review before implementation

| Owner | State and invariant | Pattern |
| --- | --- | --- |
| JraftBenchmarkCluster | immutable topology; cluster readiness, verification and iteration cleanup | Existing Target Adapter and lifecycle composition |
| JraftBenchmarkNode | one shared native listener; bounded Group-to-replica registry; close listener once and join every replica | Composite; node owns resources shared by its Groups |
| JraftBenchmarkReplica | one native Raft service, Counter and durable directories; never closes shared listener | Native lifecycle Adapter |
| JraftCounterRequest | bounded Group envelope around unchanged Counter bytes | Codec/value object; benchmark-only protocol |
| JraftCounterRpc | resolve exact Group, submit once, respond only after apply | Existing asynchronous Adapter |
| JraftBenchmarkClient | immutable Group routes; one native client, callback pool and total pending budget | Existing Client Adapter; no per-Group client/pool |

No production protocol/API/storage changes. JRaft native per-replica Disruptors,
RocksDB and internal threads remain native and must be reported as engine
differences; shared listeners do not establish resource equivalence. The pinned
1.4.1 bytecode confirms `RaftGroupService(..., rpc, true)` does not shut down the
shared listener. The native API is documented in the
[JRaft guide](https://www.sofastack.tech/projects/sofa-jraft/jraft-user-guide/).
Each Group retains sync log and sync metadata, distinct Counter state, and
completion after apply. Routes are a readiness snapshot: no transparent retry
after failover; transport failures remain UNKNOWN_OUTCOME.

500 is an explicit configuration ceiling, not a proven native JRaft deployment
capacity. Hosted quick defaults stay one Group. Dedicated execution must check
FD/thread/heap/disk budgets and preserve failed-start evidence. No automatic
500-Group timed execution is introduced.

## Verification and review

Architecture/design-pattern review: the native listener and replica roster moved
into the node owner; the cluster composes nodes and retains only topology/readiness/
verification. No protocol owner gained diagnostic state, no production dependency
changed, and no framework executor is allocated per Group. The existing Adapter
ports and ExecutorFactory are reused. Composite fits the node/replica lifetime;
a new generic registry, state machine or abstract factory would add no invariant.

Local targeted checks passed, including 3-node/3-Group and 5-node/2-Group real TCP
writes, distinct durable stores, Group-scoped stop/rejoin, actual leader replacement,
unchanged sibling Group leadership and counters, malformed/unknown Group rejection,
globally bounded inflight, UNKNOWN_OUTCOME on client close, and partial-startup
cleanup. The 10/100/500-Group shared Apply test passed with real durable logs,
bounded hot batches and all counters checked. Only the outer setup deadline grew
from 90 to 180 seconds to include 500 logs; existing five-second progress bounds
and batch assertions remain unchanged. These are correctness tests, not measured
TPS or scale capacity.

The full Benchmark module passed 45 correctness tests; Python passed 33 scheduler/
report checks plus six gate-parser checks. The historical diagnostic overlay was
compiled using its frozen source fingerprint (compile-only compatibility check,
not an original-baseline performance validation). The full Java 21 clean build passed in 22m 21s: 701 tests, 198 integration,
zero failures/errors/skips; 131 ACTIVE and 22 ARCHITECTURE gates passed.
Remote Quick 40884577431 passed the same 701 tests and all 153 gates; Build
40884577598 passed all four jobs with 656 tests each (Benchmark excluded).
All five actual artifacts were downloaded and SHA-256/XML verified for source
`b1c5600a1681b11c03b574016f3b59950195bea0`. This increment is CI_VERIFIED.
Full-build and remote acceptance are recorded in [Actions acceptance](../benchmark/GITHUB-ACTIONS-ACCEPTANCE.md).
No new timed Benchmark, formal capacity claim, merge or release is included.
