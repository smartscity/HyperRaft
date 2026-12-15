# Admin and Server design review

## Audit and priorities

The scan of 671 production Java files at `94a8a5d` included the optional
Benchmark sources. Size, branches, mutable state, collections, workers and
diagnostic types guided inspection. The detailed review followed Admin
dispatch, Server startup and their collaborators. No P0 finding was confirmed
on those paths. This review does not certify every implementation.

| Priority | Finding | Decision |
| --- | --- | --- |
| P1 · G, L | A failure after acquiring resources for an earlier Group can leave only the hosting catalog on a guaranteed cleanup path. | Check ownership during assembly, release acquired resources on failure and hand off once. Keep normal start/stop in ServerLifecycle. |
| P2 · A, C, E, H, O | AdminApiHandler mixes credential processing, request decoding, resource-specific commands, visibility checks and exception translation. Five arguments travel together between route methods and retry flags depend on string equality. | Bind each top-level path to an adapter once. Keep authorization at the resource boundary, with body access deferred until needed. |
| P2 · A, D, L, M | Two typed startup paths independently check identity and construct appliers. Parallel maps, flags and nullable codecs reach an eleven-argument assembly call. | Model one validated application binding and reuse per-Replica construction. |
| P2 · A, B | LeadershipControl combines synchronized admission with view hints. RebalancePlanStore combines publication, retention and evidence reservation. | Keep the existing locks and durability boundaries. Review view projection and retention in isolation before changing either owner. |

FileLogStorage's ordered updates, AdminRpcCodec's versioned cases and
ServerAdminRouter's typed RPC dispatch have different invariants from the
HTTP adapter. Moving them behind a shared dispatcher would couple independent
contracts. The other audit categories (F, I–K, N, P) yielded no additional
actionable finding in this batch.

## Pattern opportunities

| Problem | Pattern | Decision |
| --- | --- | --- |
| One authenticated HTTP exchange and many capabilities | Front Controller, Command and Adapter | Bind method references once. Each request stays on its current HTTP worker. No reflective router or new executor. |
| Query bounds, deferred body and mutation headers | Request object | Keep credentials outside application services. Share response and error projection across routes. |
| Typed and untyped Server construction | Static factory and value object | Derive compatible bindings from one selection. Keep public overloads. |
| Partial construction and transfer of ownership | Scoped resource ownership | Unwind only the resources owned by construction. Reuse normal lifecycle after handoff. |
| Fixed dispatch and fixed order of startup | Extensible middleware, workflow engine | Rejected. Either would add mutable registration or ordering rules unrelated to the supported variations. |

## Architecture and design pattern review

- The [Admin API](../05-Code-Level-Design/12-Control-Plane/05-Admin-API.md#http-dispatch-and-ownership)
  now has one response writer. A failure while sending the response cannot
  cause a second write. Route failures still use typed status mapping.
  The adapters share the closed-field check while keeping S1 and S2 numeric
  and revision contracts separate.
- The [Server](../05-Code-Level-Design/10-Server/01-Server.md#ownership-and-lifecycle)
  binds one application and one hosting snapshot per assembly. Previously
  every Replica called `catalog.hosted()` to read its admission floor, copying
  all active seeds again. The new path reuses the map returned at initialization.
  This removes repeated catalog scans without changing dynamic admission.
- The existing Replica factory now owns initial and dynamic runtime construction.
  Observation wrappers keep the same order. One application binding supplies
  the typed set, active StateMachines and Snapshot subset. No StateMachine
  identity can be shared across two hosted Groups.
- A construction failure releases acquired handles in reverse order. After
  handoff the lifecycle closes the peer transport even if no worker started.
  Recovery does not delete the Group's history. The permanent owners of
  publication, admission, apply, snapshots and shutdown remain unchanged.
- Fixed route names use method references. Short subroute and typed error
  switches express closed HTTP contracts. New polymorphic Raft states,
  per-error handlers and additional executors would duplicate existing owners.
  No Core fields, public signatures, persistent formats, wire versions or
  write completion conditions change.

## Verification map

| Concern | Evidence |
| --- | --- |
| Authorization before legacy rejection, malformed bodies, missing keys, incompatible routes, placement conflicts | `AdminApiHandlerTest`, including four new cases run against the old handler first |
| Blocker visibility, retry flags and decimal revisions | `OperationCatalogTest` |
| Typed and untyped bindings, failed recovery, cleanup order, lease handoff and close before start | `ServerAssemblyTest` |
| Failed dynamic recovery, capacity rejection and duplicate preparation | `ServerReplicaFactoryTest` |
| Real HTTP rejection, Aeron operations, protected placement, restart and zone loss | `AdminHttpRejectionAcceptanceTest`, `ControlAdminAeronAcceptanceTest`, `ThreeZoneControlProcessTest`, `ThreeZoneFailoverAeronTest` |
| Exact replication, quorum, per-Group isolation and encoded command positions after additional elections | `LogReplicationIntegrationTest`, `TypedWriteIntegrationTest` |

## Verification notes

The first Java 21 clean build ran 739 tests and failed nine of 206 integration
cases. The two log replication and two typed write cases assumed a single
startup no-op. One timeout showed all three replicas at term 3 and committed
index 2. The codec case read an empty payload at index 2 despite one encode
and three decodes.

`ElectionPrefix` now verifies that all replicas agree on the committed startup
log. Each entry has its exact index, kind `NO_OP` and a strictly increasing
term ending in the current term. The tests still check exact subsequent
indices. A new test forces another election before the first write.
The two-Group test also waits for the Leader to process peer acknowledgements
before comparing exact match indices.

The other five failures concerned three Query and two leadership tests.
They reported a change of Leader, a timeout, an unknown write outcome or a
non-Leader response. All nine cases passed in the second run.
A fresh test run starts separate clusters and does not retry an ambiguous
write against its original cluster.

The second clean build ran 740 tests. Four of 207 integration cases failed.
One fault test reached the expected index without converging on the expected
business ledger. The evidence did not identify the entry at that index.
The other failures involved leadership changes in a governed step, snapshot
setup and transfer confirmation.

Before starting those scenarios, the fixtures now check agreement on the
current term, Leader and committed prefix among the expected hosts. A Node
that does not yet host the governed Group is excluded. `FaultClusterHarness`
also verifies that the exact appended entry reached the business ledger
before returning from a write. The real quorum proofs, deliberate outages,
recovery assertions and timeout settings remain in place. Production election
and acknowledgement logic was unchanged throughout.

## Final local results

Java 21, default modules, `./gradlew --offline --no-daemon --console=plain --max-workers=1`
with `--continue --info` on both runs.

| Check | Result |
| --- | --- |
| Final `clean build` | 739/740 passed in a 30-minute build. All 207 integration cases passed. The 500-Group isolation case exceeded its 180-second limit. |
| Subsequent `build` | **BUILD SUCCESSFUL** in 3m 25s. Gradle reran all 163 Runtime tests and reported 72 other tasks up to date. The isolation case took 157.441 seconds with the original limit. |
| Final Gradle XML | 740 tests including 141 Control, 13 Server and 207 integration. Zero failures, errors or skips. |
| Test mapping from final XML | ACTIVE_GATE 131/131, ARCHITECTURE_GATE 22/22, MISSING_TEST 0. |
| Python checks | 46 release policy tests and 6 gate generator tests passed. Publication metadata validation passed. |

The Java, Gradle Kotlin and properties input fingerprints matched before and
after the last two runs. The failure history remains evidence of timing
variability on this host. These checks exercise correctness and lifecycle
behavior. No timed Benchmark, remote replication measurement or physical
site test was run for this change.
