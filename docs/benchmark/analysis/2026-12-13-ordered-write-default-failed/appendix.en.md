# Appendix · First attempt with default scheduling

**Invalid attempt, excluded from comparisons.** The runner stopped on case 3 after an account history assertion on 2026-12-13 in Singapore. All 1,024 requests reported success. Complete history verification across replicas remains unconfirmed.

[中文](appendix.zh-CN.md) · [Plan and JARs](evidence/run.json) · [Raw records](evidence/raw.zip) · [Independent checks](evidence/validation.json)

HEAD was `fd9fd88` with uncommitted changes. The 778 production, build and harness files have SHA-256 `d33c02e703baad2b4e8b32eb823457e36f68b2b5d007b0cb6398d932d08adf81`. This attempt predates the verifier fix. The JVM omitted `hyperraft.experimental.orderedWrites`, leaving the experiment disabled. Three replicas, one group, 64 requests in flight, 29-byte payloads and empty history. A separate 512-request warmup preceded 1,024 requests on a fresh cluster. Batches allowed 32 entries and the effective configuration allowed two outstanding data RPCs per peer.

| Case | Variant | Status | Writes/s | Mean ms | P99 ms | P99.9 ms |
|---|---:|---:|---:|---:|---:|---:|
| 01-before | Baseline | PASS | 161.778 | 390.777 | 811.656 | 811.820 |
| 02-jraft | JRaft 1.4.1 | PASS | 443.593 | 142.812 | 202.319 | 202.367 |
| 03-after | Default | INVALID | N/A | N/A | N/A | N/A |
| 04–08 | Remaining cases | NOT RUN | N/A | N/A | N/A | N/A |

Stage diagnostics were NOT RUN. Means, tails and gaps for positions 1–12 are N/A. The two completed controls remain for audit only and are excluded from later runs.

## Failure and evidence limits

[NormalMatrixCase](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/NormalMatrixCase.java) completed warmup checks and timed request checks. After the initial replica check returned, `verifyHistory` in [MatrixAccountFleet](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/MatrixAccountFleet.java) raised `matrix history mismatch` at line 65 in the measured version. The commit delta check had yet to run. The exception omitted the failing replica and field. These values come from `03-after` in `physicalAfter`, collected before final verification.

| Node | Role | Last index | Commit index | Sampled applied index | Applied business entries |
|---|---:|---:|---:|---:|---:|
| node-1 | Follower | 1025 | 961 | 961 | 960 |
| node-2 | Follower | 1025 | 961 | 961 | 960 |
| node-3 | Leader | 1025 | 1025 | 993 | 1024 |

Counters and gauges update on different paths and nodes are scraped in sequence. The applied index and business count may reflect different refresh times. The samples cannot reconstruct the state at assertion time or establish data loss.

**A verifier race is confirmed. The exact trigger in this run remains UNKNOWN.** The old loop reread the first replica on each comparison. Two followers could agree at revision 960. The first follower could then reach 1,024 just before the leader comparison. Both comparisons could pass with the second follower still behind, leaving the next history check to catch a mismatch. This is a possible sequence. Individual snapshot reads were untraced.

The revised [HyperRaft verifier](../../../../hyperraft-benchmark/src/main/java/io/hyperraft/benchmark/HyperRaftMatrixFleet.java) pins one immutable leader snapshot per pass and keeps the timeout and full history checks. The [regression test](../../../../hyperraft-benchmark/src/test/java/io/hyperraft/benchmark/NormalMatrixTest.java) advances the first follower while reaching the third node and requires rejection while another follower is still behind.

## Records

Overlay the [source changes](evidence/trial-sources.zip) on `fd9fd88` with CRLF for `gradlew.bat` to recover the measured inputs. The raw archive preserves environments, matrices and logs for all three started cases plus the runner log. Local home and JDK paths use placeholders. Temporary databases are excluded. [Runner](evidence/runner.py.txt) · [Checksums](evidence/SHA256SUMS)
