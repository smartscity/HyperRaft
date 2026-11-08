# First-business-write comparison evidence

| Run | Source | Outcome | Retained measured requests |
|---|---|---|---:|
| [42456413770](https://github.com/smartscity/HyperRaft/actions/runs/42456413770) | 33440f8 | INCOMPLETE: final follower Apply-task snapshot raced with task finalization | 7 (6 probe-free, 1 diagnostic) |
| [42456870113](https://github.com/smartscity/HyperRaft/actions/runs/42456870113) | 5cceb5653b446a96eac6b451aebba746727639b5 | COMPLETE: 12/12 samples; independent validation passed | 12 (6 probe-free, 6 diagnostic) |

The first run is preserved and never pooled into the replacement comparison.
The correction waits for task finalization **after** the captured result timestamp;
production code and measured-request execution are unchanged. Each sample is one
fresh JVM/fleet/history and one business request. Three trials do not queue three
writes in the same fleet. There is no business warmup. Matrix runtime for the
successful run was 124.460 seconds, within the 600-second bound; no timed sample
was automatically retried inside either matrix.

The successful runner was Ubuntu 24.04 / Linux 7.0.0-1017-azure, AMD EPYC 7763,
2 vCPU, 8,317,935,616 bytes RAM, ext4 /dev/root, Temurin 21.0.13+9-LTS.
Replicas and driver share the host/JVM. These are first-write observations, not
dedicated capacity, warmed steady state, network-link RTT or power-loss proof.

ZIP digests matched the GitHub artifact metadata:

- Failed artifact [13608355122](https://github.com/smartscity/HyperRaft/actions/runs/42456413770/artifacts/13608355122), 16,318,574 bytes: `82653054d854659e747afc1696963f83598f8801c2c888a62ea4d7e937e121d5`.
- Complete artifact [13607778354](https://github.com/smartscity/HyperRaft/actions/runs/42456870113/artifacts/13607778354), 27,353,693 bytes: `48dd4b8cb9f83b448f1246709369f48af286798e3d4c5e34196a7b7afef96429`.

Each run directory retains exact commands, source/binary hashes, original
measurement manifest, independently generated full artifact manifest, preflight,
every single-write receipt/environment and native JUnit XML. Full JFR, exported
JSONL and process logs remain in the downloadable artifacts (90-day retention).
Local downloaded ZIPs were also retained under `/tmp/hyperraft-single-<run>.zip`.

Fresh successful-run checks: Java build/installDist; 4 Java tests (2 native H/J
cases + 2 readiness/finalization tests), 0 failures/errors/skips; 127 Python tests;
6/6 complete diagnostic traces with exact request/stage partitions and startup
exclusion. Re-reduction of the downloaded artifact passed locally. Diagnostic
recordings have no async sampling, truncation or native signal-dump interference.

Full production evidence is **inherited**, not rerun: successful 42446672268,
source c3dd7f1, 779 standard + 6 native tests, 198 integration tests included,
4 opt-in standard skips covered by native runs, ACTIVE_GATE 131/131,
ARCHITECTURE_GATE 22/22, MISSING_TEST 0. The workflow verified that exact run and
an unchanged diff for all production modules and root build configuration.

Reproduce offline qualification after extracting the complete artifact:

```sh
python3 -B scripts/benchmark/normal_single_write.py validate \
  --output /tmp/extracted/measurement --report /tmp/single-analysis
```

[Chinese and English reports](../../analysis/2026-11-08-single-write/README.md)
include the complete twelve-position comparison, full current-RPC/follower costs,
source boundaries, candidates, remaining unknowns and the failed-attempt ledger.
