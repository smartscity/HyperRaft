# External Infrastructure Threads

**Purpose / owner:** inventory library-managed threads that are **not** HyperRaft Runtime Agents. HyperRaft's `RuntimeThreadFactory` creates only threads/pools owned by HyperRaft; library-managed concurrency is bounded using each library's documented configuration and is included in the **total process thread budget**. See `Thread-Resource-Factory.md`.

| Component | Thread origin | HyperRaft boundary / default policy |
|---|---|---|
| Aeron Media Driver | conductor / sender / receiver, depending on driver threading mode | one explicitly configured driver per deployment boundary; IO callbacks publish bounded ingress records and never mutate Replica state |
| Control Plane HTTP server | Spring/HTTP container request workers | optional Control Plane only, deployed and capped separately from Data Plane; request workers call authorized Control API, never Raft internals |
| Kafka producer | Kafka-owned network/helper thread(s) | Async Sink adapter only; cap in-flight requests and producer buffers; callbacks enqueue bounded completion notifications |
| Prometheus exporter | exporter server thread(s) | scrape immutable/compatible metric snapshots only; cap HTTP concurrency and isolate it from core Agents |
| JVM | GC, JIT and JVM service threads | JVM-owned; budget and observe, do not treat as HyperRaft worker pools |

Do not invent fixed thread counts for third-party libraries independently of driver/container/client versions. Pin each external library's actual configuration and observed thread count in deployment profiles and verify total threads at startup; fail or warn when deployment thread budget is exceeded. Do not wrap an external library in an unbounded executor. Asynchronous callbacks **never** write ReplicaAgent/StateAgent owned state directly; enqueue through bounded, credit-aware handoff. On completion-channel saturation, retain the callback result in a bounded adapter-owned retry path or prevent further submissions using reserved completion credits; never silently drop a completion.
