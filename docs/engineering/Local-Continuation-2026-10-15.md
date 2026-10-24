# Local HyperRaft continuation: 2026-10-15

Historical continuation record. The latest combined-mainline evidence is in
the [2026-10-17 closeout acceptance](v1.0-Acceptance-2026-10-17.md). The original
worktree details, commands and counts below retain their original baseline.

## Scope and preservation

Inspected checkout: `/Users/liyunlong/git/smartscity/smartscity-hyper-raft`,
`main` at `6348b77`, remote `smartscity/HyperRaft`. Before this continuation:
171 status paths (152 tracked changes and 19 untracked files), including 63
documentation paths, two benchmark source adaptations and the pre-existing
`Archive.zip` deletion. Sixteen documentation paths were already staged.
The 152 tracked changes account for 2,601 added and 868 deleted text lines;
the untracked implementation files are additional to that diff statistic.

The separate `/Users/liyunlong/git/smartscity/HyperRaft` checkout is an older
September implementation at `79c8240`; it was not modified. The old dirty
`inbound-backpressure` worktree also remains untouched; its peer admission
work was already integrated into main history by `499fb1b`. The active
`benchmark report(1-5)` task was handling browser login, not repository code.
Source fingerprints were checked again before applying this continuation.
No reset, stash, clean, commit, push, tag, release or benchmark run was used.
The original Git index and unrelated source bytes are preserved.

## Requirement attribution and completion

| Work in the initial local diff | Main evidence | Assessment |
| --- | --- | --- |
| Observability completion | [Acceptance](../observability/07-Acceptance-Status.md), typed observation facets, bounded queue emissions, storage/recovery/membership metrics and exporter integration | Implemented. Of 65 files changed by completed Observability commit `2698486`, 58 match the main working tree exactly; the other seven are its generated report or files also changed for typed writes. This continuation revalidates the combined implementation. |
| Direct typed business write result and retry policy | [Owning review](Typed-Write-Result-Review.md), `Command<R>`, generic synchronous StateMachine.apply, generic Client.execute, WriteApplication/PendingApplyResults, Write RPC v4 and result codecs | Implemented and covered by this full regression. The existing public Java/write-wire change requires matched clients and servers. No new business API or wire change is introduced here. |
| Snapshot-compacted ReadIndex confirmation | ReplicaPeerChannel and ReplicaAssembler, SnapshotReadIndexIntegrationTest | Implemented: confirmation uses the committed index and its log term. Real-Aeron snapshot-boundary and subsequent write/read regression passes. |
| Storage corruption classification | LogCorruptionFailure and recovery/observed-storage adapters | Existing typed corruption reporting for recovery/observation; preserved and included in storage/recovery regression. |
| Design alignment and v1.0 architecture cleanup | Initial v1.0 audit, module/class/flow documentation, including the 16 separately staged documents | Work is split across main and `codex/observability-completion` at `d22f5d5`. That branch has the completed v1.0 review, module graph test and broad documentation alignment; those are not all present in main. Do not mistake an unmerged branch for absent implementation. |
| Public Client test-hook cleanup | [Approved review](v1.0-DESIGN_CHANGE_REQUIRED-Client-Test-Hooks.md), original implementation `121dc8f` | Was missing from main. Completed here, adapting the existing test fixture to the current typed-result contract. |

## This continuation's changes

Remove exactly four public test-hook/forwarding symbols from HyperRaftClient
and ClientOperations. Remove the two response-drop flags and branches from
ClientWrites/ClientQueries. Reuse the approved LostResponseClient fixture,
with generic typed execute, and move both response-loss integration scenarios
to its real Aeron callbacks. Add its direct test-only Tools dependency.
Preserve all assertions, production request deadlines, unknown-write outcome,
no-resend behavior and query retry semantics. Update the Client owning design,
approval trace, this report and generated Gate results.

The production diff is removal-only. The fixture owns fault flags and one
bounded managed poller; production ClientOperations remains the request
owner. Reused Adapter, Facade, policy and executor-factory boundaries avoid a
new production SPI or mutable context. No production class gains state or a
new responsibility. A compiled `javap -public` comparison shows exactly the
four approved removals and no additions to the inspected Client surfaces.

## Executed verification

| Check | Actual result |
| --- | --- |
| Initial untouched local snapshot, Client compile | PASS, seven executed tasks, using the existing SDKMAN JDK 21. |
| Complete normal Gradle build | PASS: `./gradlew build --offline --no-daemon --console=plain`; source copied without existing build/test outputs. |
| JUnit | 94 suites, 399 tests, 0 failures, 0 errors, 0 skipped. |
| Current Gates | [153/153 PASS](../testing/gate-results.md), generated from this run's XML and the existing coverage review. |
| Lost write response | PASS: UNKNOWN_OUTCOME and no duplicate append through the test-only callback. |
| Lost query response | PASS: timeout, safe explicit retry and unchanged business apply count. |
| Typed result / Snapshot ReadIndex | PASS: all four TypedBusinessResultIntegrationTest cases and the SnapshotReadIndexIntegrationTest case. |
| Existing architecture boundary tests | PASS in the complete build. The separate branch's ModuleGraphArchitectureTest was not merged or claimed as run here. |
| Optional benchmark module compilation | PASS: `-PincludeBenchmark=true :hyperraft-benchmark:compileJava`; compilation only. |
| Grafana / rule files | 10 dashboards, 80 panels validated; both rule YAML files parsed. No PromQL validation claim. |
| Public Client API comparison | Exactly four approved test-hook removals; typed business signatures preserved. |
| Whitespace and source preservation | Checked before transfer; original staged diff compared byte-for-byte after transfer. |

Logs, JUnit XML archive, suite counts, API diff, original and verified source
fingerprints, and the task-only patch are retained at:
`/Users/liyunlong/Documents/Codex/2026-10-15/task/hyperraft-validation`.
The validation ran on an isolated copy; final transferred source hashes must
match that verified copy. The source snapshot remains at `/var/folders/5z/3rn3wkms6mzdfwd7cvnwlx6w0000gn/T/hyperraft-continuation-vt2y2l_7/source`.

The older Example validation manifest recorded 408 tests for an October 9
working tree based on `c6af75e`. It retains a successful build log and aggregate
count, but not the per-test XML needed to explain the exact nine-case delta.
This continuation uses the fresh 399-test XML set and the passing 153 mapped
Gates. It removed no test methods or assertions and does not reuse that older
408-test count as evidence for today's source.

## Remaining boundaries and decisions

- This is not a merge of the entire v1.0 branch. Main retains existing staged
  and unstaged future-design documents. Reconcile their current/future API
  descriptions with the branch's full architecture documentation before
  declaring a single v1.0 architecture baseline. No branch version replaced
  the main checkout's typed-result work.
- Architecture Freeze remains explicitly unapproved in the latest branch
  review; `d22f5d5` reverted the mistaken freeze declaration. A freeze/tag
  decision still belongs to the user. This continuation requests no publish
  or release action.
- The four removed public methods are an intentional, previously approved
  source/binary compatibility break for external users of those test hooks.
- Existing approved Observability exceptions remain: no Sink runtime and no
  independent Client/Control Plane exporter in this phase. Do not add those
  future capabilities merely to replace reserved metric identities.
- Prometheus rule syntax was parsed as YAML; `promtool` validation is not
  included. MGT frontend and Example repository were not changed or rebuilt.
- No benchmark, stress campaign or long soak ran; no 0.2 ms latency or other
  performance target is claimed. Passing regression tests are evidence, not
  a proof of all Raft executions.
