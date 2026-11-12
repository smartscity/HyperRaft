# Publication evidence and reproduction

Measured source: `2d6bd065d0a2e8cdb5ca9d587f032e3c5e8642aa`; final production checkpoint:
`64754ff15adfec3f61b3b98fcc1324989bab98b8`. This publication changes report wording,
diagrams and offline evidence only. All 934 Java/build input hashes still match
the final clean gate, and no production or benchmark Java/build diff exists.

[Actions](https://github.com/smartscity/HyperRaft/actions/runs/43258599799) completed
successfully. The [artifact](https://github.com/smartscity/HyperRaft/actions/runs/43258599799/artifacts/13965524462)
contains all raw histories, JFR exports, fixtures and JUnit evidence. Its 327,559,957-byte
ZIP was independently hashed as
`030d0e4adec868a9b3f48666bd69e1983445c0fd0dca42aa120443600e9f43dd` before extraction.
All 741 files extracted with ZIP CRC checks. GitHub currently retains the artifact
until 2027-02-10; the complete local copy is
`/tmp/hyperraft-five-stages-43258599799`, alongside its ZIP.

## What was verified

- [Qualification](qualification.json): 63 sustained cases, 12 cold first writes;
  pinned complete runtimes, common harness/dependencies, effective JRaft options,
  immutable manifests, all request correlations and observer partitions PASS.
- [JUnit](junit-summary.json): 889 records, 202 integration tests, no failures or
  errors; five default diagnostic-profile skips have corresponding dedicated tasks.
  [Gates](gate-results.md): ACTIVE 131/131, ARCHITECTURE 22/22, missing 0.
- [Independent fixed-work arithmetic](fixed-independent.json): 172032 requests,
  466 comparisons PASS. [Independent diagnostic arithmetic](diagnostic-independent.json):
  43008 requests, 665 comparisons PASS. These standard-library checks do not replace
  JFR re-correlation, which was also replayed separately.
- [Physical verification](physical-verification.json): all 42 matrix files match
  the raw manifest; per-node and pooled counters match full-archive re-extraction.
  The [extractor](physical-extractor.py) performs offline extraction, not benchmark
  qualification. Its retained self-check log covers eight checks.
- [Original report reproduction](original-regeneration.json): all 20 original
  Actions report files are byte-identical. [Revised base reproduction](base-regeneration.json):
  all 20 current-generator base files are byte-identical across two executions;
  all 13 numerical JSON sidecars remain unchanged from Actions.
- [Python checks](python-tests.json): 182 PASS after the publication corrections.
  The Actions snapshot ran 181; the added test covers late-marker caption boundaries.
- [Browser rendering](render-results.json), [actual PNG review](visual-review.json),
  and [final input binding](render-binding.json): eight localized diagrams PASS.
  Mermaid 11.17.2 and Playwright 1.63.0 rendered real SVG DOM, checked XML, bounds,
  deterministic output and numerical labels. Original overview/sequential SVG
  sources remain intact; Mermaid exports are the serialized browser output.

The early rendering check incorrectly counted a footer beginning with “9” as a
table row. Its selector was corrected to the table-label column; no chart data
or bounds check was weakened. The failed attempt remains in the local render
evidence. JRaft's next Apply node was also moved outside position 5 before final
visual qualification. No timed case was retried or omitted.

## Reproduce without running another benchmark

From the repository root, use the full downloaded artifact and a new report directory:

```sh
python3 -B scripts/benchmark/normal_structural_stages.py validate --output /path/to/artifact/measurement --report /path/to/validated
python3 -B scripts/benchmark/normal_structural_stages.py validate-cold --output /path/to/artifact/cold --report /path/to/validated
python3 -B scripts/benchmark/normal_structural_review.py --measurement /path/to/artifact/measurement --cold-summary /path/to/validated/single-summary.json --output /path/to/rebuilt-report
python3 -B docs/benchmark/analysis/2026-11-12-five-stages/publication/physical-extractor.py /path/to/artifact/measurement /path/to/physical-counters.json
```

The generator produces the reproducible base. The human-authored `findings.*.md`,
`physical.*.md` and `position-notes.json` explain this particular run; they are
editorial inputs, not newly measured facts. To reproduce the published view,
copy those inputs, this `publication` directory, and the four rendered
`flow.*.svg` / `delivery.*.svg` exports into the rebuilt report, then run:

```sh
python3 -B /path/to/rebuilt-report/publication/publish.py --report /path/to/rebuilt-report
```

`publish.py` adds the dated conclusion, twelve run-specific notes and sequential
Mean charts without changing measurement inputs. It is idempotent. To render
again, provide an existing node_modules directory with the recorded Mermaid and
Playwright versions and use a new output directory:

```sh
REPORT_NODE_MODULES=/path/to/node_modules node /path/to/rebuilt-report/publication/render.cjs /path/to/rebuilt-report /path/to/new-render-output
```

Do not copy normalized overview/sequential exports back over their reproducible
source SVGs. Replacing the four Mermaid SVG exports is appropriate after render
checks and visual review pass. Independent checker scripts preserve their original
execution paths; canonical portable reproduction is through the commands above.

These are shared-host, same-JVM, three-replica observations with three repetitions.
They do not prove every Raft failure schedule, multi-host capacity, component-only
CPU/allocation shares, or a production performance SLA.
