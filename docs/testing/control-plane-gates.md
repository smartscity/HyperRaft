# Control Plane MVP gate review

Current combined-mainline results are in the
[2026-10-17 closeout report](../engineering/v1.0-Acceptance-2026-10-17.md).
The original phase counts below remain historical; the current TLS and MGT
acceptance boundary is described separately below.

## Original phase verification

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

## Current acceptance boundary

Current coverage establishes the mapped scenarios, not protocol correctness in
all environments. The current acceptance test uses the production
`ControlHttpsServer` with an ephemeral localhost identity and explicit
certificate/hostname verification. The separate `operationsAcceptance` task
sends the same operations through the built MGT proxy and verifies Server-local
metric output. This does not validate a deployment's certificates or ingress.

## Remaining phase limits and design blockers

- Group creation is unavailable: the existing `EnsureReplica` lifecycle
  command creates a Learner under an existing seed and does not define safe
  first-Group bootstrap through Control.
- Routing and Release mutation contracts have no owned desired state or
  persistence design. Their endpoints are intentionally absent.
- Server-local metrics/export are implemented; independent Control export is
  outside the approved Observability boundary. `/health` indicates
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
- The standalone app assembles TLS and Aeron from deployment configuration.
  Local certificate-backed TLS is covered; deployment certificates and
  ingress remain deployment checks. The JDK HTTPS adapter needs an ingress
  with slow-client timeouts; HTTP executor
  saturation can close a connection without a typed JSON error.

The independent Control process and all its owned workers can stop without
stopping Raft Servers. None of the added Control production classes link
Runtime, Server, Aeron implementation, or Spring types; the pure Planner
remains independent of Client and infrastructure.
