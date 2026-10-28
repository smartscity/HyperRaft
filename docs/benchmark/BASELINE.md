# HyperRaft baseline register

Status: **BASELINE_ESTABLISHED = NOT_RUN**. Source freeze is not a performance baseline.
Benchmark requirements follow the user's second brief and P0-8 remote acceptance.

## Immutable source candidates (2026-10-27)

| Candidate ID | Full source SHA | Initial dirty | Role |
|---|---|---|---|
| HR-20261027-REMOTE-e9343b0 | e9343b0a23027d757d02d89d1fea55d6e59ac111 | false (commit archive) | GitHub main, verified through GitHub API this session |
| HR-20261027-LOCAL-507db6f | 507db6f7d168260be5e47dba0446dbd0ba8ec36f | false | Local main before this task; includes JRaft and write batching |

Do not silently substitute these versions. The test branch starts at the local
candidate. No new Raft optimization precedes its performance measurement.
The source commits are retained in Git; local safety archives are at
`/private/tmp/hyperraft-baseline-preflight-20261027/` (temporary, not durable storage).
Archive SHA-256: local `2e14b71965f4b69412a796cb68a62eecaad2540592c9646901faef42aaafff66`;
remote `d3862eb009be5c5c4f1deffa099f2121bd5290ee7b738e48368453a19b815896`.

## Required measurement identity

A completed baseline ID must bind source SHA/tree fingerprint, clean status,
installed JAR hashes, suite/plan digest, actual JDK/vendor/GC/JVM arguments,
heap/direct-memory limits, Aeron version, CPU/model/core/frequency/NUMA, RAM,
OS/kernel, disk model/filesystem/mount settings, runner and storage identities,
topology/isolation, workers/queues, batch/wait, fsync and success semantics.
Unavailable fields remain UNKNOWN and must not be treated as equal hardware.
The current environment probe does not capture all frequency/NUMA/disk-model,
mount or effective direct-memory/worker settings; formal metadata remains incomplete.
Runtime Git identity alone does not prove which source produced an installed JAR.
The Quick workflow therefore retains fresh-build commit and installed JAR hashes.

Formal storage must retain immutable raw receipts, histograms, process logs,
environment, binaries/source archives and their hash manifests beyond Actions'
90-day artifact retention. No dedicated runner or immutable external archive has
been configured by this task. Current candidate environments are NOT_VERIFIED.

See [methodology](METHODOLOGY.md), [results](RESULTS.md) and
[remote acceptance](GITHUB-ACTIONS-ACCEPTANCE.md).

## Executed smoke identity

`HR-QUICK-20261027-f6ecd13-40450313597` identifies the completed short hosted run,
not a formal baseline. Full source SHA `f6ecd132c130118c6af38c0f47a9f38c36614871`;
source tree fingerprint `3753ab212c4f3371a11e38f5a0161fcdc6a8dfe3e9a9cc734ffc959699eea04f`;
plan digest `67cd561c6052326ae26a6f528b00779c6c5cd64c83d56fd706ef144e40f1d5d3`.
The source was clean. Raw/report archives and exact hardware/JVM information
are retained in [Actions acceptance](GITHUB-ACTIONS-ACCEPTANCE.md). The original
source candidates above remain unchanged. No cross-hardware median is calculated.

## Executed diagnostic identity

`HR-DIAGNOSTIC-20261027-0a2d232-40511174314` identifies the later instrumented
hosted sample, not a formal baseline. Full source SHA
`0a2d232eda648287c1bfe500ba232209844aae32`, dirty=false, source tree fingerprint
`c627fd1ce4497a77e73a3426f5545d3f2405ac8e5f9911b3cf30761153ff33ca`, plan digest
`67cd561c6052326ae26a6f528b00779c6c5cd64c83d56fd706ef144e40f1d5d3`.
The shared Quick plan does not make environments equivalent: this run uses AMD
EPYC 7763 and enables diagnostic recording plus physical observation. The earlier
run uses Intel Xeon Platinum 8573C with observation disabled. They remain separate
immutable evidence identities, with no pooled median or performance delta.
The 2026-10-28 correctness/report changes do not rename either measured snapshot.
