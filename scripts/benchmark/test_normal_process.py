"""Compilation parity and default behaviour for the installed voter launcher."""
import unittest

import normal_process


class CompilationTest(unittest.TestCase):
    def test_default_does_not_cap_compilation(self):
        self.assertEqual((), normal_process.COMPILATION["default"])
        normal_process.verify_compilation(normal_process.OPTS, "default")

    def test_c1_requires_the_same_cap_on_every_voter(self):
        flags = [*normal_process.OPTS, "-XX:TieredStopAtLevel=1"]
        normal_process.verify_compilation(flags, "c1")
        for profile, actual in [("c1", normal_process.OPTS), ("default", flags),
                                ("c1", [*flags, "-XX:TieredStopAtLevel=4"]),
                                ("c1", [*flags, "-XX:-TieredCompilation"]),
                                ("default", [*normal_process.OPTS, "-Xint"])]:
            with self.subTest(arguments=actual), self.assertRaises(ValueError):
                normal_process.verify_compilation(actual, profile)
