# Phase F: final matched diagnostics and fixed-work matrix

[Actions 41187550462](https://github.com/smartscity/HyperRaft/actions/runs/41187550462),
job 124497450324, completed successfully. Original runtime:
`d301fd779fdf8e6f6a351de2ec889f8811866240`; retained runtime and common harness:
`83c9c063ddd1623db944ab7e12bbf7f3ea432173`. Production main sources outside the
benchmark exactly match retained cache commit `5e10100a9c2b6367a335f86463fd0597b774ee3b`.
No scheduling rotation was reintroduced.

The run contains 18 instrumented normal-write diagnostics, 108 probe-free normal
matrix samples and 12 separate cache-cold/warm storage samples. Every normal case
checks complete account/receipt/outbox history on all replicas. Fixed arrivals
retain every intention and pre-admission driver drop. Arrival 1500/s and 5000/s
have unequal accepted histories: their latency ranking is NOT_COMPARABLE.

## Raw archive and local validation

[Artifact 13038554435](https://github.com/smartscity/HyperRaft/actions/runs/41187550462/artifacts/13038554435)
contains 146,647,073 bytes, SHA256:
`8d20acc52834046ed227f5dad549abdaeec152844454f84c3da264e1889a2596`.
GitHub expiry: 2027-01-29. Full verified ZIP retained outside Git at
`benchmark-results/normal-write-optimization/phase-f-41187550462/raw.zip`.
773 entries expand to 1,617,540,588 bytes. Preserve this ZIP beyond remote expiry;
compact checked-in evidence does not replace raw JFR and per-intention records.

Both original raw manifests, source/binary identities, common benchmark JAR and
external dependencies were locally revalidated. All 18 trace populations and all
120 matrix samples were recomputed successfully. No native signal diagnostic
dumps were present. One UNKNOWN storage slot in candidate diagnostic sample 3.5
is retained explicitly; its mean pre-send overlap is about 0.001 ms. Both HyperRaft
variants have zero observed protocol retransmissions in this final diagnostic.
No failed measurement was retried.

Remote correctness scopes: Runtime 132, Storage 59, benchmark correctness 26,
baseline explicit probes 2, candidate probes 4; zero failures/errors/skips in each.
Python 75 passed remotely and again locally; scopes overlap and are not unique
new tests. Remote builds passed in 2m6s / 2m39s. Full-cache-snapshot fault proof
and final local adapter proof remain separately identified in Phase B and
[phase-f-local](../phase-f-local/README.md); this was not a new whole-repo clean build.

## Evidence ownership

- `comparison.json`: recomputed diagnostic populations, all twelve stages,
  retrieval, wait intersections, peer gates and sample dispersion.
- `matrix-summary.json`: pooled raw quantiles and individual fixed-work samples;
  native durability settings, overload accounting and process resource brackets.
- `resource-details.json`: all 108 native Prometheus before/after reductions and
  GNU time lifecycle values. Three-node snapshots are sequential/non-atomic and
  precede final follower-history verification. Native JRaft internals are N/A.
- `storage-windows.json`: Leader append/commit operations with contained force
  wall spans and residual; operation-weighted means differ from request stages.
- `tails.json` / `tail-focus.json`: untrimmed diagnostic tail locations and exact
  same-Leader interval intersections for request 1103 in sample 1.5.
- `validation.json`, `actions.json`, compressed logs and `provenance/`: source,
  hashes, environment and scoped correctness evidence.
- `document-verification.json`: final document/figure validation, separate from
  Java correctness and timed performance acceptance.

## Reproduce without rerunning timing

From the repository root, extract the full verified archive to `RAW`, then run:

```sh
python3 -B scripts/benchmark/normal_write_compare.py report --output RAW/diagnostic
python3 -B scripts/benchmark/normal_matrix.py report --output RAW/fixed-work
python3 -B scripts/benchmark/normal_matrix_resources.py --input RAW/fixed-work --output resource-details.json --report-dir REPORT
python3 -B docs/benchmark/evidence/2026-10-31-normal-write-optimization/phase-c-41179560531/analyze-storage.py RAW/diagnostic storage-windows.json
python3 -B scripts/benchmark/normal_write_tails.py RAW/diagnostic tails.json
python3 -B docs/benchmark/evidence/2026-10-31-normal-write-optimization/phase-f-41187550462/analyze-tail-focus.py RAW/diagnostic tail-focus.json
python3 -B scripts/benchmark/normal_matrix_report.py --diagnostic RAW/diagnostic/comparison.json --matrix RAW/fixed-work/matrix-summary.json --output REPORT --run 41187550462
python3 -B docs/benchmark/evidence/2026-10-31-normal-write-optimization/phase-f-41187550462/render-final-review.py
```

The last command renders the reviewed final narrative against these checked-in
validated summaries. Prior reports and rejected trial evidence are preserved.

## Decision and limitations

Retain the bounded recent-log cache, with demonstrated fixed-work mean gains and
explicit unresolved tail regressions. Default 64-inflight mean improves 18.40%
and P99 7.03%, yet remains slower than JRaft. History-preload P99 worsens 28.70% in
all three rounds; 32 KiB has no clear mean benefit. The scheduling rotation remains
reverted. Overall performance objectives are PARTIALLY_MET, not universal PASS.

Three durable replicas share one JVM on an EPYC 7763, two-vCPU hosted runner,
Java 21.0.13+9-LTS, 1 GiB heap and ext4. Native storage layouts, batching and
observation costs differ. Three repeats are descriptive, not independent-host
confidence intervals. CPU/off-CPU flame graphs, exclusive network/device timing,
hardware power-loss qualification, weaker durability and formal distributed or
long-soak capacity remain NOT_MEASURED / NOT_VERIFIED / NOT_RUN.
