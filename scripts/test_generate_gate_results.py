"""Regression checks for the Current Gate report's JUnit evidence boundary."""

import tempfile
import unittest
from pathlib import Path

from generate_gate_results import reports, require_pass


class GateReportEvidenceTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory(prefix="hyperraft-gate-report-")
        self.addCleanup(self.temporary.cleanup)
        self.root = Path(self.temporary.name)
        self.report = self.root / "hyperraft-fixture/build/test-results/test/TEST-fixture.xml"
        self.report.parent.mkdir(parents=True)
        self.required = {("GateTest", "required")}

    def write_cases(self, cases):
        self.report.write_text("<testsuite>" + cases + "</testsuite>")

    def test_unmapped_duplicate_names_do_not_obscure_gate(self):
        required = '<testcase classname="example.GateTest" name="required()"/>'
        unrelated = '<testcase classname="example.UnmappedTest" name="[1] RECORD"/>'
        self.write_cases(required + unrelated + unrelated)
        self.assertEqual({("GateTest", "required"): ("PASS", "")},
                         reports(self.root, self.required))

    def test_duplicate_mapped_reference_is_rejected(self):
        required = '<testcase classname="example.GateTest" name="required()"/>'
        self.write_cases(required + required)
        with self.assertRaisesRegex(ValueError, "ambiguous test reference"):
            reports(self.root, self.required)

    def test_mapped_failures_and_errors_remain_failed(self):
        for result in ("failure", "error"):
            with self.subTest(result=result):
                self.write_cases('<testcase classname="example.GateTest" name="required()">'
                                 f'<{result} message="broken"/></testcase>')
                self.assertEqual(("FAIL", "broken"),
                                 reports(self.root, self.required)[("GateTest", "required")])

    def test_skipped_mapped_test_remains_failed(self):
        self.write_cases('<testcase classname="example.GateTest" name="required()">'
                         '<skipped/></testcase>')
        self.assertEqual(("FAIL", "JUnit test skipped"),
                         reports(self.root, self.required)[("GateTest", "required")])

    def test_missing_mapped_test_remains_absent(self):
        self.write_cases('<testcase classname="example.UnmappedTest" name="required()"/>')
        self.assertEqual({}, reports(self.root, self.required))

    def test_ci_rejects_missing_failed_and_inconsistent_gate_totals(self):
        require_pass('Current Gate totals: 153; PASS=153; FAIL=0; MISSING_TEST=0; MISCLASSIFIED=0.')
        for totals in ('', '0; PASS=0; FAIL=0; MISSING_TEST=0; MISCLASSIFIED=0.',
                       '153; PASS=152; FAIL=1; MISSING_TEST=0; MISCLASSIFIED=0.',
                       '153; PASS=152; FAIL=0; MISSING_TEST=1; MISCLASSIFIED=0.',
                       '153; PASS=152; FAIL=0; MISSING_TEST=0; MISCLASSIFIED=1.',
                       '153; PASS=152; FAIL=0; MISSING_TEST=0; MISCLASSIFIED=0.'):
            with self.subTest(totals=totals), self.assertRaises(SystemExit):
                require_pass('Current Gate totals: ' + totals)


if __name__ == "__main__":
    unittest.main()
