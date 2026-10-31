# Phase F local correctness evidence

This is **correctness evidence, not a timed performance comparison**. The final
measurement is explicitly assigned to GitHub Actions. See [verification.json](verification.json)
for source and binary SHA256 identities and exact test counts.

- The full benchmark adapter suite passed 72 tests with 3 opt-in skips before the
  final entrypoint/export additions. Its XML/log archive is retained separately.
- Final affected account/matrix checks: 21 tests, zero failures/errors/skips.
- Final explicit native probes: 4 tests, zero failures/errors/skips; ordinary
  HyperRaft and JRaft timelines each correlate all 128 requests.
- Python: 75 tests passed. Both native matrix exports and the read fixture were
  independently reduced: exact histories and result rows; 128 cold segment calls,
  then zero segment calls across 8,192 identical cached reads.
- Final incremental benchmark build/installDist passed in 2m42s. A new whole-repo
  clean build was NOT_RUN in Phase F. Production main sources match retained
  5e10100 exactly; its earlier full runtime/storage/fault proof remains separately
  identified, rather than relabelled as a new run.

The initial extraction changed zero-timeout precomputed admission from a failed
Future to a thrown exception. The existing regression caught it; the original
contract was restored. That failed run is retained in its own archive. No timing
was taken from either failed or passing local correctness fixtures.

Archives include native fixtures, exact XML and logs. Local fixture environment
metadata correctly says the checkout is dirty; it is never accepted by the clean
source gate of the timed matrix. Historical and final suite counts overlap and
must not be added as unique tests.

A `jcmd Thread.print` inspection during the non-timed full suite generated native
thread-pool diagnostic dumps. They are retained in `correctness-native-dumps.tar.gz`,
not in the benchmark source directory. They cannot be used for performance timing.
The final entrypoint/probe run was not inspected through attach; timed Actions
samples still require an empty native-dump directory.
