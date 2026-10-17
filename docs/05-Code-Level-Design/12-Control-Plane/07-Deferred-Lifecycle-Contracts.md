# Deferred Group bootstrap and cross-Cluster Routing contracts

Status: design proposal, not an implemented or approved v1.0 contract.
Service deployment/Release is excluded by the user's 2026-10-17 decision;
existing deployment platforms or operators continue to publish services.
The implemented Control scope is Raft operations and their management views.

## Group creation

Current `EnsureReplica` creates a learner for an existing Group. It is not a
safe initial-voter bootstrap operation. A concrete next design should define:

- One immutable bootstrap manifest containing Cluster ID, globally reserved
  Group ID, complete topology identity, initial voters/learners and manifest
  digest. One durable authority must reserve the ID; a local operation receipt
  alone cannot prevent a second Control installation using the same ID.
- A Node-owned durable bootstrap fence, checked before replica creation or
  voting. Every participant must agree to the same manifest; conflicting
  manifests, existing storage and reused IDs must fail closed.
- Separate reservation, preparation, startup and actual-state verification.
  Startup must not precede the agreed durable reservation protocol. Partial
  failures retry only the same manifest; cancellation must not remove fences
  while a delayed startup could still run.
- Typed Admin requests/results, persistence and recovery rules, deployment
  authorization, crash tests at every boundary, conflicting-bootstrap tests,
  response-loss tests and real multi-node initial election acceptance.

The unresolved choice is the authoritative Group-ID reservation mechanism
and its availability/fencing model. It may be a reviewed external deployment
manifest authority or a separately reviewed replicated catalog. Choosing and
implementing that authority is a distinct architecture decision; no hidden
bootstrap RPC or new persistence format is included in this change.

## Routing and cross-Cluster Group movement

Existing Group placement and Rebalance move replicas within one Cluster.
Client leader discovery already routes requests within that Cluster. A
cross-Cluster owner change additionally needs:

- One authoritative mapping from Group ID to owning Cluster and monotonically
  increasing ownership generation, with defined atomic update and recovery.
- Source and destination write fencing understood by Servers, so stale clients
  cannot continue writing to the former owner after cutover. A UI or discovery
  mapping update alone cannot provide this guarantee.
- A defined state-transfer/catch-up boundary, verified destination state,
  cutover preconditions, ambiguous-outcome reconciliation and a safe policy for
  rollback after the destination has accepted writes.
- Client compatibility/version behavior, availability during partitions,
  audit/authorization and crash/partition/late-client acceptance tests.

Until these contracts are reviewed, routing remains the existing single-Cluster
Client behavior and cross-Cluster movement has no Control mutation endpoint.
This document does not authorize a metadata consensus service, wire revision,
public migration API, Architecture Freeze or Benchmark.
