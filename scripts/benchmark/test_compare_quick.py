"""Synthetic comparison-policy tests, never performance measurements."""
import copy
import tempfile
import unittest
from pathlib import Path

from compare_quick import paired_report
from test_platform import summary


class PairedSmokeTest(unittest.TestCase):
    def runs(self):
        result = {engine: summary(1) for engine in ("hyperraft", "jraft")}
        for engine, run in result.items():
            run["environment"]["engine"] = engine
            run["environment"]["clientTransport"] = engine + "-native"
        return result

    def report(self, runs):
        with tempfile.TemporaryDirectory() as directory:
            return paired_report(runs, Path(directory))

    def test_matched_native_pair_never_claims_formal_comparability(self):
        report = self.report(self.runs())
        self.assertEqual("SMOKE_VALID", report["status"])
        self.assertEqual("NOT_COMPARABLE", report["formalComparison"])

    def test_different_host_or_source_or_load_is_rejected(self):
        for change in ("host", "source", "load"):
            runs = self.runs()
            if change == "host":
                runs["jraft"]["environment"]["cpuModel"] = "other-host"
            elif change == "source":
                runs["jraft"]["source"] = {"commit": "other"}
            else:
                runs["jraft"]["plan"] = copy.deepcopy(runs["jraft"]["plan"])
                runs["jraft"]["plan"]["cases"][0]["properties"]["inflight"] = 32
            self.assertEqual("INVALID", self.report(runs)["status"])

    def test_missing_invalid_or_mislabelled_measurements_are_rejected(self):
        for field, value in (("status", "INCOMPLETE"), ("performanceStatus", "HAS_INVALID_SAMPLES")):
            runs = self.runs()
            runs["jraft"][field] = value
            self.assertEqual("INVALID", self.report(runs)["status"])
        runs = self.runs()
        runs["jraft"]["environment"]["engine"] = "hyperraft"
        self.assertEqual("INVALID", self.report(runs)["status"])


if __name__ == "__main__":
    unittest.main()
