"""Persisted scheduling plans; this module never generates business requests."""
from __future__ import annotations

import hashlib
import json
import re
from pathlib import Path

SCENARIO_KEYS = {"name", "nodes", "groups", "payloadBytes", "clients", "inflight",
                 "mode", "targetTps", "hotPercent", "stripes", "warmupSeconds",
                 "measureSeconds", "iterations"}


def digest(value):
    return hashlib.sha256(json.dumps(value, sort_keys=True, separators=(",", ":"),
                                     allow_nan=False).encode()).hexdigest()


def read_json(path):
    return json.loads(Path(path).read_text(), parse_constant=lambda value: (_ for _ in ()).throw(
        ValueError(f"non-finite JSON number: {value}")))


def write_json(path, value):
    path = Path(path)
    path.parent.mkdir(parents=True, exist_ok=True)
    temporary = path.with_suffix(path.suffix + ".tmp")
    temporary.write_text(json.dumps(value, indent=2, sort_keys=True, allow_nan=False) + "\n")
    temporary.replace(path)


def validate_scenario(s):
    if set(s) != SCENARIO_KEYS:
        raise ValueError(f"unknown/missing scenario fields: {set(s) ^ SCENARIO_KEYS}")
    if not isinstance(s["name"], str) or not re.fullmatch(r"[A-Za-z0-9_-]{1,80}", s["name"]):
        raise ValueError("invalid scenario name")
    for key in SCENARIO_KEYS - {"name", "mode"}:
        if type(s[key]) is not int:
            raise ValueError(f"{key} must be an integer")
    bounds = {"nodes": (3, 5), "groups": (1, 100), "payloadBytes": (12, 16384),
              "clients": (1, 64), "inflight": (1, 512), "targetTps": (0, 1000000),
              "hotPercent": (0, 100), "stripes": (1, 16), "warmupSeconds": (0, 600),
              "measureSeconds": (1, 7200), "iterations": (1, 10)}
    for key, (low, high) in bounds.items():
        if not low <= s[key] <= high:
            raise ValueError(f"{key} outside phase-1 resource bounds {low}..{high}")
    if s["nodes"] not in (3, 5) or s["mode"] not in ("CLOSED", "OPEN"):
        raise ValueError("unsupported replica count or load mode")
    if (s["mode"] == "OPEN") != (s["targetTps"] > 0):
        raise ValueError("OPEN requires targetTps > 0; CLOSED requires zero")
    if s["measureSeconds"] * s["targetTps"] > 1000000000:
        raise ValueError("scheduled request budget exceeded")


def make_plan(suite_path, shards=1):
    suite = read_json(suite_path)
    if set(suite) != {"schemaVersion", "name", "defaults", "scenarios"} or suite["schemaVersion"] != 1:
        raise ValueError("unsupported suite schema")
    if not 1 <= shards <= 32:
        raise ValueError("shards must be 1..32")
    cases, names = [], set()
    for override in suite["scenarios"]:
        scenario = suite["defaults"] | override
        validate_scenario(scenario)
        if scenario["name"] in names:
            raise ValueError("duplicate scenario name")
        names.add(scenario["name"])
        for iteration in range(1, scenario["iterations"] + 1):
            properties = scenario | {"iteration": iteration}
            cases.append({"id": f'{scenario["name"]}-r{iteration}', "properties": properties,
                          "timeoutSeconds": scenario["warmupSeconds"] + scenario["measureSeconds"] + 420})
    if not cases:
        raise ValueError("empty suite")
    identity = {"schemaVersion": 1, "suite": suite["name"], "cases": cases, "shards": shards}
    return identity | {"planDigest": digest(identity)}


def selected_cases(plan, shard):
    if not 0 <= shard < plan["shards"]:
        raise ValueError("shard index outside plan")
    # Repetitions stay together; a scenario is the independently rerunnable shard unit.
    names = list(dict.fromkeys(c["properties"]["name"] for c in plan["cases"]))
    return [c for c in plan["cases"] if names.index(c["properties"]["name"]) % plan["shards"] == shard]


def budget(plan):
    timed = sum(c["properties"]["warmupSeconds"] + c["properties"]["measureSeconds"]
                for c in plan["cases"])
    return {"iterations": len(plan["cases"]), "timedSeconds": timed,
            "maximumSerialSeconds": sum(c["timeoutSeconds"] for c in plan["cases"]),
            "shards": plan["shards"]}
