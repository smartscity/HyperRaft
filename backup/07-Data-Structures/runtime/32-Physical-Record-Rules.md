# Physical Record Rules

Physical Segment layout, checksums, alignment, wire headers, queue word layout, and Snapshot file encoding belong to Codec/Storage design.

Every physical record must define producer/consumer or owner, exact fields, lifetime, buffer ownership, capacity/size, compatibility version where persisted, and stale-generation rules where handles are reused.

## Purpose and usage

Common ownership/generation/alignment/serialization constraints for internal handoff. **Domain:** `runtime`. **Module:** `hyperraft-runtime`. **Where used:** [`02-Write-Commit-Apply-Flow.md`](../../flows/02-Write-Commit-Apply-Flow.md). See the [domain index](00-README.md) for neighboring structures.
