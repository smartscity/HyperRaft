#!/usr/bin/env python3
"""Offline arithmetic on the retained Quick artifact; never starts a workload."""
import hashlib
import json
from pathlib import Path
import zipfile


def analyze():
    here = Path(__file__).resolve().parent
    artifact = here.parents[1] / "evidence/2026-10-27/quick-raw.zip"
    digest = hashlib.sha256(artifact.read_bytes()).hexdigest()
    assert digest == "49bcf05e71d80a0153f4e7c824fa20546c785bedb960972763263f8c3c0dadf1"
    with zipfile.ZipFile(artifact) as archive:
        raw_path, = [n for n in archive.namelist() if n.endswith("/raw/quick-1.json")]
        raw = json.loads(archive.read(raw_path))
        env_path = raw_path.rsplit("/raw/", 1)[0] + "/environment.json"
        env = json.loads(archive.read(env_path))
        names = archive.namelist()
    assert env["gitCommit"] == "f6ecd132c130118c6af38c0f47a9f38c36614871"
    assert raw["valid"] and raw["failed"] == 0
    buckets = raw["latencyBuckets"]
    count = sum(b["count"] for b in buckets)
    assert count == raw["submitted"] == raw["succeeded"] == 20286
    assert sum(w["successful"] for w in raw["windows"]) == count

    def bounds(bucket):
        # These captured buckets all have power >= 7, as in LatencyHistogram.
        power, fraction = divmod(bucket["index"], 128)
        assert power >= 7
        width = (1 << power) // 128
        lower = (1 << power) + fraction * width
        assert lower == bucket["lowerBoundNanos"]
        return lower, lower + width  # Upper bound is exclusive.

    for key, percentile in [("p50Nanos", 50), ("p90Nanos", 90),
                            ("p95Nanos", 95), ("p99Nanos", 99), ("p999Nanos", 99.9)]:
        from math import ceil
        rank = ceil(count * percentile / 100)
        seen = 0
        for bucket in buckets:
            seen += bucket["count"]
            if seen >= rank:
                assert bounds(bucket)[0] == raw[key]
                break
    assert bounds(buckets[-1])[0] <= raw["maxNanos"] < bounds(buckets[-1])[1]
    lower_sum = sum(bounds(b)[0] * b["count"] for b in buckets)
    upper_sum = sum(bounds(b)[1] * b["count"] for b in buckets)
    # No bucket crosses 25 ms, so this threshold count is exact.
    assert not any(lo < 25_000_000 < hi for lo, hi in map(bounds, buckets))
    tails = [b for b in buckets if bounds(b)[0] >= 25_000_000]
    tail_count = sum(b["count"] for b in tails)
    tail_lower = sum(bounds(b)[0] * b["count"] for b in tails)
    tail_upper = sum(bounds(b)[1] * b["count"] for b in tails)
    regular_count = count - tail_count
    regular_lower = lower_sum - tail_lower
    regular_upper = upper_sum - tail_upper
    elapsed = raw["elapsedNanos"]
    assert abs(count * 1e9 / elapsed - raw["successfulTps"]) < 1e-9
    derived = {
        "sourceCommit": env["gitCommit"], "runId": 40450313597,
        "artifactSha256": digest, "rawPath": raw_path,
        "analysisOnly": True, "newBenchmarkRun": False,
        "upperBoundsExclusive": True,
        "requests": count, "elapsedSeconds": elapsed / 1e9,
        "tps": raw["successfulTps"],
        "meanLatencyMsBounds": [lower_sum / count / 1e6, upper_sum / count / 1e6],
        "meanTimedRequestsInFlightBounds": [lower_sum / elapsed, upper_sum / elapsed],
        "eightSlotsDividedByTpsMs": 8000 / raw["successfulTps"],
        "tailAtLeast25ms": {
            "count": tail_count, "percentOfRequests": tail_count * 100 / count,
            "sumRequestSecondsBounds": [tail_lower / 1e9, tail_upper / 1e9],
            "percentOfSummedLatencyBounds": [
                100 * tail_lower / (tail_lower + regular_upper),
                100 * tail_upper / (tail_upper + regular_lower)],
            "buckets": [{"lowerMs": bounds(b)[0] / 1e6,
                         "upperMsExclusive": bounds(b)[1] / 1e6,
                         "count": b["count"]} for b in tails],
            "exactMaxMs": raw["maxNanos"] / 1e6,
            "requestIdentityAndTime": "NOT_CAPTURED",
        },
        "remainingRequestsMeanMsBounds": [regular_lower / regular_count / 1e6,
                                           regular_upper / regular_count / 1e6],
        "cpuPercentOfAvailableProcessors": raw["processCpuPercent"],
        "averageCpuCoreEquivalents": raw["processCpuPercent"] * env["cpuCores"] / 100,
        "gcCount": raw["gcCount"], "gcTotalMs": raw["gcPauseMillis"],
        "gcMaxMs": raw["gcPauseMaxMillis"],
        "physicalObservation": env["physicalObservation"],
        "jfrFiles": [n for n in names if n.endswith(".jfr")],
        "prometheusFiles": [n for n in names if n.endswith(".prom")],
        "windowsByRequestStartNotCompletion": raw["windows"],
    }
    (here / "quick-analysis.json").write_text(json.dumps(derived, indent=2) + "\n")
    print(json.dumps(derived, indent=2))


if __name__ == "__main__":
    analyze()
