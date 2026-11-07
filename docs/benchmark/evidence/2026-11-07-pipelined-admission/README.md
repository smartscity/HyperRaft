# Bounded pipelined admission: completed evidence

Execution and correctness: **PASS**. Stable performance adoption: **NOT_MET**.
The candidate remains an experiment; no merge, release or deployment is justified
by this run. Old reports are preserved.

- [Chinese overview and twelve-position review](../../analysis/2026-11-07-pipelined-admission/final-report.zh-CN.md)
- [English overview and twelve-position review](../../analysis/2026-11-07-pipelined-admission/final-report.en.md)
- [Machine-readable final verification](remote/verification.json)
- [Ownership, correctness and decision](../../../engineering/Normal-Write-Pipelined-Admission-2026-11-07.md)

## Source and execution identity

| Field | Value |
|---|---|
| Actions | [42360281938, attempt 1](https://github.com/smartscity/HyperRaft/actions/runs/42360281938) |
| Job | 128367006836, verify-and-measure, SUCCESS |
| Measured candidate | `fad99611473869d1bd4553b708557a6200e5fc07` |
| Production implementation | `81214ab` |
| Pre-change Runtime control | `52858aa3f4d273ba2a4166479af01d8fcbb02f6d` |
| Comparison | Same-harness baseline, bounded-admission candidate, JRaft 1.4.1 |
| Matrix | 54 samples; three rounds; windows 1/2; empty and 4096-record history |
| Measured successful requests | 184,320; zero driver drops |
| Samples | 36 probe-free × 4096; 18 diagnostic × 2048; separate 512-request warmup fleet |
| Time | 2026-11-07 UTC; measurement wall 895.029 s within 4200 s budget |
| Hardware | GitHub hosted; 2-vCPU AMD EPYC 7763; 8,317,935,616 bytes RAM; ext4 |
| Runtime | Temurin 21.0.13+9-LTS; 1-GiB heap; three replicas and driver in one JVM |
| Artifact | `normal-write-pipelined-admission-1`, ID 13570138971, 43,783,992 bytes |
| ZIP SHA-256 | `61a2007cb88bcaee6d087c56f480f5101cc67ecdc5657e7f040fdac6789334ab` |
| Artifact retention | Expires 2027-02-05T09:34:04Z |

The full archive was downloaded and its digest matched the GitHub artifact
metadata. Local extraction: `/tmp/hyperraft-pipeline-42360281938/`; temporary
paths are not permanent retention. The Actions artifact contains all raw request
latencies, JFR/event traces, native settings, process logs, compatibility fixtures,
JUnit XML, controls and provenance. Compact summaries and verification are
committed here; download the full artifact before its retention expires if needed.

Native entry/message settings are 32 entries / 49,152 bytes, replication windows
1/2, and aligned JRaft applyBatch/pipeline/sync/syncMeta flags. Realized disk batches
and force counts are not assumed equal. The baseline already includes completion
wakeup and early commit checks. No timed retry or additional measurement occurred.
This is not a dedicated, multi-machine capacity result or performance SLA.

## Verification actually completed

- Local Java 21 offline clean build, normalStageTest and installDist: PASS, 31 min.
- Hosted clean build and the same targets: PASS, 17m29s. 773 standard Java tests,
  six native probes, zero failures/errors; four opt-in standard-task skips are
  exercised in the native task. Runtime 157 and integration 198 are subsets.
- ACTIVE_GATE 131/131 and ARCHITECTURE_GATE 22/22 PASS; MISSING_TEST=0.
- Three control compatibility fixtures correlate all 128 requests each.
- Hosted Python analysis tests: 91 PASS. Final offline report suite: 93 PASS.
  The two additional tests verify exact position-6 partitioning and rejection of
  missing/duplicate/reordered markers; they do not introduce production probes.
- Independent local validation of all 54 raw samples: PASS. Source/binary/control
  identity, native alignment, success counts and interference guards passed.
- The original five CI report files were reconstructed with the measured report
  generator and matched byte-for-byte. The enriched reports reuse existing raw
  events and the independently validated summary; no new timing was collected.
- Both overview SVGs and twelve Mermaid SVGs render and were visually reviewed.
  Numeric consistency, source correspondence, links and old-report hashes are
  recorded in verification.json. Mermaid renderer: 11.17.2.

Java gates apply to measured source `fad9961`, whose production/build/benchmark
Java files remain unchanged by final offline report changes. Report-only changes
do not imply another Java build. Architecture ownership remains in
PendingLeaderAppends, with one actual storage operation and owner-only completion.
Tests establish the listed cases, not universal Raft correctness.

## Result and attribution boundary

Default-window probe-free mean: empty history 24.123 → 25.162 ms (+4.31%),
preloaded history 16.326 → 18.463 ms (+13.09%). JRaft: 14.549 / 7.871 ms.
Empty-history P99 improves, while preloaded-history P99 regresses 25.90%.
History mean regresses in every round. The stable-adoption criterion is NOT_MET.

Diagnostic position 1 improves 15.052 → 6.678 ms, but position 9 grows
35.093 → 47.166 ms. Position-6 reservation-to-submission grows 1.415 → 9.680 ms;
submission-to-I/O changes 1.024 → 0.978 ms. Earlier admission largely moves waiting
before actual storage submission. These subspans contain preparation/scheduling
as well as queue residence; do not label either a pure executor or lock cost.

For the same 6144 diagnostic entries, append batches increase 339 → 415 and
entries/batch fall 18.12 → 14.80. Existing-reservation-first flushing is confirmed
in source, but ingress availability at each flush was not measured. Its exclusive
causal share is UNKNOWN. Remaining local-durable/ACK-to-dispatch progression also
increases; this candidate does not introduce an autonomous disk consumer.

Next candidate: independently test bounded top-up before dispatch, with ingress,
pending count and actual batch identity correlated. Autonomous ordered shared-worker
disk consumption is a later design question. Both proposals are NOT RUN. Timed
low-load/cross-Group comparisons remain NOT RUN; correctness tests are not timing.

## Reproduce analysis without rerunning Benchmark

Download the linked artifact, extract it into `/tmp/pipeline-evidence`, then use
the final report revision for offline analysis:

```sh
python3 -B scripts/benchmark/normal_pipelined_admission.py validate \
  --output /tmp/pipeline-evidence/measurement
python3 -B scripts/benchmark/normal_pipeline_report.py \
  --input /tmp/pipeline-evidence/measurement --output /tmp/pipeline-report
python3 -B -m unittest discover -s scripts/benchmark -p 'test_*.py'
```

The report command creates bilingual Markdown, resource SVGs, Mermaid sources and
statistics; Mermaid SVG exports are retained alongside this report. Full timed
reproduction is the explicit `run_benchmark=true` dispatch of
[the workflow](../../../../.github/workflows/benchmark-pipelined-admission.yml),
which builds controls and runs compatibility gates before timing. Exact Java
commands and binary hashes are in `remote/receipt.json`. A report-only push does
not alter the dispatch request or start another timed run.
