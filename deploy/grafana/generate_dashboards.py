#!/usr/bin/env python3
"""Generate the checked-in Grafana dashboards from a small, reviewable specification."""

import json
from pathlib import Path


ROOT = Path(__file__).resolve().parent
OUT = ROOT / "dashboards"
DS = {"type": "prometheus", "uid": "${datasource}"}
NODE = '{cluster_id=~"$cluster",node_id=~"$node"}'
GROUP = '{cluster_id=~"$cluster",node_id=~"$node",group_id=~"$group"}'


def rate(metric, selector=NODE):
    return f"sum by (node_id) (rate({metric}{selector}[$__rate_interval]))"


def gauge(metric, selector=NODE, grouping="node_id"):
    return f"max by ({grouping}) ({metric}{selector})"


def p99(metric, selector=NODE):
    return ("histogram_quantile(0.99, sum by (node_id, le) "
            f"(rate({metric}_bucket{selector}[$__rate_interval])))")


def panel(title, expression, unit="short", legend="{{node_id}}", kind="timeseries"):
    return {"title": title, "type": kind, "unit": unit,
            "targets": [{"expr": expression, "legendFormat": legend}]}


def note(title, message):
    return {"title": title, "type": "text", "content": message}


SPECS = [
    ("overview", "HyperRaft Overview", ["Operations"], [
        panel("Group Health", gauge("hyperraft_group_health", GROUP, "node_id, group_id"),
              legend="{{node_id}} / {{group_id}}", kind="stat"),
        panel("Write Availability", 'hyperraft:write_availability:ratio_rate5m{cluster_id=~"$cluster",node_id=~"$node"}', "percentunit", kind="stat"),
        panel("Write Rate", rate("hyperraft_client_requests_total", '{cluster_id=~"$cluster",node_id=~"$node",operation="WRITE",result="SUCCESS"}'), "ops"),
        panel("Write P99", 'hyperraft:write_latency_seconds:p99_rate5m{cluster_id=~"$cluster",node_id=~"$node"}', "s"),
        panel("Leader Role", gauge("hyperraft_raft_role", GROUP, "node_id, group_id"), legend="{{node_id}} / {{group_id}}"),
        panel("Replication Lag", gauge("hyperraft_replication_max_lag_entries", GROUP, "node_id, group_id"), legend="{{node_id}} / {{group_id}}"),
        panel("Queue Pressure", gauge("hyperraft_runtime_queue_depth", NODE, "node_id, queue"), legend="{{node_id}} / {{queue}}"),
        panel("Storage Write P99", p99("hyperraft_storage_write_duration_seconds"), "s"),
    ]),
    ("consensus", "HyperRaft Consensus", ["Consensus"], [
        panel("Leader Role", gauge("hyperraft_raft_role", GROUP, "node_id, group_id"), legend="{{node_id}} / {{group_id}}", kind="stat"),
        panel("Election Rate", rate("hyperraft_raft_elections_total"), "ops"),
        panel("Vote Replies", 'sum by (node_id, result) (rate(hyperraft_raft_vote_requests_total{cluster_id=~"$cluster",node_id=~"$node"}[$__rate_interval]))', "ops", legend="{{node_id}} / {{result}}"),
        panel("Leader Changes", rate("hyperraft_raft_leader_changes_total"), "ops"),
        panel("Stepdown Rate", rate("hyperraft_raft_stepdowns_total"), "ops"),
        panel("Term", gauge("hyperraft_raft_term", GROUP, "node_id, group_id"), legend="{{node_id}} / {{group_id}}"),
        panel("Commit Index", gauge("hyperraft_raft_commit_index", GROUP, "node_id, group_id"), legend="{{node_id}} / {{group_id}}"),
    ]),
    ("replication", "HyperRaft Replication", ["Replication"], [
        panel("Max Lag", gauge("hyperraft_replication_max_lag_entries", GROUP, "node_id, group_id"), legend="{{node_id}} / {{group_id}}", kind="stat"),
        panel("Entries Rate", rate("hyperraft_replication_entries_total"), "ops"),
        panel("Bytes Rate", rate("hyperraft_replication_bytes_total"), "Bps"),
        panel("Backtrack Rate", rate("hyperraft_replication_backtracks_total"), "ops"),
        panel("Snapshot Fallback", rate("hyperraft_replication_snapshot_fallback_total"), "ops"),
        panel("Batch P99", p99("hyperraft_replication_batch_entries")),
        panel("Log Index", gauge("hyperraft_log_last_index", GROUP, "node_id, group_id"), legend="{{node_id}} / {{group_id}}"),
    ]),
    ("runtime-queues", "HyperRaft Runtime & Queues", ["Runtime"], [
        panel("Queue Depth", gauge("hyperraft_runtime_queue_depth", NODE, "node_id, queue"), legend="{{node_id}} / {{queue}}", kind="stat"),
        panel("Queue Capacity", gauge("hyperraft_runtime_queue_capacity", NODE, "node_id, queue"), legend="{{node_id}} / {{queue}}"),
        panel("Queue High Watermark", gauge("hyperraft_runtime_queue_high_watermark", NODE, "node_id, queue"), legend="{{node_id}} / {{queue}}"),
        panel("Queue Rejections", rate("hyperraft_runtime_queue_rejections_total"), "ops"),
        panel("Replica Cycle Max", gauge("hyperraft_runtime_agent_cycle_max_seconds"), "s"),
        panel("Slow Replica Cycles", rate("hyperraft_runtime_agent_cycle_threshold_exceeded_total"), "ops"),
        panel("Replica Agent Failures", rate("hyperraft_runtime_agent_failures_total"), "ops"),
        panel("ReadIndex Pending", gauge("hyperraft_read_index_pending")),
    ]),
    ("storage", "HyperRaft Storage", ["Storage"], [
        panel("Write P99", p99("hyperraft_storage_write_duration_seconds"), "s", kind="stat"),
        panel("Force P99", p99("hyperraft_storage_force_duration_seconds"), "s", kind="stat"),
        panel("Append Entries Rate", rate("hyperraft_storage_append_entries_total"), "ops"),
        panel("Append Bytes Rate", rate("hyperraft_storage_append_bytes_total"), "Bps"),
        panel("Physical Bytes Written", rate("hyperraft_storage_bytes_written_total"), "Bps"),
        panel("Force Rate", rate("hyperraft_storage_force_total"), "ops"),
        panel("Segment Rotations", rate("hyperraft_storage_rotation_total"), "ops"),
        panel("Truncate Rate", rate("hyperraft_storage_truncate_total"), "ops"),
        panel("Truncated Bytes", rate("hyperraft_storage_truncated_bytes_total"), "Bps"),
        panel("Append Batch P99", p99("hyperraft_storage_append_batch_size")),
    ]),
    ("state-read", "HyperRaft State & Reads", ["State", "ReadIndex"], [
        panel("Applied Index", gauge("hyperraft_state_applied_index", GROUP, "node_id, group_id"), legend="{{node_id}} / {{group_id}}", kind="stat"),
        panel("Read Availability", 'hyperraft:linearizable_read_availability:ratio_rate5m{cluster_id=~"$cluster",node_id=~"$node"}', "percentunit"),
        panel("Read P99", 'hyperraft:linearizable_read_latency_seconds:p99_rate5m{cluster_id=~"$cluster",node_id=~"$node"}', "s"),
        panel("Local Read Availability", 'hyperraft:local_read_availability:ratio_rate5m{cluster_id=~"$cluster",node_id=~"$node"}', "percentunit"),
        panel("Local Read P99", 'hyperraft:local_read_latency_seconds:p99_rate5m{cluster_id=~"$cluster",node_id=~"$node"}', "s"),
        panel("ReadIndex Quorum P99", p99("hyperraft_read_index_quorum_duration_seconds"), "s"),
        panel("ReadIndex Requests", rate("hyperraft_read_index_requests_total"), "ops"),
        panel("ReadIndex Failures", rate("hyperraft_read_index_failures_total"), "ops"),
        panel("State Query P99", p99("hyperraft_state_query_duration_seconds"), "s"),
        panel("Slow Queries", rate("hyperraft_state_slow_query_total"), "ops"),
        panel("Apply P99", p99("hyperraft_state_apply_duration_seconds"), "s"),
        panel("Slow Applies", rate("hyperraft_state_slow_apply_total"), "ops"),
    ]),
    ("snapshot-recovery", "HyperRaft Snapshot & Recovery", ["Snapshot", "Recovery"], [
        panel("Snapshot Boundary", gauge("hyperraft_snapshot_last_included_index", GROUP, "node_id, group_id"), legend="{{node_id}} / {{group_id}}", kind="stat"),
        panel("Snapshot Operations", rate("hyperraft_snapshot_operations_total"), "ops"),
        panel("Snapshot Duration P99", p99("hyperraft_snapshot_operation_duration_seconds"), "s"),
        panel("Last Capture Size", gauge("hyperraft_snapshot_last_capture_size_bytes"), "bytes"),
        panel("Recovery Operations", rate("hyperraft_recovery_operations_total"), "ops"),
        panel("Recovery Duration P99", p99("hyperraft_recovery_duration_seconds"), "s"),
        panel("Replay Entries Rate", rate("hyperraft_recovery_replayed_entries_total"), "ops"),
    ]),
    ("transport-aeron", "HyperRaft Transport & Aeron", ["Aeron", "Transport"], [
        panel("Peer Messages", 'sum by (node_id, direction, message_type) (rate(hyperraft_transport_messages_total{cluster_id=~"$cluster",node_id=~"$node"}[$__rate_interval]))', "ops", legend="{{node_id}} / {{direction}} / {{message_type}}"),
        panel("Peer Bytes", 'sum by (node_id, direction) (rate(hyperraft_transport_bytes_total{cluster_id=~"$cluster",node_id=~"$node"}[$__rate_interval]))', "Bps", legend="{{node_id}} / {{direction}}"),
        panel("Peer Backpressure", rate("hyperraft_transport_backpressure_total"), "ops"),
        panel("Disconnected Offers", rate("hyperraft_transport_not_connected_total"), "ops"),
        panel("Decode Failures", rate("hyperraft_transport_decode_failures_total"), "ops"),
        panel("Aeron Errors", rate("hyperraft_aeron_errors_total"), "ops", kind="stat"),
        panel("Bytes Sent", rate("hyperraft_aeron_bytes_sent_total"), "Bps"),
        panel("Bytes Received", rate("hyperraft_aeron_bytes_received_total"), "Bps"),
        panel("Retransmits", rate("hyperraft_aeron_retransmits_total"), "ops"),
        panel("Flow Control Limits", rate("hyperraft_aeron_flow_control_limits_total"), "ops"),
        panel("Receiver Proxy Failures", rate("hyperraft_aeron_receiver_proxy_fails_total"), "ops"),
        panel("Sender Proxy Failures", rate("hyperraft_aeron_sender_proxy_fails_total"), "ops"),
        panel("Mapped Bytes", gauge("hyperraft_aeron_mapped_bytes"), "bytes"),
    ]),
    ("sinks", "HyperRaft Sinks", ["Sinks"], [
        note("Sink Status", "Sink delivery is not active in this release. The metric catalog reserves typed sink identities, but there is no sink runtime to observe. Do not treat an empty chart as zero backlog."),
        panel("Applied Entries", rate("hyperraft_state_applied_entries_total"), "ops"),
        panel("Apply Failures", rate("hyperraft_state_apply_failures_total"), "ops"),
    ]),
    ("jvm-system", "HyperRaft JVM & System", ["JVM", "System"], [
        panel("Heap Used", 'sum by (node_id) (jvm_memory_used_bytes{cluster_id=~"$cluster",node_id=~"$node",area="heap"})', "bytes", kind="stat"),
        panel("Nonheap Used", 'sum by (node_id) (jvm_memory_used_bytes{cluster_id=~"$cluster",node_id=~"$node",area="nonheap"})', "bytes"),
        panel("Mean GC Pause", 'sum by (node_id) (rate(jvm_gc_pause_seconds_sum{cluster_id=~"$cluster",node_id=~"$node"}[$__rate_interval])) / clamp_min(sum by (node_id) (rate(jvm_gc_pause_seconds_count{cluster_id=~"$cluster",node_id=~"$node"}[$__rate_interval])), 1e-9)', "s"),
        panel("Live Threads", gauge("jvm_threads_live_threads")),
        panel("Process CPU", gauge("process_cpu_usage"), "percentunit"),
    ]),
]


def generate():
    OUT.mkdir(parents=True, exist_ok=True)
    for slug, title, tags, specification in SPECS:
        panels = []
        for index, item in enumerate(specification):
            panel_id = index + 1
            row, column = divmod(index, 2)
            base = {"id": panel_id, "title": item["title"], "type": item["type"],
                    "gridPos": {"h": 8, "w": 12, "x": column * 12, "y": row * 8},
                    "transparent": False}
            if item["type"] == "text":
                base["options"] = {"mode": "markdown", "content": item["content"]}
            else:
                base.update({"datasource": DS, "targets": [{"refId": "A", "datasource": DS,
                    "expr": item["targets"][0]["expr"],
                    "legendFormat": item["targets"][0]["legendFormat"]}],
                    "fieldConfig": {"defaults": {"unit": item["unit"]}, "overrides": []},
                    "options": {"legend": {"displayMode": "list", "placement": "bottom"},
                                "tooltip": {"mode": "multi"}}})
            panels.append(base)
        dashboard = {"uid": f"hyperraft-{slug}", "title": title,
                     "tags": ["HyperRaft", *tags], "schemaVersion": 39,
                     "timezone": "browser", "editable": True, "graphTooltip": 1,
                     "refresh": "30s", "time": {"from": "now-1h", "to": "now"},
                     "templating": {"list": [
                         {"name": "datasource", "type": "datasource", "label": "Prometheus",
                          "query": "prometheus", "refresh": 1, "hide": 0},
                         {"name": "cluster", "type": "query", "label": "Cluster",
                          "datasource": DS, "query": {"query": "label_values(hyperraft_group_health, cluster_id)", "refId": "Cluster"},
                          "refresh": 2, "includeAll": True, "allValue": ".*", "multi": True},
                         {"name": "node", "type": "query", "label": "Node",
                          "datasource": DS, "query": {"query": 'label_values(hyperraft_group_health{cluster_id=~"$cluster"}, node_id)', "refId": "Node"},
                          "refresh": 2, "includeAll": True, "allValue": ".*", "multi": True},
                         {"name": "group", "type": "query", "label": "Group",
                          "datasource": DS, "query": {"query": 'label_values(hyperraft_group_health{cluster_id=~"$cluster",node_id=~"$node"}, group_id)', "refId": "Group"},
                          "refresh": 2, "includeAll": True, "allValue": ".*", "multi": True},
                     ]}, "panels": panels, "annotations": {"list": []}, "links": [], "version": 1}
        (OUT / f"hyperraft-{slug}.json").write_text(json.dumps(dashboard, indent=2) + "\n")


if __name__ == "__main__":
    generate()
