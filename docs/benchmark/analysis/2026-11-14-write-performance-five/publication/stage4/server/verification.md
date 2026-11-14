# Stage 4 Server verification (before final Runtime integration)

This is source/build/correctness evidence, not a timing result.

- Initial sandbox attempt: NOT_RUN; Gradle cache lock was denied before compilation.
- First actual run: production/test compilation PASS; terminated after a captured stack proved the legacy compatibility test called blocking close before allowing its queued dispatcher task to exit. The fixture was corrected to close asynchronously and then run the accepted task. Actual exit proof was not weakened.
- Corrected full Server suite: 32 tests / 8 suites PASS, zero failures/errors/skips, BUILD SUCCESSFUL in 15 seconds.
- This run explicitly excluded Runtime compilation while the independent Snapshot timer review was being implemented. It used the already built Runtime binary from its 253-test pass. Final combined verification is still required and will be recorded separately.

Command:

```text
JAVA_HOME=/Users/liyunlong/.sdkman/candidates/java/21.0.12+1.1-tem ./gradlew :hyperraft-server:test -x :hyperraft-runtime:compileJava --no-daemon
```

The 18 new tests cover driven task selection, bounded duties, actual poll exit before native release, queued-task entry exclusion, self-close, unexpected duty/legacy dispatcher exit, startup/executor failure, public Server concurrent/reentrant close and entered hosting retirement. The empty-roster lifecycle fixture isolates ownership ordering; it does not stand in for three-replica write/term/durability integration.

No new timed Benchmark has run.
