#!/usr/bin/env python3
"""Paired native Counter smoke using the existing runner and evidence pipeline."""
from __future__ import annotations

import argparse
from pathlib import Path

from execution import ROOT, execute
from plan import make_plan, write_json
from reporting import collect_receipts, render, summarize, unknown

MACHINE_KEYS = ("measurementVersion", "jdkVersion", "jdkVendor", "jvmArguments",
                "os", "architecture", "cpuModel", "cpuCores", "memoryBytes",
                "filesystem", "disk", "diskTotalBytes", "gradleVersion",
                "consistency", "businessStateMachine", "readMode", "isolation",
                "warmupPolicy", "latencyPolicy", "histogramPolicy")


def paired_report(runs, output):
    """Require complete valid evidence and matching load, source and host attributes."""
    problems = []
    if set(runs) != {"hyperraft", "jraft"}:
        raise ValueError("both engine datasets are required")
    left, right = runs["hyperraft"], runs["jraft"]
    if left["source"] != right["source"] or not left["source"]:
        problems.append("source snapshots differ or are missing")
    if left["plan"] != right["plan"]:
        problems.append("load plans differ")
    for key in MACHINE_KEYS:
        a, b = left["environment"].get(key), right["environment"].get(key)
        if unknown(a) or unknown(b) or a != b:
            problems.append("environment." + key)
    rows = []
    for engine, run in runs.items():
        if (run["status"] != "COMPLETE" or run["performanceStatus"] != "VALID"
                or not run["homogeneousEnvironment"]):
            problems.append(engine + " missing or invalid samples")
        if run["environment"].get("engine") != engine:
            problems.append(engine + " identity mismatch")
        if run["environment"].get("gitCommit") != run["source"].get("commit"):
            problems.append(engine + " source identity mismatch")
        rows.extend({"engine": engine, **row} for row in run["scenarios"])
    result = {"schemaVersion": 1, "status": "INVALID" if problems else "SMOKE_VALID",
              "formalComparison": "NOT_COMPARABLE", "problems": problems,
              "source": left["source"], "scenarios": rows,
              "environments": {engine: run["environment"] for engine, run in runs.items()}}
    write_json(output / "comparison.json", result)
    lines = ["# HyperRaft / SOFA JRaft quick comparison", "",
             f"Paired smoke: **{result['status']}**. Formal performance comparison: **NOT_COMPARABLE**.",
             f"Source: `{left['source'].get('commit', 'UNKNOWN')}`; dirty: `{left['source'].get('dirty', 'UNKNOWN')}`.", "",
             "Same runner, sequential independent JVMs, three replicas in each JVM, shared client/server CPU.",
             "Both use the same Counter payload and load, majority durable commit and success after apply.",
             "HyperRaft: Aeron UDP / segmented durable WAL. JRaft 1.4.1: Bolt TCP / RocksDB sync log and metadata.",
             "Repetitions and load come from the persisted plan; fixed engine order; no formal capacity or SLA verdict.", "",
             "| Engine | Scenario | Sample | Success TPS | P50 ms | P95 ms | P99 ms | P99.9 ms | Failed | Backpressure | Unknown |",
             "|---|---|---|---:|---:|---:|---:|---:|---:|---:|---:|"]
    for row in rows:
        def metric(name, divisor=1):
            value = row["metrics"][name]
            return f"{value['median'] / divisor:.3f}" if isinstance(value, dict) else "UNKNOWN"
        counts = row["counts"]
        lines.append(f"| {row['engine']} | {row['name']} | {row['status']} | {metric('successfulTps')} | "
                     f"{metric('p50Nanos', 1e6)} | {metric('p95Nanos', 1e6)} | {metric('p99Nanos', 1e6)} | "
                     f"{metric('p999Nanos', 1e6)} | {counts['failed']} | "
                     f"{counts['backpressured']} | {counts['unknownOutcomes']} |")
    if problems:
        lines.extend(["", "Evidence problems:", *["- " + p for p in problems]])
    (output / "comparison.md").write_text("\n".join(lines) + "\n")
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--data-root", type=Path, required=True)
    parser.add_argument("--suite", type=Path, default=ROOT / "hyperraft-benchmark/config/quick.json")
    parser.add_argument("--budget-seconds", type=int, default=1800,
                        help="wall-clock budget per engine, including startup and drain")
    args = parser.parse_args()
    plan = make_plan(args.suite)
    executable = ROOT / "hyperraft-benchmark/build/install/hyperraft-benchmark/bin/hyperraft-benchmark"
    runs = {}
    for engine in ("hyperraft", "jraft"):
        output = args.output / engine
        # Each planned case gets one persisted attempt; no hidden retries.
        execute(plan, output, executable, args.data_root / engine,
                budget_seconds=args.budget_seconds, engine=engine)
        summary = summarize(plan, collect_receipts([output]))
        render(summary, output / "report", None)
        runs[engine] = summary
    result = paired_report(runs, args.output)
    print(f"{result['status']}: {args.output / 'comparison.md'}")
    return 0 if result["status"] == "SMOKE_VALID" else 1


if __name__ == "__main__":
    raise SystemExit(main())
