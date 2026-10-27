# Measured results

Current task: **timed Quick NOT_RUN (pending remote dispatch)**;
formal baseline **NOT_RUN**. See [remote acceptance](GITHUB-ACTIONS-ACCEPTANCE.md)
for the authoritative run ledger, including failures and artifact links.

| Evidence | Source | TPS | P50/P95/P99/P99.9 | Interpretation |
|---|---|---|---|---|
| Current ten-minute Quick | pending | N/A | N/A | NOT_RUN |
| Minimal 27-iteration matrix | local frozen candidate | N/A | N/A | NOT_RUN; outside current budget |
| Dedicated/distributed baseline | environment not supplied | N/A | N/A | NOT_RUN |

Historical [2026-10-25 paired smoke](../engineering/Benchmark-JRaft-Quick-Acceptance-2026-10-25.md)
is retained as historical evidence only. It used a dirty earlier snapshot, one
fixed-order repetition and a shared Mac; it cannot answer current-version capacity.
No current speedup, sustainable TPS or SLA is established.
