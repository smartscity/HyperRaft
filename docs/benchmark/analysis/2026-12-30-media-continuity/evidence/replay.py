"""Recompute public timing statistics using only integer durations and CPU deltas."""
import hashlib
import json
import math
from pathlib import Path
from statistics import mean

HERE = Path(__file__).resolve().parent
ORDER = "c1 f1 n1 j1 n2 j2 f2 c2 j3 c3 n3 f3".split()


def read(name):
    return json.loads((HERE / name).read_text(encoding="utf-8"))


def check(value, expected):
    if not math.isclose(value, expected, rel_tol=1e-11, abs_tol=1e-10):
        raise ValueError((value, expected))


def measure(rows, expected):
    samples = sorted(value for row in rows for value in row[4:])
    count = len(samples)
    tps = count * 1e9 / sum(row[0] for row in rows)
    cpu = sum(sum(row[1:4]) for row in rows) / count / 1e3
    check(tps, expected["tps"])
    check(cpu, expected["cpu_us"])
    if "latency_ms" in expected:
        latency = expected["latency_ms"]
        check(mean(samples) / 1e6, latency["avg"])
        for key, fraction in (("p50", .50), ("p95", .95), ("p99", .99), ("p999", .999)):
            check(samples[math.ceil(count * fraction) - 1] / 1e6, latency[key])
    return tps, cpu


def main():
    for name, sha in read("manifest.json").items():
        path = (HERE.parent / name).resolve()
        if HERE.parent not in path.parents or hashlib.sha256(path.read_bytes()).hexdigest() != sha:
            raise ValueError(name)
    results = read("results.json")
    rows = {}
    for line in (HERE / "windows.txt").read_text().splitlines():
        arm, window, *data = line.split()
        key = arm, int(window)
        data = list(map(int, data))
        if key in rows or len(data) != 8196 or min(data) < 0 or data[0] <= 0:
            raise ValueError(key)
        rows[key] = data
    if list(rows) != [(arm, w) for arm in ORDER for w in (1, 2)]:
        raise ValueError("Unexpected block order")
    print("arm       TPS   CPU_us/tx    first_TPS   second_TPS")
    for name in ORDER + list("cfnj"):
        expected = results["groups" if len(name) == 1 else "cells"][name]
        samples = [[row for (arm, i), row in rows.items() if arm.startswith(name) and i == w]
                   for w in (1, 2)]
        tps, cpu = measure(samples[0] + samples[1], expected)
        first, second = [measure(batch, window)[0]
                         for batch, window in zip(samples, expected["windows"])]
        print(f"{name:4} {tps:9.2f} {cpu:10.2f} {first:12.2f} {second:12.2f}")
    for key, changes in read("retained.json")["compact_vs_jraft_pct"].items():
        def metrics(arm):
            row = results["groups"][arm] if key == "all" else results["cells"][arm + key]
            return {**row["latency_ms"], "mean": row["latency_ms"]["avg"],
                    "tps": row["tps"], "first": row["windows"][0]["tps"],
                    "second": row["windows"][1]["tps"], "cpu": row["cpu_us"]}
        compact, jraft = metrics("f"), metrics("j")
        for field, value in changes.items():
            check(100 * (compact[field] / jraft[field] - 1), value)
    print("Verified 196608 samples and all compact-to-JRaft differences")


if __name__ == "__main__":
    main()
