# S1/S2 acceptance evidence — 2026-10-23

This directory records the observed S2 browser/process acceptance, not a
performance benchmark or an Architecture Freeze. The authoritative scope and
final build result are in [Control 22](../../../05-Code-Level-Design/12-Control-Plane/22-S1-S2-Implementation.md).

The final Java 21 clean build passed in **15m10s** with 87 tasks executed and
**551 tests, including 178 integration tests; zero failures, errors or skips**.
[Machine-readable totals](final-validation.json) include only modules whose
test tasks ran in that build. The Benchmark module and pre-existing reports
outside those modules are excluded. Current gates are 131/131 ACTIVE and 22/22
ARCHITECTURE PASS, with MISSING_TEST=0. MGT separately passed 15 tests,
typecheck/lint/format/build and its real HTTPS proxy E2E check.

## Environment and entry points

- Java 21.0.12+1.1; Node 26.1.0; the repository's production MGT build.
- Six independently configured HyperRaft Server instances in the JUnit process,
  with real Aeron UDP, separate Node storage, three Voters and Learners, and
  two Groups (`process-rebalance`, `unselected`). This is not six independent
  Raft JVMs, and does not establish a multi-host failure-domain claim.
- A separate JVM runs the production `ControlLauncher` with HTTPS, authentication,
  a durable governance directory and Admin protocol floor 7.
- A separate MGT proxy process serves the built UI and forwards to that TLS
  endpoint. The browser uses the local proxy; no browser certificate warning
  was bypassed. Proxy origins are ephemeral and are no longer running.
- Business commands enter through `HyperRaftClient.execute` over Aeron RPC;
  they are not direct mutations of the test state machine.

## Executed sequence and assertions

1. Create and read a saved plan; preview-only permissions cannot execute or
   inspect another Group. Reject malformed input, legacy unbound mutations and
   stale revisions. Concurrent execute requests bind the same operation.
2. Delay exactly one real TimeoutNow. Acknowledge business command `Add(5)`.
   Forcibly kill Control, reopen the same directory, and verify INDETERMINATE,
   HELD and no second TimeoutNow. Acknowledge `Add(7)` through the same client.
3. In the browser, use explicit CHECK and RETIRE confirmation dialogs. CHECK
   performs observations only. RETIRE proves the old trigger ineffective;
   history remains UNKNOWN and resume/close become available. Verify Chinese
   text and 390 px layout, then restore the normal viewport.
4. Send two recovery requests with the same revision and different keys: one
   is accepted and one conflicts. Explicit RESUME cannot replenish the spent
   transfer allowance. CLOSE releases the reservation and keeps UNKNOWN.
   A fresh-key CLOSE against that terminal revision returns the same record.
5. Release the delayed old packet. A new saved plan migrates successfully,
   removes the source replica, and preserves every `unselected` replica.
   Acknowledge `Add(11)` through the same client. All retained replicas reach
   value **23** with the exact business history **[5, 7, 11]**.
6. In the browser, verify the completed plan's Voters and Learners match the
   saved target; the original closed operation remains UNKNOWN/INCOMPLETE.
   Inspect the immutable before/after plan and the 1440 px desktop layout.
7. Release both browser holds; the test exits successfully and closes its
   client, proxy, Control processes, Servers and Aeron driver. Reset viewport
   overrides and close the agent-created tab.

Command:

```sh
JAVA_HOME=/Users/liyunlong/.sdkman/candidates/java/21.0.12+1.1-tem \
./gradlew :hyperraft-control-plane:test :hyperraft-integration-test:rebalanceAcceptance \
  -PmgtNode=/Users/liyunlong/.nvm/versions/node/v26.1.0/bin/node \
  -PmgtBrowserSeconds=900 --console=plain
```

Result: **PASS**, 4m57s including manual browser review holds. This elapsed time
is not a migration latency measurement. The [JUnit report](rebalance-process-acceptance.xml)
records the dedicated acceptance case. Its UTC timestamp corresponds to October
23 in the local Asia/Singapore timezone.

Screenshots:

- [Persisted unknown result after explicit retirement](rebalance-recovery.png)
- [Recovery actions and retained unknown history](rebalance-recovery-actions.png)
- [Completed new plan](rebalance-completed.png)
- [Immutable saved plan](rebalance-saved-plan.png)
- [Closed original operation: UNKNOWN and INCOMPLETE](rebalance-closed-unknown.png)

This establishes the listed execution paths. It does not establish exhaustive
crash-cut coverage, compatibility with every historic binary, multi-Control HA,
multi-AZ/DR, service deployment, or a sub-second switching SLA. Benchmark NOT RUN.

## Rejected-plan diagnostics follow-up

The production API and browser also rejected a saved plan after an external
committed membership change. The page showed the exact expected/observed
`configurationLogIndex`, disabled execution of that stale plan, and offered an
explicit new preview. The server retained the original targets and left its
operation binding empty. [Screenshot](rebalance-stale-plan.png) and
[browser-run JUnit](rebalance-conflict-browser.xml) record this path.

That browser run observed configuration index 0 → 2. The test was subsequently
strengthened to add then remove the same Learner and assert that the actual
member sets returned to their original values before rejecting the old version.
The final build runs that stronger ABA variant; the screenshot is not evidence
of that extra member-set assertion. An initial fixture with an empty Node
configuration was corrected to host the second Group, without weakening the
Server configuration invariant.
The [dedicated stronger ABA report](rebalance-conflict-aba.xml) also passed
before the final clean build.
