# Write-path code validation evidence

Status: **PASS** for the final clean build, correctness tests and packaging;
timed final-code Benchmark execution belongs to the user and is **NOT RUN** here.

- [validation.json](validation.json): **655/655 Java tests PASS**, including
  **185/185 integration tests**; zero failures/errors/skips. All results come from
  one final clean build (21 m 18 s, all 98 tasks executed). Python tests: 22/22 PASS.
- [source.json](source.json): base commit and SHA-256 fingerprints for the changed
  checkout's source/build/benchmark tooling inputs. Documentation/evidence are
  excluded to avoid a self-referential digest. A source hash does not certify
  unexecuted performance behavior.
- [package.json](package.json): hashes of all 58 installed launcher/library files,
  tied to the source fingerprint; packaging is not a timed execution result.
- [test-evidence.zip](test-evidence.zip): `verified-clean-build/` contains the final
  XML, build/Python logs, logging-only init script, source inputs and host/thread
  observations. `focused-diagnosis/` contains the preceding three-method PASS.
  Historical failed runs and `previous-handoff/` metadata retain the earlier
  652/655 outcome, with no failures removed from history.
- [gate-results.md](gate-results.md): **153/153 inventory gates PASS**:
  ACTIVE 131/131, ARCHITECTURE 22/22, MISSING_TEST 0.
  The inventory is not a completeness proof for every new failure scenario.

The final build includes the account-report correction and integration diagnostics.
The three former failures pass both the diagnostic rerun and the complete suite.
No test deadline, quorum requirement, persistence guarantee or success assertion
was relaxed. Host contention plausibly contributed to the old failures; the old
generic TLS error cannot establish its exact cause. See the implementation record
for this distinction. The timed account command is left for user execution.
See [implementation status](../../../engineering/Write-Batching-Implementation-2026-10-25.md)
and [run commands](../../../../hyperraft-benchmark/WRITE-PATH-RUNBOOK.md).
