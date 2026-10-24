#!/usr/bin/env python3
"""Render Current Gate results from the inventory and Gradle JUnit XML reports."""

from __future__ import annotations

import argparse
import json
import re
import xml.etree.ElementTree as ET
from collections import Counter
from datetime import datetime, timezone
from pathlib import Path


ROOT = Path(__file__).resolve().parents[1]
INVENTORY = ROOT / "docs/testing/reference-test-inventory.md"
OUTPUT = ROOT / "docs/testing/gate-results.md"
REVIEW = ROOT / "docs/testing/gate-coverage-review.json"
GATE_ID = re.compile(r"HR-[A-Z]+(?:-[A-Z]+)?-\d+")
TEST_REF = re.compile(r"(?:(\w+Test))?#(\w+)")
CURRENT_TYPES = {"ACTIVE_GATE", "ARCHITECTURE_GATE"}
RESULTS = {"PASS", "FAIL", "MISSING_TEST", "MISCLASSIFIED"}


def inventory_rows() -> list[dict[str, str]]:
    rows = []
    seen = set()
    for line in INVENTORY.read_text().splitlines():
        if not line.startswith("|"):
            continue
        cells = [cell.strip() for cell in line.strip().strip("|").split("|")]
        if len(cells) != 6:
            continue
        match = GATE_ID.search(cells[1])
        if not match:
            continue
        gate = match.group()
        if gate in seen:
            raise ValueError(f"duplicate Gate ID: {gate}")
        seen.add(gate)
        rows.append(dict(zip(("source", "scenario", "requirement", "mapping", "capability", "type"), cells)) | {"id": gate})
    return rows


def reports(reports_root: Path, required_refs: set[tuple[str, str]]) -> dict[tuple[str, str], tuple[str, str]]:
    cases = {}
    report_paths = list(reports_root.glob("hyperraft-*/build/test-results/test/TEST-*.xml"))
    if not report_paths:
        report_paths = list(reports_root.glob("hyperraft-*/test-results/test/TEST-*.xml"))
    for report in report_paths:
        suite = ET.parse(report).getroot()
        for case in suite.findall("testcase"):
            key = (case.attrib["classname"].split(".")[-1], case.attrib["name"].split("(")[0])
            # Unmapped parameterized display names need not be unique across methods.
            if key not in required_refs:
                continue
            failure = case.find("failure")
            if failure is None:
                failure = case.find("error")
            if failure is not None:
                result = "FAIL"
                reason = failure.attrib.get("message", "JUnit failure")
            elif case.find("skipped") is not None:
                result = "FAIL"
                reason = "JUnit test skipped"
            else:
                result = "PASS"
                reason = ""
            if key in cases:
                raise ValueError(f"ambiguous test reference: {key}")
            cases[key] = (result, reason)
    return cases


def refs(mapping: str) -> list[tuple[str, str]]:
    result = []
    current_class = None
    for class_name, method in TEST_REF.findall(mapping):
        if class_name:
            current_class = class_name
        if not current_class:
            raise ValueError(f"test method lacks class: {mapping}")
        result.append((current_class, method))
    return result


def escape(value: str) -> str:
    return value.replace("|", "\\|").replace("\n", " ")


def render(build: str, reports_root: Path, benchmark: str = "NOT RUN") -> str:
    rows = inventory_rows()
    review = json.loads(REVIEW.read_text())
    current = [row for row in rows if row["type"] in CURRENT_TYPES]
    future = [row for row in rows if row["type"] == "FUTURE_GATE"]
    required_refs = {ref for row in current for ref in refs(row["mapping"])}
    cases = reports(reports_root, required_refs)
    if len(current) != 153 or len(future) != 0:
        raise ValueError(f"unexpected inventory size: current={len(current)}, future={len(future)}")
    counts = Counter()
    table = []
    for row in current:
        mapping = row["mapping"]
        test_refs = refs(mapping)
        if mapping.startswith("MISSING") or not test_refs:
            result, reason, gap = "MISSING_TEST", "No executable test is mapped", "Not established"
            executable = "—"
        else:
            missing = [f"{cls}#{method}" for cls, method in test_refs if (cls, method) not in cases]
            failed = [f"{cls}#{method}: {cases[(cls, method)][1]}" for cls, method in test_refs if (cls, method) in cases and cases[(cls, method)][0] != "PASS"]
            executable = "; ".join(f"{cls}#{method}" for cls, method in test_refs)
            if missing:
                result, reason, gap = "MISSING_TEST", "No JUnit result for " + ", ".join(missing), "Not established"
            elif failed:
                result, reason, gap = "FAIL", "; ".join(failed), "Investigate failure before assigning production cause"
            else:
                result, reason, gap = "PASS", "—", "—"
        if row["id"] in review and result == "PASS":
            finding = review[row["id"]]
            result = finding["result"]
            reason = finding["blocking_reason"]
            gap = finding["production_gap"]
        if result not in RESULTS:
            raise AssertionError(result)
        counts[result] += 1
        source = f"{row['source']}: {row['scenario'].split(' — ', 1)[-1]}"
        table.append("| " + " | ".join(map(escape, (
            row["id"], row["requirement"], source, row["type"], executable,
            result, reason, gap))) + " |")
    generated = datetime.now(timezone.utc).strftime("%Y-%m-%d %H:%M UTC")
    return "\n".join([
        "# Current Gate results",
        "",
        f"Generated {generated} by `python3 scripts/generate_gate_results.py` from the inventory and Gradle JUnit XML.",
        f"Final-tree build: {build}. Benchmark: {benchmark}.",
        f"Current Gate totals: {len(current)}; PASS={counts['PASS']}; FAIL={counts['FAIL']}; MISSING_TEST={counts['MISSING_TEST']}; MISCLASSIFIED={counts['MISCLASSIFIED']}.",
        "A PASS means the mapped test methods passed in the available JUnit reports and the coverage review found them adequate for this Gate's stated assertion.",
        "Gate closure requires the mapped tests, coverage review, and final-tree clean build to pass together.",
        "Coverage review may downgrade a green JUnit mapping to FAIL when its scenario does not yet prove the full Gate. This never upgrades a failing or absent JUnit result.",
        "",
        "| Gate ID | Requirement | Source | Type | Executable Test | Current Result | Blocking Reason | Production Gap |",
        "|---|---|---|---|---|---|---|---|",
        *table,
        "",
    ])


def main() -> None:
    parser = argparse.ArgumentParser()
    parser.add_argument("--build", required=True, help="Verified final-tree clean build result")
    parser.add_argument("--reports-root", type=Path, default=ROOT,
                        help="Root containing module build/test-results directories")
    parser.add_argument("--benchmark", default="NOT RUN",
                        help="Actually executed Benchmark scope; defaults to NOT RUN")
    parser.add_argument("--require-pass", action="store_true",
                        help="Exit unsuccessfully if any current gate is not PASS")
    args = parser.parse_args()
    result = render(args.build, args.reports_root, args.benchmark)
    OUTPUT.write_text(result)
    print(OUTPUT)
    if args.require_pass:
        require_pass(result)


def require_pass(result: str) -> None:
    """Reject missing evidence as well as failed or misclassified gates in CI."""
    totals = re.search(r"^Current Gate totals: (\d+); PASS=(\d+); FAIL=(\d+); "
                       r"MISSING_TEST=(\d+); MISCLASSIFIED=(\d+)\.", result, re.M)
    if not totals or int(totals[1]) == 0 or totals[1] != totals[2] or any(
            int(totals[i]) != 0 for i in (3, 4, 5)):
        raise SystemExit("Current gates are not all PASS; inspect the generated report")


if __name__ == "__main__":
    main()
