# Phase B: original / cache candidate / JRaft evidence

[Actions 41176102542](https://github.com/smartscity/HyperRaft/actions/runs/41176102542),
[artifact 13033581522](https://github.com/smartscity/HyperRaft/actions/runs/41176102542/artifacts/13033581522).
The remote artifact expires on 2027-01-29. A complete local copy is retained at
`benchmark-results/normal-write-optimization/phase-b-41176102542/raw.zip` (Git-ignored).
Size: 191,031,262 bytes. SHA256:
`5b9e1843c0daf75a7a71696be8c6bd4245c230919187702c23057fd457b85b83`.
Preserve the local archive after remote expiry; compact summaries cannot rebuild JFR.

Original runtime: d301fd779fdf8e6f6a351de2ec889f8811866240.
Candidate runtime and common benchmark/agent harness: 5e10100a9c2b6367a335f86463fd0597b774ee3b.
Runtime JARs and every dependency hash are separate from the common harness hash.
`receipt.json`, `manifest.json`, and `provenance/` retain those identities.

All 18 cases completed on one 2-vCPU EPYC 9V45 runner: B/C/J/J/C/B, three rounds,
fresh measured fleets, separate 5s warmup, 10s measurement, native durability,
64 inflight, one Group, three replicas in one JVM, 1GiB heap, stage-only JFR.
All 54,990 original, 60,285 candidate and 75,309 JRaft requests correlated.
No failed/omitted requests, trace truncation, native signal dumps, async sampling,
source/binary drift or required environment mismatch were accepted.

The full ZIP SHA256 and strict offline comparison were independently revalidated
locally after download. `validation.json` records checks and remote JUnit counts:
baseline fixed-work 2, candidate fixed-work 3, candidate storage 59; all passed.
The remote Python suite passed 64 tests, recorded in `measure.log.gz`.
Fixed-work fixture timings prove instrumentation/correlation only, not performance.

Reproduce from the repository root after extracting to `EXTRACTED`:

```sh
python3 -B scripts/benchmark/normal_write_compare.py report --output EXTRACTED/measurement
python3 -B scripts/benchmark/normal_write_tails.py EXTRACTED/measurement tails.json
python3 -B scripts/benchmark/normal_write_report.py \
  --summary EXTRACTED/measurement/comparison.json --output REPORT --run-id 41176102542
```

`cases/` retains per-sample accounting, environment, twelve-stage and JFR coverage
summaries. `tails.json` retains slow-request locations and selected measured
force/monitor events. No tails are removed from the main comparison. Per-sample
quantiles and descriptive dispersion remain separate from pooled raw quantiles.
The report's resource annotations identify participating mechanisms, not an
exclusive CPU/network/device decomposition. Missing sampling stays UNKNOWN.

Retain cache for subsequent phases: mean −9.60%, pooled P99 −13.32%, significant
retrieval/monitor reduction in this scenario. Stage 1/7/8/9/11 regressions and
high P99.9 are explicitly retained. Fixed arrivals, fixed histories, cold working
sets and multi-Group performance remain Phase F work. Formal capacity status is
NOT_COMPARABLE; hardware differs from Phase A and the original historical run.
