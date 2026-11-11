# Local exploratory validation

The initial clean build executed 836 tests: 5 failures and 5 skips. It is FAIL,
not acceptance of the final source. Fixes were written while that build still
used earlier compiled classes; the closed-metadata regression therefore appears
in both integration and storage assertions. The other failures are a listener
bind collision and obsolete scheduling expectations. Full failing XML and build
log are retained. Targeted final-source reruns and a fresh Actions clean gate
are recorded separately; a targeted pass does not relabel the initial build.

Python: 146 tests PASS. Fixture/mock execution messages in its log are unit-test
output, not a measured workload. No local timed comparison is claimed.

Corrected-source targeted build: PASS, 78 tests, zero failures/errors/skips;
19 are Apply integration tests. Includes real native stage and single-write
probes and rebuilt distribution. See targeted-counts.json and targeted-build.log.
Fresh final-source full-suite acceptance is delegated to the gated Actions run.
