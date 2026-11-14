# Gate-failure archive transport qualification

This is **offline tool qualification**, not Benchmark evidence and not recovered
raw evidence from Actions run `43547256270`.

The CLI `mark-failure → emit --purpose GATE_FAILURE → restore` round trip used an
existing local 2026-11-13 JRaft preload fixture, including its 305,711-byte JFR,
JSONL export, export metadata and JSON reports. All eight archived files matched
their original SHA-256 values after restoration. No Java process, new native fixture or
timed Benchmark was run for this check.

The run ID `1`, source `aaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaaa` and failure
provenance in this tool fixture are deliberately synthetic. They do not identify
a real CI failure. The recovered type is `GATE_FAILURE`, Benchmark `NOT_RUN`; it
cannot substitute for a measured population or numerical acceptance.

- [Validation](validation.json) binds the archive tool source, original JFR and
  metadata receipt hashes, and records the 26 passing archive tests.
- [Transport receipt](transport-restore.json) contains the exact file inventory,
  hashes, bounded framing header and restored failure status.

Only these small metadata records are published here. The JFR, exports, source
files and framed log remain in the temporary directory recorded in validation.
