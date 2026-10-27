# Measured request diagnostics

Evidence: TIMED_DIAGNOSTIC. Coverage: **COMPLETE**; correlated 11812 / 11812 successes.

CLIENT_EXECUTE scope; benchmark timer begins slightly earlier and ends later

Follower and leader append overlap; force distributions and stage percentiles must not be added

| Stage | Count | Mean ms | P50 ms | P99 ms | Max ms |
|---|---:|---:|---:|---:|---:|
| Client admission + command encode | 11812 | 0.032096 | 0.010450 | 0.500771 | 4.624847 |
| RPC request encode | 11812 | 0.003095 | 0.001302 | 0.022112 | 1.110068 |
| Request offer / UDP / server polling | 11812 | 0.932008 | 0.714231 | 3.514731 | 13.003272 |
| Leader admission / dispatcher / batching | 11812 | 0.822851 | 0.250661 | 5.354682 | 68.259713 |
| Prepare replication | 11812 | 0.026360 | 0.009529 | 0.399531 | 3.500894 |
| Append worker queue | 11812 | 0.105251 | 0.048090 | 0.802517 | 4.106179 |
| Leader append + durable force | 11812 | 1.833797 | 1.608305 | 4.688188 | 68.204499 |
| After local durability: quorum / dispatcher | 11812 | 6.353154 | 6.007407 | 17.001121 | 75.631175 |
| Commit worker queue | 11812 | 0.061235 | 0.026720 | 0.585313 | 1.702331 |
| Commit persistence to State read (completion dispatch is parallel) | 11812 | 2.080885 | 1.903251 | 5.666375 | 13.999659 |
| State log read (includes monitor wait) | 11812 | 0.111204 | 0.014157 | 1.708422 | 10.811884 |
| Read to business apply | 11812 | 0.013728 | 0.004559 | 0.233189 | 2.289797 |
| Business apply + result encode | 11812 | 0.006653 | 0.000911 | 0.098886 | 1.838017 |
| Applied result to server response | 11812 | 0.210793 | 0.156925 | 1.098215 | 3.700832 |
| Response encode / UDP / client polling | 11812 | 0.720589 | 0.530836 | 3.008187 | 6.535157 |
| Client response handling / completion | 11812 | 0.027354 | 0.011562 | 0.407797 | 1.983300 |

Missing / ambiguous: `{}`

Old 849.582162 ms request: NOT_ATTRIBUTABLE from its original aggregate-only evidence.
A new request >=849 ms is not proof of the historical cause.

Slowest correlated request: ID 13651, node-1/group-1, index 13652, 83.692021 ms.

| Stage | This request ms |
|---|---:|
| Client admission + command encode | 0.012174 |
| RPC request encode | 0.001462 |
| Request offer / UDP / server polling | 0.679045 |
| Leader admission / dispatcher / batching | 0.203432 |
| Prepare replication | 0.038933 |
| Append worker queue | 0.039274 |
| Leader append + durable force | 4.734083 |
| After local durability: quorum / dispatcher | 75.631175 |
| Commit worker queue | 0.040866 |
| Commit persistence to State read (completion dispatch is parallel) | 1.335251 |
| State log read (includes monitor wait) | 0.183495 |
| Read to business apply | 0.007154 |
| Business apply + result encode | 0.001933 |
| Applied result to server response | 0.192623 |
| Response encode / UDP / client polling | 0.558500 |
| Client response handling / completion | 0.032621 |
