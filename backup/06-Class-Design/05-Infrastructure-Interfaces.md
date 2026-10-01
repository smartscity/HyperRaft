# Infrastructure Interfaces

## Infrastructure Interfaces

### Transport
Physical peer-message boundary with explicit backpressure.

### Storage
Physical persistence boundary for Log and Snapshot data.

Storage does not own Raft protocol decisions.

## Review Rule

This document defines class responsibility and collaboration only.

Every field, enum value, queue record, handle and persisted record is reviewed in `../07-Data-Structures/00-README.md`.
