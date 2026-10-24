"""Evidence validation, compatibility policy and offline reports (stdlib only)."""
from __future__ import annotations

import hashlib
import html
import math
import statistics
from pathlib import Path

from plan import digest, read_json, write_json

ENVIRONMENT_KEYS = (
    "measurementVersion", "jdkVersion", "jdkVendor", "jvmArguments", "os", "architecture",
    "cpuModel", "cpuCores", "memoryBytes", "filesystem", "disk", "diskTotalBytes",
    "hardwareId", "environmentId", "storageId", "runnerClass", "aeronVersion", "gradleVersion",
    "topology", "isolation", "storageSyncMode", "consistency", "businessStateMachine",
    "readMode", "segmentBytes", "typedWriteSettings", "electionTimeoutPolicy", "warmupPolicy",
    "latencyPolicy", "histogramPolicy")
METRICS = ("successfulTps", "p50Nanos", "p90Nanos", "p95Nanos", "p99Nanos", "p999Nanos",
           "maxNanos", "processCpuPercent", "gcCount", "gcPauseMillis", "gcPauseMaxMillis",
           "allocationBytesPerSecond", "maxApplyBacklog", "storageForceLatencyNanos",
           "queueWaitTimeNanos")
COUNTS = ("submitted", "succeeded", "failed", "unknownOutcomes", "otherFailures", "backpressured")


def unknown(value):
    return value is None or value == "UNKNOWN" or value == "" or value == []


def environment_differences(a, b):
    keys = ENVIRONMENT_KEYS
    if any(value.get("topology") == "independent-process-aeron-udp" for value in (a, b)):
        keys += ("resourceMetricsScope", "observationPolicy")
    return [key for key in keys
            if unknown(a.get(key)) or unknown(b.get(key)) or a.get(key) != b.get(key)]


def environment_key(environment):
    return digest({key: environment.get(key, "UNKNOWN") for key in ENVIRONMENT_KEYS})


def number(value):
    return type(value) in (int, float) and math.isfinite(value) and value >= 0


def result_problems(result, properties):
    """Validate actual data, not the runner's PASS string alone."""
    problems = []
    expected = {k: v for k, v in properties.items()
                if k not in ("warmupSeconds", "measureSeconds", "iteration")}
    expected |= {"warmup": f'PT{properties["warmupSeconds"]}S',
                 "measure": f'PT{properties["measureSeconds"]}S'}
    scenario = result.get("scenario", {})
    for key in expected.keys() - {"warmup", "measure"}:
        if scenario.get(key) != expected[key]:
            problems.append(f"scenario.{key}")
    # java.time.Duration canonicalizes minutes/hours. Parse only its positive emitted subset.
    import re
    for field, seconds in (("warmup", properties["warmupSeconds"]),
                           ("measure", properties["measureSeconds"])):
        match = re.fullmatch(r"PT(?:(\d+)H)?(?:(\d+)M)?(?:(\d+)S)?", str(scenario.get(field)))
        if not match or sum(int(v or 0) * unit for v, unit in zip(match.groups(), (3600, 60, 1))) != seconds:
            problems.append(f"scenario.{field}")
    if result.get("iteration") != properties["iteration"]:
        problems.append("iteration")
    for field in COUNTS + ("scheduledRequests", "scheduleMisses", "elapsedNanos"):
        if type(result.get(field)) is not int or result[field] < 0:
            problems.append(field)
    if problems:
        return problems
    if result["submitted"] != result["succeeded"] + result["failed"] + result["backpressured"]:
        problems.append("request accounting")
    if result["failed"] != result["unknownOutcomes"] + result["otherFailures"]:
        problems.append("failure accounting")
    scheduled = (properties["measureSeconds"] * properties["targetTps"]
                 if properties["mode"] == "OPEN" else result["submitted"])
    if result["scheduledRequests"] != scheduled or result["scheduleMisses"] != max(0, scheduled - result["submitted"]):
        problems.append("schedule accounting")
    if result["submitted"] > scheduled:
        problems.append("more submitted than scheduled")
    elapsed = result["elapsedNanos"]
    for field, count in (("successfulTps", "succeeded"), ("submittedTps", "submitted"),
                         ("failedTps", "failed"), ("backpressuredTps", "backpressured")):
        if not number(result.get(field)) or elapsed <= 0 or not math.isclose(
                result[field], result[count] * 1e9 / elapsed, rel_tol=1e-8, abs_tol=1e-8):
            problems.append(field)
    buckets = result.get("latencyBuckets", [])
    seen, samples = set(), 0
    for bucket in buckets:
        index, count = bucket.get("index"), bucket.get("count")
        if type(index) is not int or not 0 <= index < 8192 or index in seen or type(count) is not int or count <= 0:
            problems.append("histogram bin")
            continue
        seen.add(index)
        base = 1 << (index // 128)
        low = base + base * (index % 128) // 128
        if bucket.get("lowerBoundNanos") != low:
            problems.append("histogram bound")
        samples += count
    if samples != result["succeeded"]:
        problems.append("histogram count")
    if not problems and samples:
        ordered = sorted(buckets, key=lambda b: b["index"])
        for field, percentile in (("p50Nanos", 50), ("p90Nanos", 90), ("p95Nanos", 95),
                                  ("p99Nanos", 99), ("p999Nanos", 99.9)):
            rank, cumulative = math.ceil(samples * percentile / 100.0), 0
            for bucket in ordered:
                cumulative += bucket["count"]
                if cumulative >= rank:
                    if result.get(field) != bucket["lowerBoundNanos"]:
                        problems.append(field)
                    break
        if not number(result.get("maxNanos")) or result["maxNanos"] < ordered[-1]["lowerBoundNanos"]:
            problems.append("histogram maximum")
    return problems


def completed(receipt):
    return receipt.get("status") in ("COMPLETE", "EXPECTED_OVERLOAD")


def verify_receipt(path):
    receipt = read_json(path)
    for relative, expected in receipt.get("files", {}).items():
        target = (path.parent / relative).resolve()
        if not target.is_relative_to(path.parent.resolve()) or not target.is_file():
            raise ValueError(f"missing or unsafe artifact: {relative}")
        if hashlib.sha256(target.read_bytes()).hexdigest() != expected:
            raise ValueError(f"artifact checksum mismatch: {target}")
    if completed(receipt):
        if not receipt.get("files") or "result" not in receipt or "environment" not in receipt:
            raise ValueError("completed receipt lacks raw evidence")
        raw = [path.parent / f for f in receipt["files"] if "/raw/" in f and f.endswith(".json")]
        env = [path.parent / f for f in receipt["files"] if f.endswith("/environment.json")]
        if len(raw) != 1 or len(env) != 1 or read_json(raw[0]) != receipt["result"] or read_json(env[0]) != receipt["environment"]:
            raise ValueError("receipt does not match raw evidence")
        issues = result_problems(receipt["result"], receipt["case"]["properties"])
        if issues:
            raise ValueError(f"invalid raw evidence: {issues}")
        if receipt["environment"].get("topology") == "independent-process-aeron-udp":
            from process_evidence import validate_process_evidence
            all_files = {p.relative_to(path.parent).as_posix() for p in path.parent.rglob("*")
                         if p.is_file() and p != path}
            if all_files != set(receipt["files"]) or any(p.is_symlink() for p in path.parent.rglob("*")):
                raise ValueError("process artifacts are not completely checksum-bound")
            metrics = validate_process_evidence(path.parent, receipt["case"], receipt["result"], receipt)
            if read_json(path.parent / "process-metrics.json") != metrics:
                raise ValueError("derived process metrics differ from raw observations")
    return receipt


def collect_receipts(inputs):
    receipts = []
    for root in inputs:
        for path in sorted(Path(root).rglob("receipt.json")):
            receipts.append(verify_receipt(path))
    return receipts


def summarize(plan, receipts):
    identity = {key: value for key, value in plan.items() if key != "planDigest"}
    if plan.get("schemaVersion") != 1 or digest(identity) != plan.get("planDigest"):
        raise ValueError("plan content does not match its digest")
    expected = {c["id"]: c for c in plan["cases"]}
    latest, attempts, sources = {}, {}, set()
    for receipt in receipts:
        if receipt["planDigest"] != plan["planDigest"]:
            raise ValueError("cannot merge different plans")
        case_id = receipt["case"]["id"]
        if expected.get(case_id) != receipt["case"]:
            raise ValueError("receipt case differs from plan")
        if completed(receipt):
            issues = result_problems(receipt["result"], receipt["case"]["properties"])
            if issues:
                raise ValueError(f"receipt contains invalid measurements: {issues}")
        sources.add(digest(receipt["source"]))
        identity = receipt["attemptId"]
        if identity in attempts and attempts[identity] != receipt:
            raise ValueError("conflicting duplicate attempt")
        attempts[identity] = receipt
        previous = latest.get(case_id)
        if previous is None or (receipt["startedAt"], identity) > (previous["startedAt"], previous["attemptId"]):
            latest[case_id] = receipt
    if len(sources) > 1:
        raise ValueError("cannot merge different source snapshots")
    missing = sorted(set(expected) - set(latest))
    incomplete = sorted(key for key, r in latest.items() if not completed(r))
    environments = {environment_key(r["environment"]) for r in latest.values() if "environment" in r}
    rows = []
    names = list(dict.fromkeys(c["properties"]["name"] for c in plan["cases"]))
    for name in names:
        cases = [c for c in plan["cases"] if c["properties"]["name"] == name]
        selected = [latest[c["id"]] for c in cases if c["id"] in latest]
        valid = len(selected) == len(cases) and all(
            r["status"] == "COMPLETE" and r["result"].get("valid") is True
            and r["result"]["succeeded"] > 0 and not any(r["result"][k]
            for k in ("failed", "backpressured", "scheduleMisses")) for r in selected)
        metrics = {}
        for metric in METRICS:
            values = [r.get("result", {}).get(metric, "UNKNOWN") for r in selected]
            metrics[metric] = ({"median": statistics.median(values), "min": min(values), "max": max(values)}
                               if valid and values and all(number(v) for v in values) else "UNKNOWN")
        rows.append({"name": name, "properties": {k: v for k, v in cases[0]["properties"].items() if k != "iteration"},
                     "status": "VALID" if valid else "INVALID_OR_INCOMPLETE", "samples": len(selected),
                     "expectedSamples": len(cases), "metrics": metrics,
                     "minimumSuccessfulRequests": min((r.get("result", {}).get("succeeded", 0) for r in selected), default=0),
                     "counts": {k: sum(r.get("result", {}).get(k, 0) for r in selected) for k in COUNTS},
                     "invalidReasons": [r.get("error") or r.get("result", {}).get("invalidReason")
                                        or r["status"] for r in selected if r["status"] != "COMPLETE"]})
    first = next(iter(latest.values()), {})
    return {"schemaVersion": 1, "plan": plan, "source": first.get("source", {}),
            "environment": next((r["environment"] for r in latest.values() if "environment" in r), {}),
            "homogeneousEnvironment": len(environments) == 1,
            "status": "INCOMPLETE" if missing or incomplete else "COMPLETE",
            "performanceStatus": "VALID" if rows and all(r["status"] == "VALID" for r in rows) else "HAS_INVALID_SAMPLES",
            "missing": missing, "incomplete": incomplete, "scenarios": rows,
            "attempts": list(attempts.values())}


def load_summary(path):
    """Rebuild derived statistics instead of trusting a downloaded summary's verdict."""
    saved = read_json(path)
    rebuilt = summarize(saved["plan"], saved["attempts"])
    if rebuilt != saved:
        raise ValueError("summary differs from its raw iteration records")
    return rebuilt


def compare(current, baseline, smoke=False):
    reasons = []
    if current.get("status") != "COMPLETE" or baseline.get("status") != "COMPLETE":
        reasons.append("incomplete run")
    if not current.get("homogeneousEnvironment") or not baseline.get("homogeneousEnvironment"):
        reasons.append("mixed or missing environments")
    for run in (current, baseline):
        if any(not r.get("build", {}).get("sourceCodeSha256") or not r["build"].get("artifacts")
               for r in run.get("attempts", []) if completed(r)):
            reasons.append("missing binary provenance")
        if run.get("source", {}).get("dirty") is not False:
            reasons.append("dirty or unknown source")
        if run.get("environment", {}).get("gitCommit") != run.get("source", {}).get("commit"):
            reasons.append("source commit mismatch")
    differences = environment_differences(current.get("environment", {}), baseline.get("environment", {}))
    # Hosted runs cannot identify physical machines. Only waive operator IDs for a labelled smoke hint.
    if smoke and all(r.get("environment", {}).get("runnerClass") == "github-hosted" for r in (current, baseline)):
        differences = [d for d in differences if d not in ("hardwareId", "environmentId", "storageId")]
    reasons.extend(differences)
    if not smoke and current.get("environment", {}).get("runnerClass") != "self-hosted-dedicated":
        reasons.append("dedicated runner required")
    if reasons:
        return {"status": "NOT_COMPARABLE", "reasons": sorted(set(reasons)), "scenarios": []}
    old = {r["name"]: r for r in baseline["scenarios"]}
    rows = []
    for row in current["scenarios"]:
        previous = old.get(row["name"])
        if previous is None or row["properties"] != previous["properties"]:
            rows.append({"name": row["name"], "status": "NOT_COMPARABLE", "reason": "configuration or baseline case differs"})
            continue
        if row["status"] != "VALID" or previous["status"] != "VALID":
            rows.append({"name": row["name"], "status": "NOT_COMPARABLE", "reason": "failed/invalid samples"})
            continue
        if not smoke and min(row["samples"], previous["samples"]) < 3:
            rows.append({"name": row["name"], "status": "NOT_COMPARABLE", "reason": "fewer than 3 independent repetitions"})
            continue
        deltas, warnings, insufficient = {}, [], []
        for metric in METRICS:
            required = {"p99Nanos": 1000, "p999Nanos": 10000}.get(metric, 0)
            if not smoke and min(row["minimumSuccessfulRequests"], previous["minimumSuccessfulRequests"]) < required:
                insufficient.append(f"{metric}: fewer than {required} successes per repetition")
                continue
            a, b = row["metrics"][metric], previous["metrics"][metric]
            if isinstance(a, dict) and isinstance(b, dict) and b["median"] > 0:
                deltas[metric] = (a["median"] / b["median"] - 1) * 100
        thresholds = {"successfulTps": -50 if smoke else -10, "p99Nanos": 100 if smoke else 15,
                      "p999Nanos": 100 if smoke else 20, "processCpuPercent": 100 if smoke else 15,
                      "allocationBytesPerSecond": 100 if smoke else 20}
        for metric, threshold in thresholds.items():
            delta = deltas.get(metric)
            if delta is not None and (delta < threshold if threshold < 0 else delta > threshold):
                warnings.append(f"{metric}: {delta:+.2f}%")
        rows.append({"name": row["name"], "status": "ADVISORY_WARNING" if warnings else "NO_ADVISORY_WARNING",
                     "deltasPercent": deltas, "warnings": warnings, "insufficientTailSamples": insufficient})
    usable = any(r["status"] != "NOT_COMPARABLE" for r in rows)
    return {"status": ("SMOKE_HINT_ONLY" if smoke else "ADVISORY_ONLY") if usable else "NOT_COMPARABLE",
            "reasons": [], "scenarios": rows}


def render(summary, output, comparison=None):
    output = Path(output)
    write_json(output / "summary.json", summary)
    if comparison is not None:
        write_json(output / "comparison.json", comparison)
    lines = ["# HyperRaft Benchmark", "", f'Dataset: **{summary["status"]}**; samples: **{summary["performanceStatus"]}**.',
             "", f'Source: `{summary["source"].get("commit", "UNKNOWN")}`; dirty: `{summary["source"].get("dirty", "UNKNOWN")}`.',
             "", f'Topology: `{summary["environment"].get("topology", "UNKNOWN")}`; '
             f'isolation: `{summary["environment"].get("isolation", "UNKNOWN")}`. Descriptive evidence only.',
             "", "| Scenario | Status | Repetitions | Success TPS median [min,max] | P99 ms | P99.9 ms | Failure | Backpressure | Unknown outcome |",
             "|---|---|---:|---|---:|---:|---:|---:|---:|"]
    def display(value, scale=1):
        return f'{value["median"] / scale:.3f}' if isinstance(value, dict) else "UNKNOWN"
    for row in summary["scenarios"]:
        metrics, counts = row["metrics"], row["counts"]
        tps = metrics["successfulTps"]
        rate = f'{tps["median"]:.3f} [{tps["min"]:.3f},{tps["max"]:.3f}]' if isinstance(tps, dict) else "UNKNOWN"
        lines.append(f'| {row["name"]} | {row["status"]} | {row["samples"]}/{row["expectedSamples"]} | {rate} | '
                     f'{display(metrics["p99Nanos"], 1e6)} | {display(metrics["p999Nanos"], 1e6)} | '
                     f'{counts["failed"]} | {counts["backpressured"]} | {counts["unknownOutcomes"]} |')
    lines += ["", "Full percentiles, CPU, GC, allocation and commit-to-apply backlog (entries) are in summary.json.",
              "Storage force latency and queue wait time: UNKNOWN (not collected by this harness).",
              "Raw per-iteration histograms, logs and checksums are retained with every attempt."]
    if summary["environment"].get("topology") == "independent-process-aeron-udp":
        lines += ["", "Result CPU/GC/allocation: Client JVM only. Per-Server phase deltas are in process-metrics.json.",
                  "Independent processes do not prove independent hardware. Multi-machine execution: NOT_VERIFIED until run in a lab."]
    if summary["missing"] or summary["incomplete"]:
        lines += ["", f'Missing: {summary["missing"]}; failed/incomplete: {summary["incomplete"]}.']
    if comparison is not None:
        lines += ["", f'Comparison: **{comparison["status"]}**.', "", ", ".join(comparison["reasons"])]
        for row in comparison["scenarios"]:
            lines.append(f'- {row["name"]}: {row["status"]}; ' + row.get("reason", "; ".join(row.get("warnings", []))))
            if row.get("insufficientTailSamples"):
                lines.append("  Tail comparison omitted: " + "; ".join(row["insufficientTailSamples"]))
    markdown = "\n".join(lines) + "\n"
    (output / "report.md").write_text(markdown)
    # Escape every input; no external scripts or untrusted Markdown-to-HTML execution.
    table_rows = []
    for row in summary["scenarios"]:
        fields = [row["name"], row["status"], f'{row["samples"]}/{row["expectedSamples"]}',
                  display(row["metrics"]["successfulTps"]),
                  display(row["metrics"]["p99Nanos"], 1e6),
                  display(row["metrics"]["p999Nanos"], 1e6)]
        table_rows.append('<tr>' + ''.join('<td>' + html.escape(v) + '</td>' for v in fields) + '</tr>')
    (output / "report.html").write_text('<!doctype html><html lang="en"><meta charset="utf-8">'
        '<meta name="viewport" content="width=device-width"><title>HyperRaft Benchmark</title>'
        '<style>body{max-width:1200px;margin:40px auto;padding:20px;font:16px system-ui;background:#f5f5f7;color:#1d1d1f}'
        'pre{white-space:pre-wrap;overflow-wrap:anywhere;background:white;padding:24px;border-radius:16px}'
        'table{border-collapse:collapse;background:white;width:100%}td,th{padding:12px;border-bottom:1px solid #ddd;text-align:left}</style>'
        '<h1>HyperRaft Benchmark</h1><table><tr><th>Scenario</th><th>Status</th><th>Samples</th>'
        '<th>Success TPS</th><th>P99 ms</th><th>P99.9 ms</th></tr>' + ''.join(table_rows)
        + '</table><pre>' + html.escape(markdown) + '</pre></html>')
