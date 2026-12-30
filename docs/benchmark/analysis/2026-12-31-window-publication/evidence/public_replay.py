"""Recompute the three paired blocks per group. No connection or dependencies."""
from pathlib import Path
import hashlib
import json
import math
from itertools import accumulate
import statistics

ROOT = Path(__file__).resolve().parent


def read(name):
    return json.loads((ROOT / name).read_text(encoding="utf-8"))


def measure(rows):
    values = sorted(ns for row in rows for ns in row[4:])
    n = len(values)
    elapsed = sum(row[0] for row in rows)
    cpu = sum(sum(row[1:4]) for row in rows)
    result = dict(tps=n * 1e9 / elapsed, cpu=cpu / (n * 1000), avg=statistics.mean(values) / 1e6)
    for i, label in enumerate(("first", "second")):
        result[label] = n * 5e8 / sum(row[0] for row in rows[i::2])
    for label, q in (("p50", .50), ("p95", .95), ("p99", .99), ("p999", .999)):
        result[label] = values[math.ceil(n * q) - 1] / 1e6
    return result


def match(computed, stored):
    for key, value in computed.items():
        if not math.isclose(value, stored[key], abs_tol=1e-8, rel_tol=1e-11):
            raise ValueError((key, value, stored[key]))


def observations():
    rows = {}
    for line in (ROOT / "observations.txt").read_text().splitlines():
        key, window, point, *data = line.split()
        values = list(accumulate(map(int, data)))
        if len(values) != {"1":8192, "2":8000}[point] or values[0] < 0 or values != sorted(values):
            raise ValueError(key)
        current = rows.setdefault(key, [[], []])
        v = current[int(point)-1]
        if int(window) not in (1, 2) or len(v) != (int(window)-1) * len(values):
            raise ValueError(key)
        v.extend(values)
    return rows


def summarize(records, keys):
    result = []
    for i in range(2):
        a = sorted(n for k in keys for n in records[k][i])
        if len(a) != (16384 if i == 0 else 16000) * len(keys):
            raise ValueError(keys)
        result.extend((statistics.mean(a)/1e3, a[math.ceil(.99*len(a))-1]/1e3,
                       a[math.ceil(.999*len(a))-1]/1e3))
    return result


def costs(resources, keys):
    windows = [w for key in keys for w in resources[key]]
    n = len(windows)*8192
    leader = sum(w[0]["processCpuNanos"] for w in windows)
    followers = sum(v["processCpuNanos"] for w in windows for v in w[1:])
    values = [sum(v[k] for w in windows for v in w)
              for k in ("allocatedBytes","linuxIo_wchar","linuxIo_write_bytes","gcMillis")]
    return [leader/(n*1000), followers/(n*1000), *(v/n for v in values[:-1]), values[-1]]


def verify():
    for name, sha in read("manifest.json").items():
        path = (ROOT.parent / name).resolve()
        if ROOT.parent not in path.parents or hashlib.sha256(path.read_bytes()).hexdigest() != sha:
            raise ValueError(name)
    rows = {}
    guard = read("guard.json")
    resources = read("resources.json")
    for line in (ROOT / "windows.txt").read_text().splitlines():
        name, index, *parts = line.split()
        row = list(map(int, parts))
        if len(row) != 8196 or min(row) < 0 or row[0] == 0:
            raise ValueError(name)
        batch = rows.setdefault(name, [])
        if int(index) != len(batch) + 1:
            raise ValueError("window order")
        batch.append(row)
    observations_by_run = observations()
    order = []
    for group in sorted(ROOT.glob("group[1-4].json")):
        evidence = read(group.name)
        order.extend(evidence["order"])
        per_run = {}
        pooled = {}
        for key in evidence["order"]:
            g = guard[key]
            if (len(rows[key]) != 2 or g["pre_psi"][0] >= 3 or g["pre_psi"][1] >= 1
                    or g["load1"] >= 2.5 or g["return_codes"] != [0]*3
                    or g["history"] != [16896]*3 or len(set(g["base"]))!=1 or g["end"] != [g["base"][0]+16384]*3):
                raise ValueError(key)
            if len(resources[key]) != 2:
                raise ValueError(key)
            for w,row in zip(resources[key],rows[key]):
                if (len(w)!=3 or sorted(v["processCpuNanos"] for v in w)!=sorted(row[1:4])
                        or any(v["nanoTime"]<row[0] or min(v.values())<0 for v in w)):
                    raise ValueError(key)
            per_run[key] = measure(rows[key])
            match(per_run[key], evidence["individual"][key])
        def keys(arm):
            return sorted(k for k in per_run if k.split("_")[0] == arm)
        for arm, summary in evidence["pooled"].items():
            if len(keys(arm)) != (2 if group.name == "group4.json" else 3):
                raise ValueError("incomplete blocks")
            pooled[arm] = measure([row for key in keys(arm) for row in rows[key]])
            match(pooled[arm], summary)
            print(arm, "costs", *(f"{x:.2f}" for x in costs(resources, keys(arm))))
            values = summarize(observations_by_run, keys(arm))
            print(arm, "driver intervals (us)", *(f"{x:.2f}" for x in values))
        reference = pooled["baseline"]
        controls = [per_run[k]["tps"] for k in keys("baseline")]
        span = 100*(max(controls)-min(controls))/statistics.mean(controls)
        for arm, decision in evidence["decisions"].items():
            diff = {k:100*(v/reference[k]-1) for k,v in pooled[arm].items()}
            match(diff, decision["delta"])
            match({"noise":span}, decision)
            wins = sum(per_run[k]["tps"] > control for k,control in zip(keys(arm), controls))
            sustained = sum(per_run[k]["second"] > per_run[c]["second"]
                            for k,c in zip(keys(arm), keys("baseline")))
            if sustained != decision["sustained"]:
                raise ValueError(arm)
            passed = (wins == 3 and sustained == 3 and diff["tps"] > max(2, span) and diff["second"] >= 0
                      and max(diff["cpu"],diff["p99"],diff["p999"]) <= 3)
            if decision["wins"] != wins or decision["eligible"] != passed:
                raise ValueError(arm)
            print(arm, f"{pooled[arm]['tps']:.2f}", f"{diff['tps']:+.2f}%", wins, passed)
    if list(rows) != order or list(observations_by_run) != order or set(guard) != set(rows):
        raise ValueError("incomplete or reordered inputs")
    print(len(rows) * 16384, "samples verified")


if __name__ == "__main__":
    verify()
