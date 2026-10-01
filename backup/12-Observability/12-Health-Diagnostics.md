# Health and Diagnostics
Metrics answer “what”; diagnostics answer “why”.

Read-only diagnostic snapshots should include:
- Node/Group/Replica role, term, Configuration;
- first/last/durable/commit/applied indices;
- per-peer nextIndex/matchIndex/lag;
- Agent state and bounded queue depth/capacity;
- Storage Segment/fsync state;
- Snapshot/recovery anchor and replay range;
- Sink Cursor/lag/replay state;
- NodeDiscovery resolved Endpoint view;
- relevant transport/Aeron state.

HyperRaft should support an explicit diagnostic snapshot/export operation analogous in purpose to JRaft node-describe/metrics/thread-pool dumps, without requiring signals as the only interface.

Health is derived from explicit facts, not a single opaque boolean. Destructive recovery actions are outside diagnostics.
