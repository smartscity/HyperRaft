# Offline completion-boundary report — 2026-10-28

Reanalysis of the immutable 2026-10-27 Quick raw artifact (run 40511174314,
source `0a2d232`). No new workload was run. Coverage: 11,812/11,812 requests.
[Raw archive](../../evidence/2026-10-27-diagnostic/quick-raw.zip),
[hashes and derived values](completion-boundaries.json).

## Same-request completion boundaries

Only fully correlated requests are included. Observed server milestones are not separate client acknowledgements or intended-send latency. COMMIT_DURABLE follows log.commit; COMMITTED is a later, parallel Dispatcher callback.

| Boundary | Count | Mean ms | P50 ms | P95 ms | P99 ms | P99.9 ms | Max ms |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| Client scope start → Leader COMMIT_DURABLE observation | 11812 | 11.206762 | 10.437352 | 17.110555 | 26.456879 | 44.232486 | 82.221085 |
| Client scope start → Leader APPLY_EXECUTE end | 11812 | 12.382317 | 11.526594 | 19.051148 | 29.501439 | 52.687328 | 82.908277 |
| Client scope start → CLIENT_EXECUTE end | 11812 | 13.341053 | 12.471696 | 20.657033 | 31.761567 | 54.521474 | 83.692021 |


All durations start at the inner CLIENT_EXECUTE scope. They do not include
open-loop intended-send waiting or the outer Benchmark timer overhead.
COMMIT_DURABLE is recorded after the Leader log.commit returns; it is an observed
milestone, not a client commit acknowledgement. State may progress concurrently
before Dispatcher COMMITTED. The original stage graph and source artifact remain
unchanged. Nearest-rank quantiles are computed directly from request durations,
never by adding/subtracting independently ranked percentiles. The original outer
Benchmark percentiles use lower-bound histogram bins; these exact trace ranks
are not numerically interchangeable with that approximation, even for the same
requests. In particular, a slightly larger inner P50 is not a timing inversion.

The [16-stage measured path](../2026-10-27-diagnostic/diagnostic-path.svg)
retains mean/P99 for every segment and the same slowest request, separately
from these cumulative completion distributions.
