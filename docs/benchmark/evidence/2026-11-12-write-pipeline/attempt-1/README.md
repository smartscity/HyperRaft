# Attempt 1: correctness passed; timing did not start

[Actions 43056705184](https://github.com/smartscity/HyperRaft/actions/runs/43056705184)
qualified all 836 Java tests (zero failures; five intentional profile skips),
153 gates and both native probe profiles. The three 128-operation common-harness
business histories passed. The optional fine-path reducer then rejected a retry,
so every timed step was skipped. This is not a performance comparison.

Two current-HyperRaft retry probes covered indices 124-129 and 121-129. Replaying
all preserved raw traces with the corrected reducer retains every parent request.
First-ACK attempt details for requests 123-128 remain UNKNOWN; known subsets are
not substituted for a full-population mean. Later replica-verification retries
which cannot overlap any first-send wait do not invalidate that earlier interval.

Full JFR and original native fixtures remain in artifact 13872752507 (90-day
Actions retention) and the locally downloaded attempt. This directory preserves
the complete Java XML, gate certificate, failure log, source and compact raw
request evidence. No production code was changed by the reducer repair.
