# Five-change validation continuation — 2026-11-04

The user requested completing Benchmark verification. The October 31 failed
build and its original evidence remain preserved.

The isolation fixture now checks the expected leader of every group immediately
before fault injection, and includes replica role/term/progress diagnostics for
both that boundary and the final unaffected-group leader assertions. The same
complete scenario executes five times with fresh storage. No production behavior,
election timing, success boundary or existing assertion was weakened. This reuses
the existing test facade and diagnostics; no new domain state or pattern is needed.

Targeted execution passed all five scenarios in one mapped JUnit method (40s).
This does not establish the cause or resolution of the previous intermittent
failure. A full Java 21 clean build, explicit probes and installation build are
running; final acceptance remains PENDING.

GitHub plugin discovery reports installed/enabled. Its repository-read tool still
fails at the connector transport. User-facing account reconnection instructions
were supplied; no credential was requested in chat. Remote status NOT_VERIFIED;
Benchmark NOT_RUN.

The full-suite diagnostic reproduced the failure at the new **before fault
injection** assertion (line 218 in the preserved diagnostic source). Thus this
reproduction violates the initial leader premise before Group A isolation. It
does not demonstrate isolation-induced leadership change. The specific fixture
now waits for all replicas to acknowledge the preferred leader's current-term
committed prefix before removing startup vote routing. The pre-injection and
post-injection assertions remain. Validation of this correction is pending.

The diagnostic full build was deliberately cancelled after reproducing the
pre-injection failure (exit 130); it is not a completed full-suite result. The
corrected readiness fixture passed five fresh scenarios in 35 seconds. The
final full-module incremental build and explicit probes are now running after
this correction; cached modules came from this turn's clean-start attempt.

Final local outcome: PASS in 21m39s. Standard JUnit: 759 cases, zero failures
or errors, four skipped; integration: 198/198 passed. Six explicit probes
separately passed. All 153 gate mappings passed (131 active, 22 architecture).
Both engines' 128-request fixtures passed full stage/probe validation. The 79
Python analysis tests passed. See verification.json and local-verification.tar.gz.

GitHub CLI 2.103.3 was downloaded from the official release, verified against
the official SHA-256 and authenticated by the user. Private repository and
Actions reads now succeed. No timed result exists at this checkpoint.

## Final measurement outcome

[Actions 41851409581](https://github.com/smartscity/HyperRaft/actions/runs/41851409581):
PASS, 99/99 samples, full remote correctness and independent raw validation.
Local download digest and raw revalidation also pass. Original generated files
were reproduced byte for byte before adding the final reports' explicit
interpretation section. See [verification](remote/verification.json),
[run metadata](remote/run.json), [receipt](remote/receipt.json) and
[raw-file manifest](remote/manifest.json). The original October 31 report and
failed verification evidence remain unchanged.

The full verified ZIP is retained locally under
`benchmark-results/five-changes-41851409581/verified.zip`; extracted raw data is
in its sibling `raw/` directory. These ignored raw files are not Git artifacts.
GitHub retains the `normal-write-five-1` artifact for the configured 90 days.
Final reports are [Chinese](../../analysis/2026-11-04-five-changes/final-report.zh-CN.md)
and [English](../../analysis/2026-11-04-five-changes/final-report.en.md).

Reproduce the automatic report from the extracted artifact:

```sh
python3 -B scripts/benchmark/normal_five_changes.py validate --output benchmark-results/five-changes-41851409581/raw/measurement
python3 -B scripts/benchmark/normal_five_report.py --input benchmark-results/five-changes-41851409581/raw/measurement --output /tmp/five-reproduced-report
```

Run these commands from the repository root. They regenerate the numerical
report, not the final Markdown's explicitly identified editorial interpretation.
Performance outcomes are mixed; see the five-change assessment rather than
reading experiment validation PASS as proof that every optimization wins.
