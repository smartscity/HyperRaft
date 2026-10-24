"""Independently reconcile process identities, replica counters and cleanup artifacts."""
from __future__ import annotations

import json
from pathlib import Path

from plan import read_json


def process_metrics(journal):
    phases = [json.loads(line) for line in journal.read_text().splitlines()]
    before = next(p for p in phases if p["phase"] == "before-measure")
    after = next(p for p in phases if p["phase"] == "after-measure")
    metrics = []
    for start, end in zip(before["servers"], after["servers"]):
        if (start["node"], start["pid"], start["runId"]) != (end["node"], end["pid"], end["runId"]):
            raise ValueError("server identity changed between measurement boundaries")
        elapsed = (int(end["process.monotonicNanos"]) - int(start["process.monotonicNanos"])) / 1e9
        if elapsed <= 0:
            raise ValueError("non-positive process observation interval")
        row = {"node": start["node"], "pid": int(start["pid"]), "elapsedSeconds": elapsed,
               "scope": "server-jvm;phase-boundaries;not-synchronized-across-hosts"}
        for output, key in (("gcCount", "gcCount"), ("gcMillis", "gcMillis"), ("allocatedBytes", "allocatedBytes")):
            a, b = int(start["process." + key]), int(end["process." + key])
            row[output] = b - a if 0 <= a <= b else "UNKNOWN"
        a, b = int(start["process.cpuNanos"]), int(end["process.cpuNanos"])
        row["cpuCorePercent"] = (b - a) / (elapsed * 1e9) * 100 if 0 <= a <= b else "UNKNOWN"
        row["allocationBytesPerSecond"] = row["allocatedBytes"] / elapsed if isinstance(row["allocatedBytes"], int) else "UNKNOWN"
        row["heapEndBytes"] = int(end["process.heapBytes"])
        row["threadsEnd"] = int(end["process.threads"])
        row["openFilesEnd"] = int(end["process.openFiles"])
        metrics.append(row)
    return {"schemaVersion": 1, "servers": metrics}


def validate_process_evidence(attempt, case, result, provenance=None):
    """A Java PASS alone cannot validate a distributed receipt."""
    attempt = Path(attempt)
    deployment = read_json(attempt / "deployment.json")
    p = case["properties"]
    expected_roles = {"client"} | {f"server-{i}" for i in range(1, p["nodes"] + 1)}
    processes = attempt / "processes"
    if {x.name for x in processes.iterdir() if x.is_dir()} != expected_roles:
        raise ValueError("missing or unexpected process evidence")
    journals = list((processes / "client/report").glob("*/observations.jsonl"))
    if len(journals) != 1:
        raise ValueError("missing process observation journal")
    phases = [json.loads(line) for line in journals[0].read_text().splitlines()]
    if [x["phase"] for x in phases] != ["verified", "before-measure", "after-measure", "verified"]:
        raise ValueError("missing or unordered measurement checkpoints")
    before, final = phases[1], phases[-1]
    expected_nodes = {f"node-{i}" for i in range(1, p["nodes"] + 1)}
    for phase in phases:
        if len(phase["servers"]) != p["nodes"] or {x["node"] for x in phase["servers"]} != expected_nodes:
            raise ValueError("incomplete checkpoint replicas")
    before_nodes = {x["node"]: x for x in before["servers"]}
    final_nodes = {x["node"]: x for x in final["servers"]}
    after_nodes = {x["node"]: x for x in phases[2]["servers"]}
    for group in result["groupSuccesses"]:
        if len({x[group + ".counter"] for x in before_nodes.values()}) != 1:
            raise ValueError("replicas disagreed before measurement")
        for snapshots in (before_nodes, after_nodes):
            if sum(x[group + ".role"] == "LEADER" for x in snapshots.values()) != 1:
                raise ValueError("no unique leader at measurement boundary")
        for node, start in before_nodes.items():
            end = after_nodes[node]
            for field in ("term", "electionRound", "role"):
                if start[group + "." + field] != end[group + "." + field]:
                    raise ValueError("leadership changed during measurement")
    identities = set()
    for role in sorted(expected_roles):
        directory = processes / role
        launch = read_json(directory / "launch.json")
        if launch.get("transport") == "ssh" and (provenance is None
                or launch.get("build") != provenance["build"] or launch.get("source") != provenance["source"]):
            raise ValueError("remote binary/source provenance mismatch")
        identity = (launch.get("host", "localhost"), launch["pid"])
        if launch["runId"] != deployment["runId"] or identity in identities or launch["pid"] <= 0:
            raise ValueError("duplicate or mismatched process identity")
        identities.add(identity)
        cleanup = read_json(directory / "cleanup.json")
        if cleanup.get("exitCode") != 0 or cleanup.get("forced") or not cleanup.get("processReaped") or not cleanup.get("dataRemoved"):
            raise ValueError("incomplete graceful process cleanup")
        if role == "client":
            continue
        index = int(role.split("-")[1])
        node = f"node-{index}"
        ready, stopped = read_json(directory / "ready.json"), read_json(directory / "stopped.json")
        readiness = read_json(directory / "readiness.json")
        if readiness != {"runId": deployment["runId"], "pid": launch["pid"],
                         "unauthenticatedStatus": 403, "authenticatedStatus": 200}:
            raise ValueError("missing authenticated readiness evidence")
        for value in (ready, stopped):
            if value["pid"] != launch["pid"] or value["runId"] != deployment["runId"]:
                raise ValueError("lifecycle identity mismatch")
        if ready["node"] != node or ready["udpEndpoint"] != {
                "host": deployment[f"node.{index}.host"], "port": deployment[f"node.{index}.port"]}:
            raise ValueError("ready UDP endpoint differs from deployment")
        metadata = read_json(directory / "metadata.json")
        if metadata.get("resourceMetricsScope") != "server-jvm" or metadata.get("processId") != launch["pid"]:
            raise ValueError("server environment identity mismatch")
        samples = read_json(directory / "final-replicas.json")
        expected_groups = {f"group-{i}" for i in range(1, p["groups"] + 1)}
        if len(samples) != p["groups"] or {x["group"]["value"] for x in samples} != expected_groups:
            raise ValueError("missing final replica counters")
        for phase in phases:
            snapshot = next(x for x in phase["servers"] if x["node"] == node)
            if int(snapshot["pid"]) != launch["pid"] or snapshot["runId"] != deployment["runId"]:
                raise ValueError("checkpoint process identity mismatch")
            for group in expected_groups:
                if snapshot[group + ".running"] != "true" or snapshot[group + ".failure"]:
                    raise ValueError("unhealthy checkpoint replica")
        for sample in samples:
            group = sample["group"]["value"]
            expected = int(before_nodes[node][group + ".counter"]) + result["groupSuccesses"][group]
            observed = int(final_nodes[node][group + ".counter"])
            if sample["node"]["value"] != node or sample["counter"] != expected or observed != expected:
                raise ValueError("independent counter reconciliation failed")
            if not sample["running"] or sample["failure"] is not None:
                raise ValueError("final replica is failed")
    for group in result["groupSuccesses"]:
        if len({x[group + ".counter"] for x in final_nodes.values()}) != 1:
            raise ValueError("replicas disagree on final business state")
    return process_metrics(journals[0])
