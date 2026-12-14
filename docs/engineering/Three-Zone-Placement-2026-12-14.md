# Three-zone placement and migration review

The approved change covers selected Groups in one Cluster across three physical
zones in the same region. [Deployment steps and failure handling](../03-Configuration/13-Topology-And-Protection.md)
describe the operator contract. Independent-Cluster failover, online Group
creation, Control HA and physical site qualification remain outside this change.

## Findings and order of work

The baseline scan at `fd9fd88` covered 663 production Java sources, including
the optional benchmark module. It identified candidates by size, state,
collections, branching, executor ownership and diagnostics. The detailed
review followed the affected paths. A size signal alone is insufficient
evidence of a defect.

| Priority | Finding | Disposition |
| --- | --- | --- |
| P1 | Both ordinary and saved-plan previews had no authoritative location input. Soft labels could yield two Voters in one zone. | Bind one inventory to both paths. Filter physical eligibility before ranking and reject repeated voter zones. |
| P1 | Independently sorting incoming and outgoing Voters could produce a temporary 2+1 layout even with valid endpoints. | Check both baselines and select each pair as one transition. Keep the original catch-up and leadership fences. |
| P1 | A plan created before a change of location or protection scope lacked a dependency on that change. | Bind revision and content through the existing policy version. Recheck before admission, dispatch and resume. |
| P2 | A seven-argument selector mixed hard constraints, load envelopes, tie-breaking and per-Group occupancy. | Separate domain strategy, balance policy and call-local selection. Replace indexed load arrays with named counts. |
| P2 | Saved-plan assembly also calculated hosting changes, conditional transfer permission and evidence blockers for each Group. | Move one-Group assessment to `RebalanceTargetPreview`. Keep observation and persistence separate. |
| P2 | `AdminApiHandler` still combines routing and error mapping. `ServerAssembler` assembles typed and untyped variants through long positional calls. | Consider grouping HTTP routes by capability and explicitly modeling assembly variants in separate reviews. No Server change here. |

## Architecture and design pattern review

- **Ownership.** Core holds immutable physical locations and coverage rules.
  Control's configuration adapter verifies the declared inventory. It never
  discovers a zone from a hostname or overwrites an effective Membership.
- **Strategy and policy.** [PlacementDomains](../../hyperraft-control-plane/src/main/java/io/hyperraft/control/placement/PlacementDomains.java)
  chooses hard three-zone or soft label behavior once per Group. The ranking
  tuple and the eligibility decision have separate owners.
- **State and commands.** [VoterTransition](../../hyperraft-control-plane/src/main/java/io/hyperraft/control/rebalance/VoterTransition.java)
  produces a candidate pair for the existing one-action planner. Membership
  activation, Joint quorums, dispatch, cancellation, uncertain outcomes and
  shutdown stay with their existing owners. No new lifecycle, worker, queue,
  metrics field or mutable state in Core is necessary.
- **Rejected alternatives.** A second election state machine could disagree
  with Raft. A new workflow engine would duplicate S2's guarded steps. A
  general policy factory would duplicate the existing assembly boundary.
- **Compatibility.** Existing constructors and the default plan version remain
  available. The optional deployment object requires governed Admin v7.
  No change to peer or Admin frames, plan fields, on-disk encoding, read
  barriers or write acknowledgements. An unsatisfied diagnostic placement
  now returns HTTP 409 with a typed reason instead of an internal error.
- **Limits.** Operators control enrollment at startup. A revision fingerprints
  the whole physical inventory, including unselected Groups. Policy removal
  affects future previews after restart. A protected target alone provides
  no evidence of physical isolation, disk durability or failover time.

## Verification map

| Check | Test |
| --- | --- |
| JSON round trip, legacy defaults, inventory and capability rejection | `MultiCenterConfigurationTest` |
| Independent policies, hard constraints, content fingerprint | `ThreeZonePlacementTest` |
| Crossed pairing, catch-up, transfer, Stable and Joint majorities | `RebalancePlannerTest` |
| One site lost, earlier writes readable, renewed writes, rejoin and minority without a quorum | `ThreeZoneFailoverAeronTest` |
| Saved preview, ineligible current layout, same-zone Leader replacement, restart and data | `RebalancePlanExecutionAeronTest` |
| Control process restart with changed revision, stale plan rejection over HTTPS | `ThreeZoneControlProcessTest` |
| Extra election before first business apply, ordered backlog and precise failure position | `ApplyPipelineIntegrationTest` |
| Committed startup prefix before the first write and recovery of an old Leader's conflicting suffix | `RecoveryAcceptanceTest` |

The fault tests use real server instances with Aeron and per-Node files
inside one local JVM. The Control restart test launches a separate JVM.
A site outage is simulated by stopping both local Servers assigned to a
zone. No physical datacenter, deployment or timed Benchmark is involved.

## Test reliability

The initial runs exposed a fixture assumption that the first business entry
always occupied log index 2. A fresh election can append another no-op.
`AppliedPrefix` samples a committed current-term prefix applied by every
replica before the first command, verifies that no business callback ran,
and anchors exact indices to that sample. A separate test forces another
election before the first command. Failure injection holds the selected
callback until the intended backlog has been admitted, since new requests
after an Apply failure are rejected. Recovery setup waits for the initial
commit and apply before connecting the client. The tests never retry a
write with an unknown outcome. Production election and timeout settings
remain unchanged.

## Local verification on 2026-12-15

| Java 21, default non-benchmark modules | Result |
| --- | --- |
| `./gradlew --offline --no-daemon --console=plain --max-workers=1 clean build --continue --info` | 725/728 passed. Two writes returned unknown outcomes in the typed-write and Spring codec tests. The 500-Group isolation case exceeded its 180-second budget. |
| Same command with `build` after the clean invocation | **BUILD SUCCESSFUL**. Gradle reran the entire integration, runtime and Spring test tasks. The other tasks were up to date. |
| Final Gradle JUnit XML | 728 tests including 206 integration tests, zero failures, errors or skips. |
| Current Gate report evaluated from final XML | ACTIVE_GATE 131/131, ARCHITECTURE_GATE 22/22, MISSING_TEST 0. |

The build inputs were unchanged between those runs. The earlier failures
remain evidence of timing variability on this host. The rerun establishes
local correctness coverage without a claim of repeatable failover latency.
