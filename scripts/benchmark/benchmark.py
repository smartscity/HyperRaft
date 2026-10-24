#!/usr/bin/env python3
"""CLI for the existing HyperRaft benchmark; no third-party Python dependencies."""
from __future__ import annotations

import argparse
import html
import json
import sys
from pathlib import Path

from execution import ROOT, execute
from distributed import execute_processes
from archive import archive
from plan import budget, make_plan, read_json, write_json
from reporting import collect_receipts, compare, environment_key, load_summary, render, summarize


def history(inputs, output):
    runs = []
    seen = set()
    for path in inputs:
        summary = load_summary(path)
        identity = (summary["source"].get("treeSha256"), summary["plan"]["planDigest"],
                    tuple(sorted(r["attemptId"] for r in summary["attempts"])))
        if identity in seen:
            continue
        seen.add(identity)
        for row in summary["scenarios"]:
            runs.append({"commit": summary["source"].get("commit"), "dirty": summary["source"].get("dirty"),
                         "time": min((r["startedAt"] for r in summary["attempts"]), default="UNKNOWN"),
                         "environmentKey": environment_key(summary["environment"]),
                         "configuration": row["properties"], "status": row["status"], "metrics": row["metrics"]})
    runs.sort(key=lambda r: (r["time"], r["commit"] or ""))
    write_json(Path(output) / "history.json", {"schemaVersion": 1, "runs": runs})
    rows = []
    for run in runs:
        values = [run["time"], (run["commit"] or "UNKNOWN")[:12], run["environmentKey"][:12],
                  run["configuration"]["name"], run["status"]]
        for key in ("successfulTps", "p99Nanos", "p999Nanos", "processCpuPercent", "gcPauseMillis",
                    "allocationBytesPerSecond", "maxApplyBacklog", "storageForceLatencyNanos", "queueWaitTimeNanos"):
            metric = run["metrics"][key]
            values.append(str(round(metric["median"], 3)) if isinstance(metric, dict) else "UNKNOWN")
        rows.append("<tr>" + "".join(f"<td>{html.escape(str(v))}</td>" for v in values) + "</tr>")
    labels = ("Time", "Commit", "Environment", "Scenario", "Status", "Success TPS", "P99 ns", "P99.9 ns",
              "CPU %", "GC ms", "Allocation B/s", "Commit/apply entries", "Force ns", "Queue ns")
    (Path(output) / "history.html").write_text('<!doctype html><html lang="en"><meta charset="utf-8">'
        '<title>HyperRaft History</title><style>body{font:14px system-ui;margin:32px}td,th{padding:8px;border:1px solid #ddd}'
        'table{border-collapse:collapse}</style><h1>HyperRaft history</h1>'
        '<p>Different environment/configuration groups are not directly comparable. Invalid samples remain UNKNOWN.</p>'
        '<table><tr>' + ''.join(f'<th>{v}</th>' for v in labels) + '</tr>' + ''.join(rows) + '</table></html>')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    commands = parser.add_subparsers(dest="command", required=True)
    for name in ("plan", "run", "process-run"):
        sub = commands.add_parser(name)
        sub.add_argument("--suite", type=Path, required=True)
        sub.add_argument("--shards", type=int, default=1)
        sub.add_argument("--output", type=Path, required=True)
        if name in ("run", "process-run"):
            sub.add_argument("--shard", type=int, default=0)
            sub.add_argument("--resume", type=Path)
            sub.add_argument("--data-root", type=Path, required=True)
            sub.add_argument("--dedicated", action="store_true")
            sub.add_argument("--budget-seconds", type=int, default=21600)
            sub.add_argument("--executable", type=Path, default=ROOT / "hyperraft-benchmark/build/install/hyperraft-benchmark/bin/hyperraft-benchmark")
            if name == "process-run":
                sub.add_argument("--inventory", type=Path, help="SSH lab inventory; omitted = local independent JVMs")
                sub.add_argument("--dry-run", action="store_true", help="validate and save deployment plan without contacting hosts")
    merge = commands.add_parser("merge")
    merge.add_argument("--inputs", type=Path, nargs="+", required=True)
    merge.add_argument("--output", type=Path, required=True)
    merge.add_argument("--baseline", type=Path)
    merge.add_argument("--baseline-commit")
    merge.add_argument("--smoke", action="store_true")
    arch = commands.add_parser("archive")
    arch.add_argument("--input", type=Path, required=True)
    arch.add_argument("--root", type=Path, required=True)
    arch.add_argument("--run-id", required=True)
    arch.add_argument("--shard", type=int, required=True)
    hist = commands.add_parser("history")
    hist.add_argument("--inputs", type=Path, nargs="+", required=True)
    hist.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    if args.command in ("plan", "run", "process-run"):
        plan = make_plan(args.suite, args.shards)
        print(json.dumps(budget(plan)), flush=True)
        if args.command == "plan":
            write_json(args.output, plan)
            return 0
        if args.command == "process-run":
            if args.resume or args.dedicated:
                raise ValueError("process Smoke currently requires a fresh, non-formal run")
            return execute_processes(plan, args.output, args.executable, args.data_root,
                                     args.shard, args.budget_seconds, args.inventory, args.dry_run)
        return execute(plan, args.output, args.executable, args.data_root, args.shard,
                       args.resume, args.dedicated, args.budget_seconds)
    if args.command == "archive":
        paths = archive(args.input, args.root, args.run_id, args.shard)
        history(paths, args.root / "history")
        return 0
    if args.command == "history":
        history(args.inputs, args.output)
        return 0
    plans = [read_json(p) for root in args.inputs for p in root.rglob("plan.json")]
    if not plans or any(p != plans[0] for p in plans):
        raise ValueError("missing or conflicting complete plans")
    summary = summarize(plans[0], collect_receipts(args.inputs))
    comparison = None
    if args.baseline:
        baseline = load_summary(args.baseline)
        if not args.baseline_commit or baseline["source"].get("commit") != args.baseline_commit:
            raise ValueError("baseline artifact must match the explicitly pinned commit/release SHA")
        comparison = compare(summary, baseline, args.smoke)
    render(summary, args.output, comparison)
    history([args.output / "summary.json"] + ([args.baseline] if args.baseline else []), args.output)
    print(f'{summary["status"]}: {args.output / "report.md"}')
    return 0 if summary["status"] == "COMPLETE" else 1


if __name__ == "__main__":
    try:
        sys.exit(main())
    except (ValueError, OSError, KeyError, TypeError) as failure:
        print(f"benchmark: {failure}", file=sys.stderr)
        sys.exit(2)
