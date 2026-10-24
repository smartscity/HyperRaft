# Documentation alignment: 2026-10-15

Historical continuation record. The combined mainline is now reviewed in the
[2026-10-17 architecture review](v1.0-Architecture-Review.md); subsequent
corrections and executed checks are in the
[closeout acceptance](v1.0-Acceptance-2026-10-17.md). Counts and worktree state
below belong to this earlier continuation.

## Scope and source precedence

Compared main's local working tree after the validated Client hook cleanup
with `codex/observability-completion` at `d22f5d5`. The initial comparison found
89 differing Markdown paths: 38 code-level, 17 module, 15 flow, 8 configuration,
6 engineering, 2 domain, 1 system, 1 test report and the missing root index.
This task changes only Markdown documentation. It does not freeze, release,
commit, push, change an API, or run a benchmark.

The current main source and the existing typed-result/hook approval records
take precedence over older branch descriptions. The branch supplied useful
current implementation summaries, but was not copied as a complete baseline:
its index still described a frozen/tagged architecture, its write flow returned
WriteResult, and its startup prose called shutdown the reverse of startup.
None of those statements was imported as a current fact.

## Applied facts

- Added `docs/00-README.md` navigation with explicit current/future/history
  distinctions, linking the actual current Gate and continuation evidence.
- Reconciled the direct Gradle graph for 16 normal modules; Core is JDK-only,
  Client/Server have their actual Transport-Aeron edges, and test Tools is an
  explicit integration-test dependency. No dependency changed.
- Corrected Core ownership of StateMachineFactory, the non-generic factory
  result, generic synchronous apply(Command<R>), and direct Client business R.
  Kept the newer retry policy, result encoding and Snapshot ReadIndex work.
- Recorded current ServerConfig bootstrap Groups and createTyped overloads,
  Client builder/bootstrap routing, actual Spring properties, peer SPI and
  current wire codec versions. No future generic transport or bootstrap-free
  Server API was declared implemented.
- Clarified current Tools, Consensus, Replication, Runtime, Observability,
  Discovery, Storage, Control and Spring ownership; removed misleading current
  API implications from earlier helper/Sink/connection sketches.
- Added implemented Rebalance flow 18 to navigation and marked generic Client
  flow 17 and Sink flow 14 as retained future designs. Current startup, write
  and read summaries use current runtime owners. Shutdown follows the actual
  explicit owner order, not a blanket reverse-start rule.
- Preserved the original bodies of 36 substantial documents verbatim
  in expandable historical/proposal sections. Smaller factual corrections have
  before/after evidence in the retained patch. Historical audit findings and
  test counts were not rewritten into current evidence.

## Comparison dispositions

| Disposition of the 89 original differences | Count |
| --- | --- |
| Current facts aligned | 44 |
| Newer main contract or historical baseline retained | 11 |
| Existing detailed/conceptual design retained without branch-wide rewrite | 34 |

Not every textual difference is a defect. Main-only ReadIndex and typed-result
reviews, added Leadership Transfer details, the current approval report and
current Gate output remain. The deleted Core Sink page is not restored. The
branch's complete architecture review remains accessible in its Git history;
it is not relabeled as an audit of the combined current source.

## Verification

The validation checks all changed document links/anchors and whitespace;
the canonical dependency table against actual Gradle declarations, its 16-module
coverage and absence of cycles; source API/codec anchors; absence of imported
freeze claims in current sections; retained-body equality; and unchanged
non-document source hashes. Exact counts and per-file results are retained in
`/Users/liyunlong/Documents/Codex/2026-10-15/task/hyperraft-doc-validation` along with the task-only patch and 89-path disposition manifest.
Before transfer, the entire source fingerprint and original staged diff are
checked for concurrent changes; after transfer, all verified files and the
16 staged documentation paths must still match the expected state.

No Java build or tests were rerun for this Markdown-only continuation. The
previous [technical continuation](Local-Continuation-2026-10-15.md) retains its
94 suites / 399 tests and [153/153 Gates](../testing/gate-results.md); those are
the last executed implementation results, not newly executed documentation tests.

## Decisions that remain separate

1. A future generic TransportClient/ConnectionManager/RpcClient API, its
   authoritative Group-to-Cluster routing/update source, and Group-move failure
   semantics need their own design decision before implementation. The current
   builder's timeout and bootstrap retry behavior are already implemented.
2. Replacing the public bootstrap Group map with storage/Control-only hosting
   is a distinct API change. Keeping its old proposal does not approve it.
3. Sink runtime, independent Client/Control exporters, compression and remote
   Snapshot archive remain future capabilities where absent; reserved metrics
   and diagrams do not authorize those implementations.
4. Architecture Freeze is still a separate unapproved user decision. The
   factual alignment above does not depend on granting it, and this document
   does not declare a release, compatibility freeze or performance target.

Recommendation: use the current typed-result implementation and its owning
contracts as the working baseline; review proposed APIs as separate changes
before attempting an architecture freeze. Do not replace working typed-result
code or historical evidence simply to make the two documentation trees identical.
