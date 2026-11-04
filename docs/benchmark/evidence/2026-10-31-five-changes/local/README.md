# Local five-change verification evidence

This directory records correctness evidence, not new timed performance results.
The prior performance report remains unchanged.

- `verification.json`: exact source head, command, per-module JUnit counts,
  unresolved failures and archive SHA-256.
- `verification-evidence.tar.gz`: final available JUnit XML, command logs and
  separately archived prior failed/diagnostic attempts.
- `gate-results.md`: inventory mapping against the final full-build XML; failures
  remain failures even if a narrower later check passes.

The first attempt ran `clean build` and failed. Later corrective builds were
incremental. A passing task marked UP-TO-DATE reuses its still-valid Gradle test
output; it is not a fresh execution of that task. The explicit diagnostic task
is reported separately from the normal test task.

The independent phase counts were collected at their respective commits. Those
original XML files were subsequently replaced by the clean build; the retained
phase console logs and engineering ledger do not claim to be the original XML.
The full-suite and diagnosis attempts have their own archived XML.

No GitHub Actions result has been retrieved. The GitHub connector transport and
HTTPS authentication remain unavailable; SSH access alone does not prove a
workflow started or passed. No automatic timing retry is allowed.
