#!/usr/bin/env python3
"""Validate dashboard structure and PromQL identities against the metric catalog."""

import argparse
import json
import re
import subprocess
import sys
from pathlib import Path


ROOT = Path(__file__).resolve().parents[2]
DASHBOARDS = ROOT / "deploy/grafana/dashboards"
CATALOG = ROOT / "hyperraft-observability/src/main/resources/metric-catalog.json"
EXPECTED = {
    "overview", "consensus", "replication", "runtime-queues", "storage",
    "state-read", "snapshot-recovery", "transport-aeron", "sinks", "jvm-system",
}
RECORDINGS = set(re.findall(
    r"^\s*- record:\s*(hyperraft:[a-z0-9_:]+)\s*$",
    (ROOT / "deploy/prometheus/rules/hyperraft-recording-rules.yml").read_text(),
    re.MULTILINE))
JVM = {
    "jvm_memory_used_bytes": ("GAUGE", {"area", "id"}),
    "jvm_gc_pause_seconds_sum": ("COUNTER", {"action", "cause"}),
    "jvm_gc_pause_seconds_count": ("COUNTER", {"action", "cause"}),
    "jvm_threads_live_threads": ("GAUGE", set()),
    "process_cpu_usage": ("GAUGE", set()),
}
METRIC = re.compile(r"\b(?:hyperraft[_:][a-z0-9_:]+|jvm_[a-z0-9_]+|process_[a-z0-9_]+)\b")
SELECTOR = re.compile(r"\b((?:hyperraft|jvm|process)[_:][a-z0-9_:]+)\{([^}]*)\}")
LABEL = re.compile(r"([a-z_]+)\s*=~?\s*\"[^\"]*\"")
RATE = re.compile(r"\brate\(\s*((?:hyperraft|jvm|process)[_:][a-z0-9_:]+)")


def descriptor(name, catalog):
    if name in RECORDINGS:
        return "GAUGE", {"cluster_id", "node_id"}
    if name in JVM:
        kind, labels = JVM[name]
        return kind, {"cluster_id", "node_id", *labels}
    suffix = next((suffix for suffix in ("_bucket", "_sum", "_count") if name.endswith(suffix)), None)
    base = name[:-len(suffix)] if suffix else name
    if base not in catalog:
        raise ValueError(f"unknown metric {name}")
    metric = catalog[base]
    if metric["tier"] != "B" and metric["id"] not in EMITTED_IDS:
        raise ValueError(f"declared but never registered by production code: {name}")
    kind = metric["kind"]
    if suffix and kind != "HISTOGRAM":
        raise ValueError(f"{name} uses a histogram suffix on {kind}")
    if suffix == "_bucket":
        labels = {"le"}
    else:
        labels = set()
    return kind if suffix is None else "COUNTER", {"cluster_id", "node_id", *metric["labels"], *labels}


def validate_expr(expr, catalog):
    if not expr or "${DS_PROMETHEUS}" in expr:
        raise ValueError("empty query or hardcoded datasource")
    for name in METRIC.findall(expr):
        descriptor(name, catalog)
    for name, text in SELECTOR.findall(expr):
        _, labels = descriptor(name, catalog)
        unknown = set(LABEL.findall(text)) - labels
        if unknown:
            raise ValueError(f"{name} has unknown labels {sorted(unknown)}")
    for name in RATE.findall(expr):
        kind, _ = descriptor(name, catalog)
        if kind not in {"COUNTER", "HISTOGRAM"}:
            raise ValueError(f"rate() applied to {kind} {name}")
    for name in re.findall(r"histogram_quantile\([^,]+,.*?rate\(\s*([a-z0-9_]+)", expr):
        if not name.endswith("_bucket"):
            raise ValueError(f"histogram_quantile needs a bucket series: {name}")


def validate(path, catalog, seen):
    doc = json.loads(path.read_text())
    uid = doc["uid"]
    if uid in seen or uid != path.stem or not re.fullmatch(r"[A-Za-z0-9_-]{8,40}", uid):
        raise ValueError(f"invalid or duplicate UID: {uid}")
    seen.add(uid)
    if not doc["title"] or "HyperRaft" not in doc["tags"] or not doc["refresh"] or not doc["time"]:
        raise ValueError(f"incomplete dashboard {path}")
    variables = {item["name"]: item for item in doc["templating"]["list"]}
    if set(variables) != {"datasource", "cluster", "node", "group"}:
        raise ValueError(f"incomplete template variables {path}")
    if variables["datasource"]["type"] != "datasource":
        raise ValueError(f"datasource variable must be typed {path}")
    for name in ("cluster", "node", "group"):
        item = variables[name]
        if item["datasource"] != {"type": "prometheus", "uid": "${datasource}"}:
            raise ValueError(f"hardcoded datasource in {name}")
        validate_expr(item["query"]["query"], catalog)
    if len(doc["panels"]) < 3:
        raise ValueError(f"dashboard has too few panels: {path}")
    panel_ids = set()
    for item in doc["panels"]:
        if not item["title"] or item["id"] in panel_ids:
            raise ValueError(f"invalid panel title or ID in {path}")
        panel_ids.add(item["id"])
        if item["type"] == "text":
            if not item["options"]["content"]:
                raise ValueError(f"empty text panel in {path}")
            continue
        if item["datasource"] != {"type": "prometheus", "uid": "${datasource}"}:
            raise ValueError(f"hardcoded datasource in {path}")
        if not item["fieldConfig"]["defaults"]["unit"]:
            raise ValueError(f"missing unit in {path}")
        for target in item["targets"]:
            if not target["legendFormat"]:
                raise ValueError(f"missing legend in {path}")
            validate_expr(target["expr"], catalog)


def validate_promql(paths, executable):
    """Parse panel expressions and Grafana variable selectors with official promtool."""
    expressions = set()
    for path in paths:
        doc = json.loads(path.read_text())
        for panel in doc["panels"]:
            expressions.update(target["expr"] for target in panel.get("targets", []))
        for variable in doc["templating"]["list"]:
            if variable["type"] == "datasource":
                continue
            query = variable["query"]["query"]
            selector = re.fullmatch(r"label_values\((.*),\s*[a-z_]+\)", query)
            if not selector:
                raise ValueError(f"unsupported Grafana variable query: {query}")
            expressions.add(selector.group(1))
    for expression in sorted(expressions):
        query = expression.replace("$__rate_interval", "5m")
        for variable in ("cluster", "node", "group"):
            query = query.replace(f"${variable}", ".*")
        if "$" in query:
            raise ValueError(f"unresolved Grafana variable: {expression}")
        result = subprocess.run([executable, "--experimental", "promql", "format", query],
                                capture_output=True, text=True, timeout=10)
        if result.returncode:
            raise ValueError(f"PromQL parse failed: {expression}\n{result.stderr}")
    print(f"Parsed {len(expressions)} distinct dashboard expressions/selectors with promtool")


def main():
    global EMITTED_IDS
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--promtool", help="also parse expressions using this promtool executable")
    args = parser.parse_args()
    catalog = {item["name"]: item for item in json.loads(CATALOG.read_text())["metrics"]}
    EMITTED_IDS = set()
    for source in ROOT.glob("hyperraft-*/src/main/java/**/*.java"):
        EMITTED_IDS.update(re.findall(r"MetricId\.([A-Z][A-Z0-9_]+)", source.read_text()))
    paths = sorted(DASHBOARDS.glob("hyperraft-*.json"))
    if {path.stem.removeprefix("hyperraft-") for path in paths} != EXPECTED:
        raise ValueError("required dashboard files missing or unexpected dashboards present")
    seen = set()
    for path in paths:
        validate(path, catalog, seen)
    print(f"Validated {len(paths)} Grafana dashboards and {sum(len(json.loads(p.read_text())['panels']) for p in paths)} panels")
    if args.promtool:
        validate_promql(paths, args.promtool)


if __name__ == "__main__":
    try:
        main()
    except (ValueError, KeyError, json.JSONDecodeError, OSError, subprocess.SubprocessError) as error:
        print(f"Dashboard validation failed: {error}", file=sys.stderr)
        sys.exit(1)
