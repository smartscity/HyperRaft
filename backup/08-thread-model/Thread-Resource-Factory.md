# Unified Thread and Executor Creation — RuntimeThreadFactory

**Required implementation contract:** All HyperRaft-owned threads/Executors must be created and tracked by `RuntimeThreadFactory` / `RuntimeExecutionRegistry`; raw `new Thread`, `Executors.newFixedThreadPool`, `Executors.newCachedThreadPool` and default-unbounded `LinkedBlockingQueue` are forbidden outside this facility. This is **not** an instruction to place all Agents in one generic pool: core Agent threads remain dedicated, named, single-owner event loops.

```java
interface RuntimeThreadFactory {
    Thread newAgentThread(String nodeId, AgentKind kind, int shard, Runnable loop);
    ThreadPoolExecutor newBoundedExecutor(ExecutorProfile profile);
}
record ExecutorProfile(String name, int threads, int queueCapacity,
                       RejectPolicy rejectPolicy, boolean daemon) {}
```

Central facility sets `hyperraft/{node}/{agent-or-pool}/{shard}` names, uncaught-exception handler, lifecycle registry, bounded queue, non-daemon shutdown ownership, metrics, saturation visibility, and controlled startup/stop order. **A thread factory is not enough:** central registry must own and manage Executors, Agent Threads, and external blocking callback gateways. Callbacks must enqueue bounded completion records; exceptions cannot silently kill an owner loop. No automatic Agent restart may discard single-writer state or protocol authority.

## Initial per-Node thread budget (explicit, non-per-Group)

| Resource | Initial threads | Isolation | Execution budget |
|---|---:|---|---|
| ReplicaAgent | 1 | dedicated event loop, many Groups | cross-Agent queues in `12-Queue-Handoff.md` |
| StateAgent | 1 | dedicated application state owner | cross-Agent queues in `12-Queue-Handoff.md` |
| StorageAgent | 1 | exclusive local IO ordering | cross-Agent queues in `12-Queue-Handoff.md` |
| SnapshotAgent | 1 | dedicated background snapshot | cross-Agent queues in `12-Queue-Handoff.md` |
| RealTimeSinkAgent | 1 if enabled | dedicated real-time delivery | cross-Agent queues in `12-Queue-Handoff.md` |
| AsyncSinkAgent | 1 if enabled | dedicated async delivery | cross-Agent queues in `12-Queue-Handoff.md` |
| ArchiveAgent | 1 if enabled | dedicated remote IO coordinator | cross-Agent queues in `12-Queue-Handoff.md` |
| Control Plane slow operations | 2 if enabled | bounded executor separate from Agents | 128 tasks |
| Blocking adapter bridge | 2 only if needed | bounded executor for proven blocking third-party calls | 256 tasks |
| Aeron Media Driver, Kafka client, HTTP | library-owned | **external**, separately budgeted | library-specific; do not count as Agents |

Full-featured process starting point: **7 dedicated Agent threads + 2 Control Plane + up to 2 blocking-bridge threads = at most 11 HyperRaft-owned runtime threads per Node**, excluding external drivers/JVM. Data-plane-only default without sinks/archive/control: **4**. Actual capacity is workload-, CPU-core-, storage-device- and deployment-dependent. No per-Group thread creation, no `availableProcessors()`-driven unbounded growth. Increasing StorageAgent count requires physical storage sharding ownership.

## Bounded executor rejection

| Work class | Policy | Why |
|---|---|---|
| Control API optional background tasks | `REJECT_BUSY` (HTTP 429/503 + retry metadata) | Prevent retry storms and unbounded delay |
| Blocking adapter bridge | `REJECT_BUSY`, defer to durable source | Never block owner Agent with `CallerRunsPolicy` |
| Core durability/state/protocol completions | **No executor rejection permitted**; reserved bounded completion capacity and upstream admission | Losing a completion violates progress/correctness |
| Snapshot/Archive scheduling | `DEFER` (do not start, retain source) | Work is resumable |
| Event source notifications | `DEFER_AND_RESCAN` | Source + Cursor, not queue, guarantees replay |
| Client read queries | `REJECT_BUSY` | Queries may retry within deadline; bounded pending reads |

Disallow `DiscardPolicy`, `DiscardOldestPolicy`, unbounded queue, and `CallerRunsPolicy` on Agent, I/O and HTTP producer paths. Reject *before* allocating unbounded memory or accepting work that has no recoverable completion path. **Thread counts and queue values are benchmark hypotheses, not proven production defaults;** test saturation and memory envelopes before release. The resource registry exports active/queued/rejected/max occupancy/uncaught errors and clean shutdown metrics.

## Configuration Ownership

Thread and bounded executor defaults are owned here. Cross-Agent queue and reserved completion budgets are owned by `12-Queue-Handoff.md`; Agent documents describe their use without redefining those capacities.

All queue capacities are bounded startup configuration. A configuration that cannot reserve the paired completion/progress capacity required for correctness fails validation before RUNNING.
