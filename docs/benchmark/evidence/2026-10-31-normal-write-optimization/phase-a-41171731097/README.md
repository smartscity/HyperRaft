# Phase A repeated baseline evidence

[Actions 41171731097](https://github.com/smartscity/HyperRaft/actions/runs/41171731097), artifact
[13032020292](https://github.com/smartscity/HyperRaft/actions/runs/41171731097/artifacts/13032020292).
The remote artifact expires on 2027-01-29. Its full 74,820,959-byte archive is also
retained locally at `benchmark-results/normal-write-optimization/phase-a-41171731097/raw.zip`
(ignored by Git). SHA-256:
`436f5e0b9e757ea935c308a2270d130ae08d3356c2ed1377040db9564aa4fe9d`.
Do not discard the local archive when cleaning benchmark outputs if historical raw
traces are still needed; the compact committed summaries cannot reconstruct raw JFR.

Unzip the archive to a fresh directory, then run from the repository root:

```sh
python3 -B scripts/benchmark/normal_repeated_analysis.py EXTRACTED --output summary.json
```

The analyzer revalidates all manifests, complete request timelines, successful
history/replica checks, source identity, stage-only recording and environment.
Only the three repetition-specific native diagnostic output directories are
normalized for cross-repetition JVM argument comparison; JVM options and agent
paths remain exact. Every original JVM argument remains in comparison.json.

Fixed-work `normalStageTest`: 2 tests, 0 failures/errors/skips; 128 requests per
engine. Measured cases: 29,982 HyperRaft and 46,105 JRaft complete requests.
These are hosted diagnostics on EPYC 7763, not a formal capacity baseline or an
optimization compared with the original EPYC 9V74 run.
