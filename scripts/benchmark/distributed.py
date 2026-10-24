"""Schedule the existing Runner against independent JVMs and retain normal receipts."""
from __future__ import annotations

import fcntl
import hashlib
import os
import secrets
import socket
import subprocess
import time
import uuid
from pathlib import Path

from build_stamp import verify as verify_build
from execution import now, preflight, source_snapshot, verify_run_provenance
from plan import read_json, selected_cases, write_json
from process_lifecycle import LocalProcess, interruption_guard
from process_evidence import validate_process_evidence
from deployment import inventory as read_inventory, package
from ssh_process import SshProcess
from reporting import result_problems
from host_telemetry import HostTelemetry


def local_endpoints(count):
    """Reserve distinct local TCP/UDP ports together until the topology is built."""
    sockets, values = [], []
    try:
        for _ in range(count):
            while True:
                udp = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
                udp.bind(("127.0.0.1", 0))
                port = udp.getsockname()[1]
                tcp = socket.socket()
                try:
                    tcp.bind(("127.0.0.1", port))
                except OSError:
                    udp.close()
                    tcp.close()
                    continue
                sockets.extend((udp, tcp))
                values.append(port)
                break
        return values
    finally:
        for connection in sockets:
            connection.close()


def deployment_for(case, run_id, inventory=None):
    p = case["properties"]
    ports = local_endpoints(p["nodes"] * 2 + 1) if inventory is None else None
    values = {"runId": run_id, "token": secrets.token_hex(32), "nodes": p["nodes"],
              "groups": p["groups"], "stripes": p["stripes"], "lifetimeSeconds": case["timeoutSeconds"] + 60,
              "client.host": inventory["client"]["host"] if inventory else "127.0.0.1",
              "client.port": inventory["client"]["replyPort"] if inventory else ports[-1]}
    if inventory and len(inventory["servers"]) < p["nodes"]:
        raise ValueError("inventory has fewer servers than the case")
    for index in range(1, p["nodes"] + 1):
        server = inventory["servers"][index - 1] if inventory else None
        values |= {f"node.{index}.host": server["host"] if server else "127.0.0.1",
                   f"node.{index}.port": server["port"] if server else ports[(index - 1) * 2],
                   f"node.{index}.controlPort": server["controlPort"] if server else ports[(index - 1) * 2 + 1]}
    return values


def wait_until(predicate, processes, deadline, label, observer=None):
    while time.monotonic() < deadline:
        if observer:
            observer.sample(label)
        if any(process.poll() is not None for process in processes):
            raise ValueError(f"a server exited during {label}")
        if predicate():
            return
        time.sleep(0.1)
    raise TimeoutError(f"deadline exceeded during {label}")


def run_case(case, attempt, executable, data_root, inventory=None, bundle=None, provenance=None,
             host_telemetry=False):
    run_id = uuid.uuid4().hex
    deployment = deployment_for(case, run_id, inventory)
    write_json(attempt / "deployment.json", {k: v for k, v in deployment.items() if k != "token"})
    if inventory:
        write_json(attempt / "inventory.json", inventory)
    processes = []
    observer = HostTelemetry(attempt) if host_telemetry else None
    deadline = time.monotonic() + case["timeoutSeconds"]
    error = None
    code = None
    def create(role, index, properties=None):
        root = data_root / run_id / role
        configuration = dict(deployment, nodeIndex=index)
        if inventory:
            host = inventory["servers"][index - 1] if index else inventory["client"]
            return SshProcess(root, host, configuration, bundle, provenance, properties)
        return LocalProcess(root, executable, configuration, properties)
    try:
        for index in range(1, case["properties"]["nodes"] + 1):
            if time.monotonic() >= deadline:
                raise TimeoutError("deployment exceeded case deadline")
            process = create(f"server-{index}", index)
            processes.append(process)
            process.start()
        wait_until(lambda: all(process.ready() for process in processes), processes,
                   min(deadline, time.monotonic() + 180), "server startup", observer)
        client = create("client", 0, case["properties"])
        servers = list(processes)
        processes.append(client)
        client.start()
        wait_until(lambda: client.poll() is not None, servers, deadline, "client lifecycle", observer)
        code = client.poll()
    except (ValueError, OSError, TimeoutError, subprocess.SubprocessError, KeyboardInterrupt) as failure:
        error = type(failure).__name__ + ": " + str(failure)
    finally:
        cleanup = []
        # Close all children even if an individual close/collection fails.
        for process in reversed(processes):
            try:
                state = process.close()
                destination = attempt / "processes" / process.root.name
                process.collect(destination)
                removed = process.remove()
                state = dict(state, dataRemoved=removed, role=process.root.name)
                write_json(destination / "cleanup.json", state)
                cleanup.append(state)
            except (OSError, ValueError, TimeoutError, subprocess.SubprocessError) as failure:
                cleanup.append({"role": process.root.name, "error": str(failure), "processReaped": False})
            finally:
                if isinstance(process, SshProcess):
                    process.disconnect()
        run_root = data_root / run_id
        if run_root.exists() and not any(run_root.iterdir()):
            run_root.rmdir()
        write_json(attempt / "cleanup.json", cleanup)
        if observer:
            observer.sample("after cleanup", force=True)
    if any(not row.get("processReaped") or not row.get("dataRemoved") or row.get("forced")
           or row.get("exitCode") != 0 for row in cleanup):
        error = error or "process failure or incomplete graceful cleanup"
    return code, error


def execute_processes(plan, output, executable, data_root, shard=0, budget_seconds=1800,
                      inventory_path=None, dry_run=False, host_telemetry=False):
    output, executable, data_root = (Path(path).resolve() for path in (output, executable, data_root))
    inventory = read_inventory(inventory_path) if inventory_path else None
    if inventory and host_telemetry:
        raise ValueError("host telemetry currently covers local processes only")
    if inventory and any(c["properties"]["nodes"] > len(inventory["servers"]) for c in selected_cases(plan, shard)):
        raise ValueError("suite exceeds inventory server count")
    if dry_run:
        write_json(output / "deployment-plan.json", {"status": "NOT_RUN", "plan": plan,
                   "inventory": inventory, "execution": "ssh" if inventory else "local"})
        return 0
    data_root.mkdir(parents=True, exist_ok=True)
    with interruption_guard(), (data_root / ".benchmark.lock").open("a") as lock:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        build = verify_build(executable.parent.parent)
        source = source_snapshot()
        output.mkdir(parents=True, exist_ok=True)
        if (output / "plan.json").exists() and read_json(output / "plan.json") != plan:
            raise ValueError("output already belongs to a different plan")
        write_json(output / "plan.json", plan)
        write_json(output / "source.json", source)
        write_json(output / "preflight.json", preflight(data_root, False))
        bundle = package(executable.parent.parent) if inventory else None
        if inventory:
            write_json(output / "inventory.json", inventory)
            write_json(output / "bundle.json", {"sha256": bundle[1], "bytes": len(bundle[0])})
        started, failed = time.monotonic(), []
        for case in selected_cases(plan, shard):
            cleanup_budget = (case["properties"]["nodes"] + 1) * (240 if inventory else 45)
            deployment_budget = 180 if inventory else 0
            if time.monotonic() - started + case["timeoutSeconds"] + cleanup_budget + deployment_budget > budget_seconds:
                failed.append(case["id"])
                print(f'BUDGET_EXHAUSTED before {case["id"]}', flush=True)
                break
            attempt_id = f'{case["id"]}-{uuid.uuid4().hex}'
            attempt = output / "attempts" / attempt_id
            attempt.mkdir(parents=True)
            receipt = {"schemaVersion": 1, "attemptId": attempt_id, "startedAt": now(),
                       "case": case, "planDigest": plan["planDigest"], "source": source, "build": build,
                       "status": "RUNNING", "files": {}}
            write_json(attempt / "receipt.json", receipt)
            print(f'PROCESS RUN {case["id"]}', flush=True)
            code, error = run_case(case, attempt, executable, data_root, inventory, bundle,
                                   {"build": build, "source": source}, host_telemetry)
            receipt |= {"exitCode": code, "finishedAt": now(), "status": "FAILED", "error": error}
            results = list(attempt.glob("processes/client/report/*/raw/*.json"))
            environments = list(attempt.glob("processes/client/report/*/environment.json"))
            if len(results) == 1 and len(environments) == 1:
                result, environment = read_json(results[0]), read_json(environments[0])
                receipt |= {"result": result, "environment": environment}
                issues = result_problems(result, case["properties"])
                if code == 0 and not error and not issues and result.get("valid"):
                    try:
                        metrics = validate_process_evidence(attempt, case, result, receipt)
                        write_json(attempt / "process-metrics.json", metrics)
                        receipt["status"] = "COMPLETE"
                    except (ValueError, OSError, KeyError, StopIteration) as failure:
                        receipt["error"] = "process evidence: " + str(failure)
                elif issues:
                    receipt["error"] = (error or "") + "; " + "; ".join(issues)
            else:
                receipt["error"] = error or "missing raw result/environment"
            receipt["files"] = {p.relative_to(attempt).as_posix(): hashlib.sha256(p.read_bytes()).hexdigest()
                                for p in sorted(attempt.rglob("*")) if p.is_file() and p.name != "receipt.json"}
            write_json(attempt / "receipt.json", receipt)
            print(f'{receipt["status"]} {case["id"]}: {receipt.get("error") or "verified"}', flush=True)
            if receipt["status"] != "COMPLETE":
                failed.append(case["id"])
            if error and error.startswith("KeyboardInterrupt"):
                break
        verify_run_provenance(output, source, build, executable.parent.parent)
        write_json(output / "execution.json", {"failed": failed, "shard": shard,
                   "elapsedSeconds": time.monotonic() - started, "topology": "independent-process-aeron-udp"})
        return 1 if failed else 0
