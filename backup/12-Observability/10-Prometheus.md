# Prometheus Export
Prometheus is an adapter over the internal registry.

Requirements: stable names/types, non-blocking scrape relative to Agents, safe snapshots rather than mutable-object traversal, bounded labels, optional Group-level aggregation/disablement, and histogram export suitable for p50/p95/p99.

Prometheus libraries do not enter Raft Core.
