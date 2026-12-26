#!/usr/bin/env python3
"""Replay the four archived, probe-free comparisons without starting a JVM."""
import hashlib
import json
from pathlib import Path
import subprocess
import sys
import tempfile
from zipfile import ZipFile

HERE = Path(__file__).resolve().parent
ROOT = HERE.parents[3]
EVIDENCE = HERE / "evidence"
ORDERS = {"control": "TJJT", "preload": "MJCCJM", "empty": "CJMMJC", "combined": "CJMMJC"}


def require(condition, label):
    if not condition:
        raise ValueError(label)


def digest(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def main():
    for line in (EVIDENCE / "SHA256SUMS").read_text().splitlines():
        expected, name = line.split("  ")
        require(digest(EVIDENCE / name) == expected, name)
    total = 0
    reference_inputs = None
    with tempfile.TemporaryDirectory() as directory:
        for name, order in ORDERS.items():
            folder = Path(directory) / name
            with ZipFile(EVIDENCE / (name + ".zip")) as archive:
                archive.extractall(directory)
            log = json.loads((folder / "run.json").read_text())
            require("".join(case["variant"] for case in log["plan"]) == order, name)
            profile = "T" if name == "control" else "combined" if name == "combined" else "paced"
            flags = (HERE / (profile + ".args")).read_text().splitlines()
            require(flags == log["variants"]["C"], "unexpected profile")
            if name != "control":
                if reference_inputs is None:
                    reference_inputs = log["inputs"]
                require(reference_inputs == log["inputs"], "input drift between main runs")
            runner = EVIDENCE / ("paired.py" if name == "control" else "paired_native.py")
            require(digest(runner) == log["scriptSha256"], "runner drift")
            require(digest(folder / "source-changes.zip") == log["candidateSourcesSha256"], "source archive")
            require(digest(folder / "summary.json") == digest(EVIDENCE / (name + ".json")), "summary")
            subprocess.run([sys.executable, "-B", str(runner), str(ROOT), str(ROOT),
                            str(folder), "--verify"], check=True)
            total += sum(case["successful"] for case in log["cases"])
    require(total == 40960, "incomplete runs")
    print("Verified", total, "timed requests")


if __name__ == "__main__":
    main()
