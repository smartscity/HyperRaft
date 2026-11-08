# Failed correctness prerequisite, retained intact

[Actions run 42486524431](https://github.com/smartscity/HyperRaft/actions/runs/42486524431)
tested source `e849b16d3491a14eac356d12046f347863930319`. All 805 registered
Java cases finished: 798 passed, 2 failed, 5 conditional native placeholders
skipped. The 136 Python tests passed. Measurement and reduction were skipped:
Benchmark **NOT RUN**, not a performance regression result.

* `AccountFourWayTest` assumed that 256 submissions remain outstanding until
  the caller polls. Active completion can return credits during submission, so
  unconditional rejection of request 257 is no longer a valid assertion. The
  corrected general assertion permits reuse only after a predecessor completes.
  A separate native test holds result encoding, verifies 256 unresolved futures
  and rejection of request 257, then releases encoding and verifies completion
  and admission-credit reuse without polling. No capacity limit was changed.
* `RebalancePlanExecutionAeronTest` stopped during transfer preparation, with
  `PAUSED / NEEDS_RECONCILIATION`, child `REJECTED / PRECONDITION_CHANGED`, and
  `NOT_SENT`. It did not reach its final business-data assertion. The record
  does not identify which preparation observation changed; exclusive cause is
  UNKNOWN. This test and the production control protocol remain unchanged.
  The immediate isolated local rerun passed. That does not erase the hosted
  failure or prove it cannot recur; the next full gate must pass independently.

The targeted local correction check passed all 9 Benchmark cases plus the
unchanged Rebalance case, zero failures/skips. Source changes are test-only;
notification production code and timed harness remain byte-identical to e849b16.
The new dispatch runs a fresh full gate, then an entirely new 24-case matrix.
There are no timed samples from this failed run to reuse.

`verification.json` records artifact identity, size and verified SHA-256. The
original ZIP was independently downloaded and verified before extraction.
`job.log` and the two failed JUnit suites are preserved here; all test XML and
native fixtures remain in artifact 13619794713 (90-day retention).
