# Final common Benchmark harness: local verification

Status: **PASS for local component/native qualification**. Final clean full build,
all seven complete-runtime compatibility cohorts, timed Benchmark and Actions
results remain **NOT RUN** here. These are correctness records, not performance
scores or proof that parity/2× has been met.

- Java 21; `:hyperraft-benchmark:test`, `:hyperraft-benchmark:normalStageTest`,
  `:hyperraft-benchmark:singleWriteTest`, `:hyperraft-benchmark:installDist` passed
  in 10m17s using the explicit frozen test-only init configuration.
- Ordinary task: 106 records, 98 executed and eight native/parameterized
  placeholders skipped. Dedicated native task: 9/9 executed; single-write task:
  7/7 executed. Total 114 passing executions, 103 distinct passed XML case names;
  duplicates across tasks are not extra unique tests. No failures or errors.
- Real native publication: four received byte-identical messages, two committed
  claims and two positive offers; raw JFR retained with its digest.
- Effective window: final H native2 and J native1 both saturate at two data
  requests per peer, refuse a third eligible batch in the original predicate,
  and complete 128 real results with all replica states agreeing after ACK release.
  One setup request is outside this fixed-work correctness cohort. This is final
  LEGACY evidence, not seven separate held-ACK measurements or an SBE/body-limit test.
- Latest actual H/J W2 diagnostic cohorts each close all 128 request paths.
  H actual publication, delivery barriers and seven retirement operations pass.
  The new multi-flight reducer preserves concurrent/unknown observations rather
  than inventing a single prior-flight cause.
- Cold first-write trace and atomic parent closure pass for both engines; the
  actual H `PendingWrites.finish` event has the final boolean (`Z`) descriptor.
- The first cold reducer invocation used the historical W1 default and failed;
  its log is retained. Explicit W2 validation of the same raw files passed. The
  new workflow selects W2 explicitly and historical defaults remain unchanged.
- The 257 MiB synthetic evidence transport round trip passes END/SHA and restored
  file verification. This is local transport proof; actual Actions download and
  independent raw-data qualification are still required.

See [summary](summary.json), [file digests](manifest.json), [actual Gradle log](gradle.log),
[init configuration](init-identity.json), [W2 real reduction](real-w2-reduction.log),
[cold closure](cold-fixture-validation-w2.log), [atomic descriptor](atomic-retirement-validation.log),
and [transport proof](archive-preflight-v3.json). Full Python/static verification
is recorded separately in ../python-final-20261114/.

Only the common Benchmark harness, test/probe configuration, reducers, reports and
workflow change after production checkpoint `6250c5545ee04ca9fbf02440cd4e68b22abe5e2e`.
The local records deliberately retain their actual dirty-source identity; they
are not presented as clean measured-run qualification. Production defaults and
all commit/Apply/term/persistent contracts remain unchanged.
