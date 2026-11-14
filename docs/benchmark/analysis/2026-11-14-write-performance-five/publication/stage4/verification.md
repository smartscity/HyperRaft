# Stage 4 final verification

**PASS: 580 unique tests; zero failures, errors or skips. Benchmark NOT RUN.**

| Final set | Tests | Evidence |
|---|---:|---|
| Runtime | 256 | final-xml/hyperraft-runtime |
| Server | 32 | final-xml/hyperraft-server |
| Real integration | 203 | final-xml/hyperraft-integration-test |
| Transport + Aeron | 89 | transport/final-xml, unchanged bytecode after component run |

The combined Runtime/Server/integration command passed in 18m21s (491 tests).
Repeated earlier component results are not added to these counts. All four
ArchitectureBoundaryTest cases passed. Complete clean-build and catalogue gates
remain separate; this command compiles its dependency graph but is not `clean`.

```text
JAVA_HOME=/Users/liyunlong/.sdkman/candidates/java/21.0.12+1.1-tem ./gradlew :hyperraft-runtime:test :hyperraft-server:test :hyperraft-integration-test:test --no-daemon
```

Independent source/ownership review and the root combined review passed after
the documented lifecycle and Snapshot eligibility corrections. Native transport,
actual account results, term/leadership changes, snapshots, membership, control
process recovery, multi-Group fairness and resource retirement are exercised by
the real integration suite. This is not a proof of every possible protocol execution.

Original failures and intermediate checks remain under runtime/, server/ and
transport/. The two integration progress snapshots show advancement from a
Control HTTP scenario to a later typed-write fairness test; they are diagnostic
evidence, not additional tests. No new timing run or performance target acceptance
is claimed here. Final common-harness/native and Actions comparisons are pending.
