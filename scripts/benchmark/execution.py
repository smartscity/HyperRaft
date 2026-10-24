"""Serial process lifecycle, provenance and resumable raw artifacts."""
from __future__ import annotations

import hashlib
import fcntl
import os
import resource
import shutil
import signal
import subprocess
import tempfile
import time
import uuid
from datetime import datetime, timezone
from pathlib import Path

from plan import read_json, selected_cases, write_json
from build_stamp import verify as verify_build
from reporting import collect_receipts, completed, environment_differences, result_problems

ROOT = Path(__file__).resolve().parents[2]


def now():
    return datetime.now(timezone.utc).isoformat()


def git(*arguments):
    return subprocess.check_output(["git", *arguments], cwd=ROOT, timeout=15)


def source_snapshot():
    fingerprint = hashlib.sha256()
    paths = sorted(set(git("ls-files", "-z", "--cached", "--others", "--exclude-standard").split(b"\0")) - {b""})
    for raw in paths:
        path = ROOT / os.fsdecode(raw)
        fingerprint.update(raw + b"\0")
        if path.is_symlink():
            fingerprint.update(os.readlink(path).encode())
        elif path.is_file():
            fingerprint.update(path.read_bytes())
        else:
            fingerprint.update(b"DELETED")
    return {"commit": git("rev-parse", "HEAD").decode().strip(),
            "dirty": bool(git("status", "--porcelain").strip()),
            "treeSha256": fingerprint.hexdigest()}


def run_process(command, log, timeout):
    """Bound a child process group; retain logs on timeout/interruption."""
    with Path(log).open("w") as output:
        process = subprocess.Popen(command, cwd=ROOT, stdout=output, stderr=subprocess.STDOUT,
                                   start_new_session=True)
        try:
            return process.wait(timeout=timeout), None
        except subprocess.TimeoutExpired:
            return None, "TIMEOUT"
        except KeyboardInterrupt:
            return None, "INTERRUPTED"
        finally:
            if process.poll() is None:
                os.killpg(process.pid, signal.SIGTERM)
                try:
                    process.wait(timeout=5)
                except subprocess.TimeoutExpired:
                    os.killpg(process.pid, signal.SIGKILL)
                    process.wait(timeout=5)


def preflight(data_root, dedicated):
    data_root.mkdir(parents=True, exist_ok=True)
    soft, hard = resource.getrlimit(resource.RLIMIT_NOFILE)
    if soft != resource.RLIM_INFINITY and soft < 1024:
        raise ValueError("open file limit below 1024; raise ulimit before running")
    if shutil.disk_usage(data_root).free < 2 * 1024 ** 3:
        raise ValueError("less than 2 GiB free in benchmark data root")
    if dedicated:
        for key in ("BENCHMARK_HARDWARE_ID", "BENCHMARK_ENVIRONMENT_ID", "BENCHMARK_STORAGE_ID"):
            if os.environ.get(key, "UNKNOWN") in ("", "UNKNOWN"):
                raise ValueError(f"dedicated run requires {key}")
        if os.environ.get("BENCHMARK_RUNNER_CLASS") != "self-hosted-dedicated":
            raise ValueError("dedicated runner class is required")
    return {"openFilesSoft": soft, "openFilesHard": hard,
            "diskFreeBytes": shutil.disk_usage(data_root).free, "loadAverage": os.getloadavg(),
            "dataRoot": str(data_root), "time": now()}


def resume_candidate(case, plan, source, environment, receipts, build=None):
    matches = [r for r in receipts if r["case"] == case and r["planDigest"] == plan["planDigest"]
               and r["source"] == source]
    if not matches:
        return None
    latest = max(matches, key=lambda r: (r["startedAt"], r["attemptId"]))
    # Even UNKNOWN==UNKNOWN must not authorize reuse across unverified environments.
    if not completed(latest) or environment_differences(environment, latest.get("environment", {})):
        return None
    if build is not None and latest.get("build", {}).get("sourceCodeSha256") != build["sourceCodeSha256"]:
        return None
    return latest


def verify_run_provenance(output, source, build, distribution):
    try:
        if source_snapshot() != source or verify_build(distribution) != build:
            raise ValueError("source or binary snapshot changed during run")
    except (ValueError, OSError) as failure:
        for path in (output / "attempts").glob("*/receipt.json"):
            receipt = read_json(path)
            receipt["status"] = "PROVENANCE_CHANGED"
            receipt["error"] = str(failure)
            write_json(path, receipt)
        raise ValueError("run provenance changed; retained attempts are invalid") from failure


def execute(plan, output, executable, data_root, shard=0, resume=None, dedicated=False, budget_seconds=21600):
    data_root = Path(data_root).resolve()
    data_root.mkdir(parents=True, exist_ok=True)
    with (data_root / ".benchmark.lock").open("a") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError as failure:
            raise ValueError("another benchmark owns this data root") from failure
        return execute_locked(plan, output, executable, data_root, shard, resume, dedicated, budget_seconds)


def execute_locked(plan, output, executable, data_root, shard, resume, dedicated, budget_seconds):
    output, executable, data_root = (Path(p).resolve() for p in (output, executable, data_root))
    if not executable.is_file():
        raise ValueError("installDist executable missing; build it before scheduling")
    build = verify_build(executable.parent.parent)
    cases = selected_cases(plan, shard)
    output.mkdir(parents=True, exist_ok=True)
    if (output / "plan.json").exists() and read_json(output / "plan.json") != plan:
        raise ValueError("output directory already belongs to another plan")
    write_json(output / "plan.json", plan)
    write_json(output / "preflight.json", preflight(data_root, dedicated))
    source = source_snapshot()
    write_json(output / "source.json", source)
    if dedicated and source["dirty"]:
        raise ValueError("dedicated comparison runs require a clean source tree")
    probe = output / "probe"
    probe.mkdir(exist_ok=True)
    code, error = run_process([str(executable), "environment", str(probe), str(data_root)],
                              probe / "process.log", 60)
    environments = sorted(probe.glob("*/environment.json"), key=lambda p: p.stat().st_mtime_ns)
    if code != 0 or error or not environments:
        raise ValueError("JVM environment probe failed; inspect probe/process.log")
    environment = read_json(environments[-1])
    if dedicated and environment_differences(environment, environment):
        raise ValueError("incomplete environment metadata for dedicated execution")
    receipts = collect_receipts([resume]) if resume else []
    started = time.monotonic()
    failed, reused = [], []
    for case in cases:
        reusable = resume_candidate(case, plan, source, environment, receipts, build)
        if reusable:
            # Copy the entire immutable attempt so merged artifacts remain self-contained.
            match = next(p for p in Path(resume).rglob("receipt.json")
                         if read_json(p).get("attemptId") == reusable["attemptId"])
            destination = output / "attempts" / reusable["attemptId"]
            if match.parent.resolve() != destination.resolve():
                shutil.copytree(match.parent, destination, dirs_exist_ok=True)
            reused.append(case["id"])
            print(f'REUSED {case["id"]}', flush=True)
            continue
        if time.monotonic() - started + case["timeoutSeconds"] > budget_seconds:
            print(f'BUDGET_EXHAUSTED before {case["id"]}', flush=True)
            failed.extend(c["id"] for c in cases if c["id"] not in reused)
            break
        attempt_id = f'{case["id"]}-{uuid.uuid4().hex}'
        attempt = output / "attempts" / attempt_id
        attempt.mkdir(parents=True)
        receipt = {"schemaVersion": 1, "attemptId": attempt_id, "startedAt": now(),
                   "case": case, "planDigest": plan["planDigest"], "source": source,
                   "build": build, "status": "RUNNING", "files": {}}
        write_json(attempt / "receipt.json", receipt)
        properties = attempt / "case.properties"
        properties.write_text("".join(f"{key}={value}\n" for key, value in case["properties"].items()))
        print(f'RUN {case["id"]} (timeout {case["timeoutSeconds"]}s)', flush=True)
        with tempfile.TemporaryDirectory(prefix="hyperraft-ci-", dir=data_root) as data:
            code, error = run_process([str(executable), "case", str(properties), str(attempt / "raw-run"), data],
                                      attempt / "process.log", case["timeoutSeconds"])
        receipt |= {"exitCode": code, "finishedAt": now(), "status": error or "FAILED"}
        results = list(attempt.glob("raw-run/*/raw/*.json"))
        envs = list(attempt.glob("raw-run/*/environment.json"))
        if len(results) == 1 and len(envs) == 1:
            result, observed = read_json(results[0]), read_json(envs[0])
            receipt |= {"result": result, "environment": observed}
            issues = result_problems(result, case["properties"])
            if observed.get("gitCommit") != source["commit"] or observed.get("gitDirty") != source["dirty"]:
                issues.append("source changed during iteration")
            if environment_differences(observed, environment) and dedicated:
                issues.append("environment changed during iteration")
            if code == 0 and not error and not issues:
                receipt["status"] = "COMPLETE" if result.get("valid") is True else "EXPECTED_OVERLOAD"
            if issues:
                receipt["error"] = "; ".join(issues)
        else:
            receipt["error"] = "missing or ambiguous raw iteration/environment"
        receipt["files"] = {str(p.relative_to(attempt)): hashlib.sha256(p.read_bytes()).hexdigest()
                            for p in sorted(attempt.rglob("*")) if p.is_file() and p.name != "receipt.json"}
        write_json(attempt / "receipt.json", receipt)
        if not completed(receipt):
            failed.append(case["id"])
        print(f'{receipt["status"]} {case["id"]}', flush=True)
        if error == "INTERRUPTED":
            break
    verify_run_provenance(output, source, build, executable.parent.parent)
    write_json(output / "execution.json", {"failed": failed, "reused": reused, "shard": shard,
                                          "elapsedSeconds": time.monotonic() - started})
    return 1 if failed else 0
