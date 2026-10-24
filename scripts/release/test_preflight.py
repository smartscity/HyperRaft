"""Regression tests for fail-closed release boundaries; no real service writes."""

from dataclasses import replace
from pathlib import Path
import shutil
import tempfile
import unittest
from unittest.mock import patch
import urllib.error
import zipfile

from preflight import ROOT, central_absent, test_evidence, validate_ref, verify_bundle
from release_model import ReleaseProject


class ReleasePolicyTest(unittest.TestCase):
    def setUp(self):
        self.project = replace(ReleaseProject.read(ROOT), version="1.2.3")

    def test_only_exact_release_versions_and_tags(self):
        self.project.validate_tag("v1.2.3")
        for version in ("1.2.3-SNAPSHOT", "1.2.3-rc1", "01.2.3", "1.2", "1.2.3+meta"):
            with self.subTest(version=version), self.assertRaises(ValueError):
                replace(self.project, version=version).validate_tag("v" + version)
        for tag in ("v1.2.4", "1.2.3", "v1.2.3;echo injected", "v1.2.3\n"):
            with self.subTest(tag=tag), self.assertRaises(ValueError):
                self.project.validate_tag(tag)

    def test_all_published_coordinates_must_be_absent(self):
        urls = []
        def missing(request, timeout):
            urls.append(request.full_url)
            raise urllib.error.HTTPError(request.full_url, 404, "Not Found", {}, None)
        central_absent(self.project, missing)
        self.assertEqual(15, len(urls))
        self.assertTrue(all("/com/smartscity/" in url for url in urls))
        self.assertFalse(any("integration-test" in url or "control-app" in url for url in urls))

    def test_http_errors_never_mean_version_available(self):
        for code in (401, 403, 429, 500, 503):
            def denied(request, timeout):
                raise urllib.error.HTTPError(request.full_url, code, "Denied", {}, None)
            with self.subTest(code=code), self.assertRaises(ValueError):
                central_absent(self.project, denied)

    def test_published_version_is_rejected(self):
        class Exists:
            status = 200
            def __enter__(self):
                return self
            def __exit__(self, *args):
                pass
        with self.assertRaisesRegex(ValueError, "already published"):
            central_absent(self.project, lambda *args, **kwargs: Exists())

    def test_timeout_is_not_absence(self):
        with self.assertRaises(TimeoutError):
            central_absent(self.project, lambda *args, **kwargs: (_ for _ in ()).throw(TimeoutError()))

    def test_dispatch_from_branch_is_rejected(self):
        with self.assertRaisesRegex(ValueError, "TAG"), patch("preflight.git") as git:
            validate_ref(self.project, "v1.2.3", "a" * 40, "refs/heads/main")
        git.assert_not_called()

    def test_retargeted_tag_is_rejected(self):
        with patch("preflight.git", side_effect=["a" * 40, "b" * 40]):
            with self.assertRaisesRegex(ValueError, "Tag no longer"):
                validate_ref(self.project, "v1.2.3", "a" * 40, "refs/tags/v1.2.3")

    def test_dependency_drift_is_rejected(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            for source in [ROOT / "pom.xml", ROOT / "LICENSE", ROOT / "settings.gradle.kts", ROOT / "build.gradle.kts"]:
                shutil.copyfile(source, root / source.name)
            for name in self.project.modules:
                (root / name).mkdir()
                for filename in ("pom.xml", "build.gradle.kts"):
                    shutil.copyfile(ROOT / name / filename, root / name / filename)
            project = ReleaseProject.read(root)
            project.check_gradle_parity()
            path = root / "hyperraft-tools/pom.xml"
            path.write_text(path.read_text().replace("4.0.0</version>", "4.0.1</version>"))
            with self.assertRaisesRegex(ValueError, "Dependency drift"):
                project.check_gradle_parity()

    def test_missing_acceptance_reports_are_rejected(self):
        with tempfile.TemporaryDirectory() as directory, patch("preflight.ROOT", Path(directory)):
            with self.assertRaisesRegex(ValueError, "Missing executable acceptance"):
                test_evidence(self.project, Path(directory))

    def test_missing_signature_and_unexpected_artifact_are_rejected(self):
        for files in ({self.project.artifact_path("hyperraft-core"): b"pom"},
                      {"../../outside": b"unsafe"}, {"hyperraft-benchmark.jar": b"unwanted"}):
            with self.subTest(files=files), tempfile.TemporaryDirectory() as directory:
                path = Path(directory) / "bundle.zip"
                with zipfile.ZipFile(path, "w") as bundle:
                    for name, data in files.items():
                        bundle.writestr(name, data)
                with self.assertRaisesRegex(ValueError, "Unexpected bundle contents"):
                    verify_bundle(self.project, path, False)


if __name__ == "__main__":
    unittest.main()
