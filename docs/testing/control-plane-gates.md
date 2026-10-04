# Control Plane MVP gate review

Verified on 2026-10-04 with
`./gradlew clean build --offline --no-daemon`: 79 JUnit suites, 379 tests,
0 failures, 0 errors, and 0 skipped. The generated
[Current Gate results](gate-results.md) render 153 PASS, 0 FAIL, 0 missing,
and 0 misclassified.
The benchmark module was excluded and benchmarks were **NOT RUN**.

The 16 new `HR-CONTROL-*` rows in the
[inventory](reference-test-inventory.md) map executable tests for bearer authentication,
scoped authorization, versioned API reads and typed errors, bounded
operations, durable idempotency, ambiguous-response reconciliation, Node
drain, Group inspection, Membership, leadership, Snapshot, Placement preview,
Rebalance, admission pressure, and bytecode dependency direction. The real
Aeron test enters through the Admin HTTP adapter and verifies Group and
Snapshot reads, a leadership transfer, Learner removal and addition, Node
drain across two inventoried Groups, and a Rebalance operation. Unit tests
cover missing credentials, forbidden mutation, same-origin Dashboard assets,
CLI HTTPS request construction, standalone app configuration parsing, local
metadata corruption and restart, and bounded audit rotation.

These results establish the mapped scenarios, not protocol correctness in
all environments. The HTTP acceptance test binds loopback HTTP to exercise
the handler; the production listener is `HttpsServer` with a deployment
supplied `SSLContext`. A TLS handshake with a deployment certificate is not
covered by this test set.

## Remaining phase limits and design blockers

- Group creation is unavailable: the existing `EnsureReplica` lifecycle
  command creates a Learner under an existing seed and does not define safe
  first-Group bootstrap through Control.
- Routing and Release mutation contracts have no owned desired state or
  persistence design. Their endpoints are intentionally absent.
- Production metrics/export remain paused by `AGENTS.md`. `/health` indicates
  that the Control listener is serving, not that Raft quorum is healthy.
  Cluster and Node views report unknown health without an authoritative
  provider.
- Node drain requires deployment attestation that its Group inventory is
  complete; Discovery currently supplies only Node topology. A false
  attestation can conceal Groups outside the configured list.
- Group/Node inspection currently requires a response from every configured
  Node through the Rebalance observation port. At large inventories, the
  per-Group scan needs a bounded batched observation API to meet the stated
  multi-Group scale target.
- Control metadata uses a single local writer, atomic file replacement, and
  an exclusive directory lock. Distributed Control failover, mixed-version
  Admin RPC upgrades, and a deployment-specific authentication provider are
  outside this MVP. Internal Admin RPC wire version is 5.
- The standalone app assembles TLS and Aeron from deployment configuration,
  but no certificate-backed TLS handshake is in the acceptance suite. The
  JDK HTTPS adapter needs an ingress with slow-client timeouts; HTTP executor
  saturation can close a connection without a typed JSON error.

The independent Control process and all its owned workers can stop without
stopping Raft Servers. None of the added Control production classes link
Runtime, Server, Aeron implementation, or Spring types; the pure Planner
remains independent of Client and infrastructure.
