# Control correctness investigation evidence

This directory retains successful and failed verification attempts from the
2026-10-28 UTC continuation: 18 workflow records and 45 actual job logs. It
contains no new timed Benchmark measurement. Final source `8a5fce1` passes both
workflows; `final-quick.zip` has 692 tests / 198 integration, and each of the four
Build artifacts has 656 tests / 198 integration, all with zero failures/errors/skips.
`final-artifact-downloads.json` maps GitHub artifact IDs to their retained bytes.

- `workflow-jobs.json`: original run/source identities, job timestamps, runner
  labels, step outcomes and failures. Skipped measurement/report jobs are not runs.
- `job-hardware-tests.json`: CPU/RAM from each job log; Maven counts deduplicated
  by class, Quick counts independently computed from original JUnit XML. Missing
  totals remain null rather than inferred from another job.
- `artifacts.json`: GitHub artifact identities, URLs and server-reported digests.
  A listed artifact is not necessarily downloaded; locally retained bytes are
  identified separately in `sha256.json`.
- `actions-logs.zip`: original per-job logs, including failures. It is a local
  evidence bundle, not itself a GitHub artifact.
- `live-http-failure.zip` and `live-http-predeadline.txt`: actual complete-body
  TLS timeout with child and parent stacks before the ten-second request expiry.
- `early-rejection*-red.zip`: rejected incomplete-publisher experiment. These
  are not evidence of the cause of the complete-body TLS failure.
- `request-order-red.zip` / `request-order-green.zip`: raw-socket ordering
  regression with and without pre-response consumption. This verifies a contract,
  not the exact historical JDK/TLS race.
- `final-local.zip`: the intermediate HTTP correction (118 Control and nine
  integration invocations). The old recovery assertion did not reproduce locally.
- `publication-order-red.zip` / `publication-order-green.zip`: four synchronous
  callback/concurrency regressions fail before terminal publication is reordered.
- `admission-red.zip` / `admission-green.zip`: immediate resubmission and stale
  cleanup; five final cases also verify global/Node limits and caller cancellation.
- `leadership-view-red.zip` / `coherence-green.zip`: controlled snapshot/release
  interleaving and the latest full Control plus affected integration verification
  (128 + 4 tests, zero failures).
- `publication-race-release.zip` / `leadership-view-snapshot.zip`: original hosted
  failures that exposed the two confirmed publication defects.
- Other local/Quick/rehearsal ZIPs retain each named intermediate verification.
  `first-ci-failures.zip` is a local bundle containing the original failed
  artifact and logs; its outer digest differs from the original artifact digest.
- `nightly-plan.json` / `release-plan.json`: PLAN_ONLY, never execution evidence.
- `runner-readiness.json`: read-only environment check; no runner configured.

`sha256.json` hashes every retained file except itself. Failure histories and
root-cause uncertainty are explained in the
[Control investigation](../../../engineering/Control-Timeout-Evidence-2026-10-28.md)
and [remote acceptance](../../GITHUB-ACTIONS-ACCEPTANCE.md).
