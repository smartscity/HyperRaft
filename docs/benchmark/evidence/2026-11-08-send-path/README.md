# First-send diagnosis: preserved evidence

Two distinct successful runs; no timed case was automatically retried:

| Cohort | Actions | Source | Samples / measured requests | Purpose |
|---|---|---|---:|---|
| First run | [42446672268](https://github.com/smartscity/HyperRaft/actions/runs/42446672268) | c3dd7f1 | 18 / 61440 | Probe-free E2E plus first-send owner/window diagnostics |
| ACK supplement | [42448485428](https://github.com/smartscity/HyperRaft/actions/runs/42448485428) | af8b7ed | 6 / 12288 | Separate ACK delivery/admission/queue/handling cohort |

Production protocol/storage code is identical across both runs. New ACK probes
change diagnostic overhead; never pool their timings or subtract their means as
an optimization gain. Both profiles compare H/J within the same runner using W1,
64 inflight, 29-byte commands and aligned JRaft batch/window/sync settings.

Each run directory retains artifact identity/SHA-256, exact execution receipt,
measurement summary, original manifest, an independently calculated full raw
manifest and JUnit XML. First-run reports are preserved as gzip files. Full JFR,
JSONL and native traces remain in the corresponding downloadable Actions artifact.
The downloaded ZIP SHA-256 matched GitHub's artifact digest for both runs.

- First ZIP: `c451c3346a83df4b5b82e533c6fabd3215d4f1b750eb8a29e37ec5e4e567df19`
- ACK ZIP: `4121c8b816207c95543abc37bba3efe22be6c7134d9433ecc6cad57eb82b984b`
- Full first-run correctness: 779 standard tests plus 6 native tests; 0 failures,
  4 standard opt-in skips covered by native execution; 198 integration tests included.
  ACTIVE_GATE 131/131, ARCHITECTURE_GATE 22/22, MISSING_TEST 0.
- Supplement: full production correctness explicitly inherited after source/run
  verification; fresh 6 native tests and 123 Python tests passed before timing.
- Local final analysis: 123 Python tests; independent reductions from both raw
  archives, exact request partitions, native ACK identity checks and diagram review.
- Performance optimization/adoption: NOT RUN / NOT_EVALUATED. This task measures
  and attributes observed waiting; it does not change production scheduling.

Original 42376878427 data is separately re-correlated in `retrospective.json` in
the report directory. Its original report remains unchanged. The original
5.865124 ms is not relabeled as a measurement of the new probes.

Reproduce after extracting each artifact (paths are examples):

```sh
python3 -B scripts/benchmark/normal_send_path.py validate \
  --output /tmp/first/measurement --report /tmp/first-analysis
python3 -B scripts/benchmark/normal_send_path.py validate --ack-only \
  --output /tmp/ack/measurement --report /tmp/ack-analysis
python3 -B scripts/benchmark/normal_send_path_report.py \
  --input /tmp/first/measurement --analysis /tmp/first-analysis \
  --ack-input /tmp/ack/measurement --ack-analysis /tmp/ack-analysis \
  --output /tmp/final-report
python3 -B scripts/benchmark/normal_send_path_retrospective.py \
  --input /tmp/original-42376878427/measurement --output /tmp/final-report/retrospective.json
```

Generate the retrospective before rendering the final report if its historical
section is needed. Final verification and localized figures are linked from
[the report directory](../../analysis/2026-11-08-send-path/README.md).
