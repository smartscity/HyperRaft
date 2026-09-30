# Physical Record Rules

Physical Segment layout, checksums, alignment, wire headers, queue word layout, and Snapshot file encoding belong to Codec/Storage design.

Every physical record must define producer/consumer or owner, exact fields, lifetime, buffer ownership, capacity/size, compatibility version where persisted, and stale-generation rules where handles are reused.
