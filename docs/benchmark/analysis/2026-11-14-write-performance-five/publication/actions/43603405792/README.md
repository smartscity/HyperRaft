# Pre-measurement execution failure

Run: https://github.com/smartscity/HyperRaft/actions/runs/43603405792

Measured source requested: `d4d004d69f5555c505c0d7cb066160413252e88d`.

Status: **FAIL before correctness or timed execution; Benchmark NOT RUN**.
The unauthenticated Gradle release-asset API request returned HTTP 403.
The optional artifact upload also failed because the repository storage quota was reached.
The required failure-log backup step succeeded.

Correction: authenticate the fixed official release-asset request with the job token,
passed over curl stdin; preserve the exact distribution SHA-256 check and wrapper.
Disable optional artifact upload for the next attempt; retain the mandatory
checksummed log archive. No production or measurement code changes.

Validation: workflow YAML, embedded Python AST, stdin-only authentication structure,
retained distribution hash check and git diff whitespace check PASS.
Remote download and all timed cases require a new actual Actions result.
