#!/usr/bin/env python3
"""Run one owned JVM over a bounded JSON-lines SSH session (not a public service)."""
from __future__ import annotations

import base64
import hashlib
import io
import json
import os
import select
import shutil
import sys
import tarfile
import time
from pathlib import Path

from build_stamp import artifacts
from execution import preflight
from plan import read_json, write_json
from process_lifecycle import LocalProcess


def receive(deadline):
    remaining = deadline - time.monotonic()
    if remaining <= 0 or not select.select([sys.stdin], [], [], remaining)[0]:
        raise TimeoutError("worker lease expired")
    line = sys.stdin.buffer.readline(1_048_577)
    if not line:
        raise EOFError("controller disconnected")
    if len(line) > 1_048_576 or not line.endswith(b"\n"):
        raise ValueError("oversized control message")
    return json.loads(line)


def emit(value):
    print(json.dumps(value, separators=(",", ":")), flush=True)


def main():
    bundle = Path(__file__).resolve().parents[2]
    process = None
    try:
        spec = receive(time.monotonic() + 30)
        if spec["operation"] != "start" or (bundle / "bundle.sha256").read_text() != spec["bundleSha256"]:
            raise ValueError("invalid deployment bundle identity")
        index = spec["deployment"]["nodeIndex"]
        role = f"server-{index}" if index else "client"
        expected_root = Path(spec["host"]["root"]) / (spec["deployment"]["runId"] + "-" + role)
        if bundle != expected_root or read_json(bundle / "benchmark-owner.json") != {
                "root": str(bundle), "bundleSha256": spec["bundleSha256"]}:
            raise ValueError("worker is not inside its exclusively created run directory")
        manifest = read_json(bundle / "distribution/benchmark-build.json")
        if manifest != spec["build"] or artifacts(bundle / "distribution") != manifest["artifacts"]:
            raise ValueError("remote installed artifact mismatch")
        host = spec["host"]
        java = Path(host["javaHome"]) / "bin/java"
        if not java.is_file() or not os.access(java, os.X_OK):
            raise ValueError("configured Java is not executable")
        # Affinity is enforced by the kernel and inherited by the child JVM.
        requested = set(host["cpuSet"])
        if not hasattr(os, "sched_setaffinity") or not requested <= os.sched_getaffinity(0):
            raise ValueError("requested CPU set is unavailable on this host")
        os.sched_setaffinity(0, requested)
        if os.sched_getaffinity(0) != requested:
            raise ValueError("CPU binding did not take effect")
        os.environ.update(JAVA_HOME=host["javaHome"], BENCHMARK_HARDWARE_ID=host["hardwareId"],
                          BENCHMARK_ENVIRONMENT_ID=host["environmentId"], BENCHMARK_STORAGE_ID=host["storageId"],
                          BENCHMARK_RUNNER_CLASS="self-hosted-dedicated")
        preflight(bundle, False)
        process = LocalProcess(bundle / "process", bundle / "distribution/bin/hyperraft-benchmark",
                               spec["deployment"], spec.get("case"))
        process.start()
        launch_path = process.root / "launch.json"
        launch = read_json(launch_path) | {"transport": "ssh", "host": host["hardwareId"],
                  "cpuAffinity": sorted(os.sched_getaffinity(process.process.pid)), "bundleSha256": spec["bundleSha256"],
                  "build": manifest, "source": spec["source"]}
        write_json(launch_path, launch)
        emit({"ok": True, "pid": process.process.pid})
        deadline = time.monotonic() + spec["deployment"]["lifetimeSeconds"] + 240 * (spec["deployment"]["nodes"] + 1) + 180
        while True:
            request = receive(deadline)
            operation = request["operation"]
            if operation == "poll":
                result = process.poll()
            elif operation == "ready":
                result = process.ready()
            elif operation == "close":
                result = process.close()
                if artifacts(bundle / "distribution") != manifest["artifacts"]:
                    raise ValueError("remote artifact bytes changed during execution")
            elif operation == "collect":
                if process.cleanup is None:
                    raise ValueError("collect requires closed process")
                destination = bundle / "collected"
                process.collect(destination)
                data = io.BytesIO()
                with tarfile.open(fileobj=data, mode="w:gz") as archive:
                    for path in sorted(destination.rglob("*")):
                        if path.is_file() and not path.is_symlink():
                            archive.add(path, arcname=path.relative_to(destination).as_posix(), recursive=False)
                raw = data.getvalue()
                if len(raw) > 48 * 1024 * 1024:
                    raise ValueError("collection exceeds control-channel byte budget")
                result = {"archive": base64.b64encode(raw).decode(), "sha256": hashlib.sha256(raw).hexdigest()}
            elif operation == "remove":
                result = process.remove()
                if result:
                    shutil.rmtree(bundle)
                emit({"ok": True, "result": result})
                return 0
            else:
                raise ValueError("unsupported lifecycle operation")
            emit({"ok": True, "result": result})
    except (EOFError, TimeoutError):
        # The controller cannot claim cleanup when its SSH connection was lost.
        # Stop the exact owned child, but retain artifacts for manual recovery.
        return 1
    except Exception as failure:
        emit({"ok": False, "error": type(failure).__name__ + ": " + str(failure)})
        return 1
    finally:
        if process is not None:
            process.close()


if __name__ == "__main__":
    sys.exit(main())
