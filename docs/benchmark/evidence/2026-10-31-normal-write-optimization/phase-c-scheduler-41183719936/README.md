# Phase C scheduling trial: rejected for retention

[Actions 41183719936](https://github.com/smartscity/HyperRaft/actions/runs/41183719936)
compared cache baseline 9942c1373eb206685d3323eb942062f3d33f268b and scheduling trial
7ee17c9e2c440f8ebad36de0de2efbb5eb554340 using the same 7ee17c9 harness and JRaft1.4.1.
Three B/C/J/J/C/B rounds, eighteen complete samples, one EPYC7763 /2vCPU runner,
Java21.0.13+9,ext4,1GiB heap,native durability,64inflight. Hardware differs from
previous Phase B and C diagnosis; do not compare absolute cross-job numbers.

[Artifact13036312756](https://github.com/smartscity/HyperRaft/actions/runs/41183719936/artifacts/13036312756)
contains135,277,353bytes; SHA256
`fa6e78726fcad94f250c7faca0738b546c6edfd7c6ef0e5b0e7fef6553bfd39f`.
Expires2027-01-29. Complete verified ZIP retained outside Git at
`benchmark-results/normal-write-optimization/phase-c-scheduler-41183719936/raw.zip`.
Compact evidence does not replace raw JFR; preserve the ZIP after remote expiry.

Strict local revalidation completed with exit0: raw manifests, complete request
correlation, source/binary identities, common harness/external dependencies,
cache presence for BOTH runtimes, native-dump absence and balanced gate coverage.
31,664baseline,33,089candidate,47,089JRaft requests, with all tails retained.
Remote correctness:133Runtime,59Storage,5native startup,3baseline/3candidate
fixed-work tests; zero failures/errors/skips. Python69passed. Local full candidate
build725standard tests with2opt-in skips plus3native tests is separately retained
in ../phase-c-scheduler-local/. Raw logs preserve these distinct scopes.

Decision: ROLLBACK scheduling. Pre-send mean29.726→9.807ms is real, but E2E pooled
mean121.210→116.298ms is not consistent across rounds: sample-mean changes
−11.88%,+1.23%,+0.16%. P99.9 increases358.196→470.888ms. Admission and ACK waiting
increase. Preserve the bounded cache and benchmark TCP reservation repair; restore
only the scheduling trial and its candidate-specific fairness assertion. The
trial and its negative-control fixture remain reproducible at7ee17c9.

Storage audit counts actual contained forces, without attributing residual time
solely to channel open/close. More commit operations do not mean more total Leader
forces: append batches grow at the same time. Peer/slot constraints and resource
roles overlap and cannot be added into exclusive device/CPU costs.

Revalidate after extracting the complete archive:

```sh
python3 -B scripts/benchmark/normal_write_compare.py report --output EXTRACTED/measurement
python3 -B docs/benchmark/evidence/2026-10-31-normal-write-optimization/phase-c-41179560531/analyze-storage.py EXTRACTED/measurement storage-windows.json
python3 -B docs/benchmark/evidence/2026-10-31-normal-write-optimization/phase-c-scheduler-41183719936/render-report.py
```

No automatic repeat, protocol window expansion or production capacity claim follows
this rejected optimization. Fixed-work/history/arrival controls remain Phase F.
