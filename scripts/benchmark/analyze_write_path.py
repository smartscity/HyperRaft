#!/usr/bin/env python3
"""Derive local write-path comparisons from persisted raw runs and node metrics."""
from __future__ import annotations

import argparse
import json
from pathlib import Path

from plan import write_json


def counter_runs(root):
    result = {}
    for path in sorted(root.rglob("raw/*.json")):
        value = json.loads(path.read_text())
        if isinstance(value, dict) and "scenario" in value:
            name = value["scenario"]["name"]
            if name in result:
                raise ValueError(f"multiple iterations for {name}; compare explicit run roots")
            result[name] = value
    return result


def prometheus(path):
    values = {}
    for line in path.read_text().splitlines():
        if line and not line.startswith("#"):
            key, number = line.rsplit(" ", 1)
            values[key] = float(number)
    return values


def node_io(root):
    rows = []
    for after in sorted(root.rglob("*-after.prom")):
        before = after.with_name(after.name.replace("-after.prom", "-before.prom"))
        if not before.exists():
            raise ValueError(f"missing before metrics: {after}")
        end, start = prometheus(after), prometheus(before)

        def difference(prefix, operation=None):
            return sum(value - start.get(key, 0) for key, value in end.items()
                       if key.startswith(prefix + "{") and (operation is None or
                           f'operation="{operation}"' in key))

        entries = difference("hyperraft_storage_append_entries_total")
        batches = difference("hyperraft_storage_append_batch_size_count")
        force = {kind: difference("hyperraft_storage_force_by_target_total", kind)
                 for kind in ("DATA", "METADATA", "DIRECTORY")}
        duration = {kind: difference("hyperraft_storage_force_by_target_duration_seconds_sum", kind)
                    for kind in force}
        rows.append({"file": str(after), "entries": entries, "storageBatches": batches,
                     "entriesPerBatch": entries / batches if batches else None,
                     "forceCount": force, "forceThreadSeconds": duration,
                     "forcesPerDurableEntry": sum(force.values()) / entries if entries else None,
                     "forceSecondsPerDurableEntry": sum(duration.values()) / entries if entries else None})
    return rows


def compare(before, after):
    old, new = counter_runs(before), counter_runs(after)
    if old.keys() != new.keys():
        raise ValueError("before/after scenario sets differ")
    rows = []
    for name in old:
        left, right = old[name], new[name]
        if left["scenario"] != right["scenario"]:
            raise ValueError(f"load conditions differ: {name}")
        valid = left["valid"] and right["valid"]
        rows.append({"scenario": name, "before": left, "after": right,
                     "observedTpsRatio": right["successfulTps"] / left["successfulTps"]
                     if valid and left["successfulTps"] > 0 else None,
                     "interpretation": "single local diagnostic; no capacity/regression verdict"})
    return rows


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--before", type=Path, required=True)
    parser.add_argument("--after", type=Path, required=True)
    parser.add_argument("--metrics", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    rows = compare(args.before, args.after)
    io = node_io(args.metrics)
    write_json(args.output / "comparison.json", {"schemaVersion": 1,
               "scope": "same-machine same-load local diagnostic; one iteration",
               "formalCapacity": "NOT_VERIFIED", "counter": rows, "nodeIo": io})
    lines = ["# Local write-path comparison", "",
             "One short iteration per case. Check recorded source/binary identity and environment before attribution.",
             "Invalid overload cases retain their failure counts and receive no throughput ratio.", "",
             "| Case | Before TPS | After TPS | Observed ratio | Before P99 ms | After P99 ms | Before/after valid |",
             "|---|---:|---:|---:|---:|---:|---|"]
    for row in rows:
        left, right = row["before"], row["after"]
        ratio = f'{row["observedTpsRatio"]:.2f}' if row["observedTpsRatio"] else "N/A"
        lines.append(f'| {row["scenario"]} | {left["successfulTps"]:.3f} | '
                     f'{right["successfulTps"]:.3f} | {ratio} | '
                     f'{left["p99Nanos"] / 1e6:.3f} | {right["p99Nanos"] / 1e6:.3f} | '
                     f'{left["valid"]}/{right["valid"]} |')
    lines += ["", "## Per-node physical I/O", "",
              "Denominators below are the same node's durable appended entries in the capture window, not cluster-wide sums.",
              "For ordinary commands one DATA entry is one business request. For result replication, use the separately reported business-batch ratio.",
              "Force thread-time overlaps across files/nodes and must not be summed into request wall latency.", "",
              "| Capture | Entries | Batches | Entries/batch | Data force | Metadata force | Directory force | Force/entry |",
              "|---|---:|---:|---:|---:|---:|---:|---:|"]
    for row in io:
        if not row["entries"]:
            continue
        force = row["forceCount"]
        lines.append(f'| {Path(row["file"]).name} | {row["entries"]:.0f} | {row["storageBatches"]:.0f} | '
                     f'{row["entriesPerBatch"]:.2f} | {force["DATA"]:.0f} | {force["METADATA"]:.0f} | '
                     f'{force["DIRECTORY"]:.0f} | {row["forcesPerDurableEntry"]:.4f} |')
    (args.output / "comparison.md").write_text("\n".join(lines) + "\n")


if __name__ == "__main__":
    main()
