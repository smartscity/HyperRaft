# Phase C gate diagnosis: unchanged cache runtime

[Actions 41179560531](https://github.com/smartscity/HyperRaft/actions/runs/41179560531)
and [artifact 13033994762](https://github.com/smartscity/HyperRaft/actions/runs/41179560531/artifacts/13033994762).
Raw ZIP: 203,243,322 bytes; SHA256
`3de99d0a2c249d8875b91657c683e26d4fc89495f15a5b4d77e1210c38a3f693`.
Artifact expires 2027-01-29. The complete archive is retained locally at
`benchmark-results/normal-write-optimization/phase-c-41179560531/raw.zip`
(Git-ignored); preserve it after remote expiry. Compact summaries cannot rebuild JFR.

Original runtime d301fd779fdf8e6f6a351de2ec889f8811866240; cache runtime and common
harness 9942c1373eb206685d3323eb942062f3d33f268b. The cache runtime production
sources equal Phase B 5e10100. This run adds only benchmark-owned observations;
it is not a new runtime optimization. All three B/C/J/J/C/B rounds completed on
one 2-vCPU EPYC 9V45 hosted runner, with original native durability, 64 inflight,
one Group, three replicas per JVM, 1GiB heap, fresh 10-second measured fleets and
separate 5-second warmup fleets. Fixed-inflight growing history remains different
from fixed-work/equal-arrival performance. Formal capacity: NOT_COMPARABLE.

Full ZIP SHA256, raw manifests, before/after source/binary identity, common
harness/dependencies, native-dump absence, complete timelines and history/replica
agreement were revalidated locally with exit 0. There are 54,410 original,
63,474 cache and 72,993 JRaft measured requests, without omitted tails. Remote
baseline fixed-work 2, candidate fixed-work 3 and Storage 59 tests passed; Python
68 passed. `validation.json`, `provenance/` and compressed logs retain that evidence.

Every HyperRaft sample has exact two-peer append-opportunity and tracked-entry
coverage, balanced storage slots, no unknown slots and zero observed data retries.
Peer occupancy and storage intersections are overlapping observations. The
request-window partition is by slot type, not exclusive hardware service time.
Track-to-owner-ACK includes transport, follower storage and owner consumption.
JRaft equivalent internal window evidence is unavailable rather than zero.

Revalidate from repository root after extracting the complete archive:

```sh
python3 -B scripts/benchmark/normal_write_compare.py report --output EXTRACTED/measurement
python3 -B docs/benchmark/evidence/2026-10-31-normal-write-optimization/phase-c-41179560531/analyze-storage.py EXTRACTED/measurement storage-windows.json
python3 -B docs/benchmark/evidence/2026-10-31-normal-write-optimization/phase-c-41179560531/render-report.py
```

The frozen renderer rebuilds this run's bilingual tables and figures. Per-case
values, preparation reasons, slot partitions, request-weighted means, occupancy,
actual batch sizes, ACK distributions and boundary coverage are in `comparison.json`.

Decision: investigate an isolated fair-scheduling candidate before multiple-flight
complexity. Cache pre-send mean 20.046 ms includes 15.556 ms in APPEND slots;
67.216% of peer preparation opportunities have lagging progress with no data flight,
and per-peer data occupancy ranges 36.4–45.8%. Source inspection shows inbox append
can repeatedly bypass the final queued-read scheduler. These facts justify an
experiment, not a claimed optimization gain. Candidate code, correctness and
repeated timing are separate evidence and are not part of this archive.

`storage-windows.json` records sequential force spans contained in Leader append/commit operations. Its residual is not an exclusive file-open or CPU measurement. The frozen renderer reads the retained file next to itself; to regenerate it, write the analyzer output to that evidence path.
