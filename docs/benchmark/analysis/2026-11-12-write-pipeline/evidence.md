# Evidence, qualifications and reproduction

## Measured input and result boundaries

- Measured workflow: [43063882810](https://github.com/smartscity/HyperRaft/actions/runs/43063882810), completed 2026-11-11 UTC / 2026-11-12 Asia/Singapore.
- Measured current source/harness: `989cc7df15f33fdeb2849bd3c4efc75d587a6c3e`.
- Complete before distribution: `1764471abffad1e983a3ccec899b92bae6cafdc3`.
- Current production, Java tests, build inputs and native probes match `5ba10f07b4cdc6b68dbbd49802a9b0ac084fba2e`. Later commits repair offline reporting only; they do not represent new timing. Existing unrelated dirty acceptance/codec documents and old codec evidence were excluded from measured production and preserved.
- Full clean Java qualification: [43056705184](https://github.com/smartscity/HyperRaft/actions/runs/43056705184), **836 tests, 202 integration tests, 0 failures/errors, 5 intentional profile skips**. Gate catalog **ACTIVE 131/131, ARCHITECTURE 22/22, MISSING_TEST 0**. This is a prior full gate on the identical Java snapshot, not a second fresh full-suite execution in the timed run.
- Timed run verifies inherited source/JDK identity and qualification artifacts, rebuilds distributions, reruns Python contracts and validates 128 business writes for each complete runtime/JRaft combination with the common harness.
- **27/27 sustained cases and 12/12 cold cases COMPLETE**. Independent business/history/configuration/manifest/trace checks passed before report generation. Steady and cold cohorts are not interchangeable.
- Original workflow conclusion: **FAIL**, solely at Markdown generation (`KeyError: commit_queue`, structural JRaft N/A). Offline repair permits absent JRaft 10/11 only, rejects missing required observations, and has regression coverage. Timing was **not rerun**.
- Replayed both independent validations locally against downloaded raw artifacts. All four regenerated analysis JSON documents exactly match Actions JSON. **153 Python tests PASS** after report repair.
- Localized SVG/Mermaid rendering, numeric checks, link checks and report-regeneration checks are recorded in [delivery checks](../../evidence/2026-11-12-write-pipeline/measured-run/delivery-checks.json).

## Environment and comparability

AMD EPYC 7763 host, **2 visible CPU cores**, 8,317,935,616 memory bytes, Linux 7.0.0-1017-azure, ext4 `/dev/root`, Eclipse Adoptium **21.0.13+9-LTS**. This is a shared GitHub-hosted runner; clients and three replicas share one JVM and CPU budget. Aeron and Bolt/TCP are different transport implementations. The experiment is not a distributed production capacity or SLA qualification.

Both wait for majority-durable commit and Leader Apply, return actual account results, and use W1/32-entry/49,152-byte caps. H also persists commit progress before Apply; J has no equivalent independent commit-index write. Equal durable-success intent does not make storage internals or every probe boundary identical.

Agent-free fixed populations contain 3 × 4,096 = **12,288 requests per variant/workload**. Each diagnostic population contains 3 × 2,048 = **6,144 requests**. Percentiles are recomputed from pooled requests, never averaged. Throughput is total completed requests divided by summed elapsed time. Three cold writes per engine/profile do not supply P99 or throughput.

The current H first-ACK cohort has **0/6,144 ambiguous retries**, as does old H; detailed H rows therefore cover the full cohort. J lacks the correlated first-ACK follower entry, so its detailed 8.x cells remain UNKNOWN. Separate all-follower entries cannot replace that population. Cold method self time includes unobserved callees and pauses; JVM overlap is non-additive temporal evidence.

## Evidence locations

- [Measured-run evidence directory](../../evidence/2026-11-12-write-pipeline/measured-run/): qualification, source, manifests, runtime receipts, original failure log, offline replay and test receipts.
- [Compact raw cases](../../evidence/2026-11-12-write-pipeline/measured-run/compact-cases.zip): original matrices and per-request stage rows, account checks, environments and metadata; [SHA-256 map](../../evidence/2026-11-12-write-pipeline/measured-run/compact-cases-manifest.json).
- [Fixed E2E statistics](pooled-fixed.json), [twelve positions](pooled-stages.json), [complete per-case summary](pipeline-summary.json), [send partitions](pipeline-deep-summary.json), [8/9/12 children](pipeline-paths.json), [all cold calls and partitions](single-summary.json).
- Original complete artifact: `normal-write-pipeline-1`, ID **13876466771**, 132,177,328 bytes, API-reported archive digest `sha256:36ee84788d55b985ddfb4f2473daf84fedcd4418b298d8a78e7c559b2a7a99a9`. Actions retention expires **2027-02-09**; the compact repository copy is not a substitute for full JFR traces.
- Full extracted artifact also retained locally at `/tmp/hyperraft-pipeline-43063882810` (temporary storage, not permanent archival). The original per-population manifests were verified during independent offline replay. The downloaded ZIP was automatically removed by gh; its API digest is provenance, not a claimed local archive-hash verification.
- [Attempt 1 evidence](../../evidence/2026-11-12-write-pipeline/attempt-1/): full Java XML and original compatibility retry limitation. [Attempt 2](../../evidence/2026-11-12-write-pipeline/attempt-2/): JDK version-field mismatch before timing. Neither attempt supplied timed comparison data.

## Reproduction without rerunning Benchmark

Download the existing artifact, then use the report-delivery commit's scripts:

```sh
gh run download 43063882810 --repo smartscity/HyperRaft --name normal-write-pipeline-1 --dir /tmp/pipeline-raw
python3 -B scripts/benchmark/normal_pipeline_validation.py validate --output /tmp/pipeline-raw/measurement --report /tmp/pipeline-replay
python3 -B scripts/benchmark/normal_pipeline_validation.py validate-cold --output /tmp/pipeline-raw/cold --report /tmp/pipeline-replay
python3 -B scripts/benchmark/normal_pipeline_review.py --measurement /tmp/pipeline-raw/measurement --cold-summary /tmp/pipeline-replay/single-summary.json --output /tmp/pipeline-report
```

The generator produces the numeric Markdown, overview SVG and Mermaid sources. Copy the four replay JSON files alongside the report. Editorial findings and this evidence record are reviewed repository artifacts; they are not generated measurements. The checked-in [renderer](generation/render.cjs) produces portable flow SVGs using Mermaid 11.17.2, Playwright/Chrome and Sharp installed outside the repository. Supply `REPORT_NODE_MODULES` and `REPORT_SHARP` as in the renderer header.

## Remaining limits

Combined changes establish a combined outcome, not component ablation. Isolated follow-up optimizations, dedicated-host capacity, multi-machine performance, long soak and hardware power-loss certification remain NOT_RUN/NOT_VERIFIED as applicable. Passing tests does not prove every Raft failure schedule.

The metadata journal activates a new guarded persistence format. The new reader accepts legacy storage; an old binary cannot reopen activated new-format storage. An offline downgrade converter is not implemented. No merge, tag, release, production migration or deployment was performed.
