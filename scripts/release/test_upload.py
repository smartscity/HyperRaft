"""Exercise upload outcome/audit boundaries without networking or real credentials."""

import json
import os
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import upload


class UploadAuditTest(unittest.TestCase):
    def simulate(self, code, after=None):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            settings = root / "scripts/release/settings.xml"
            settings.parent.mkdir(parents=True)
            settings.write_text("<settings/>")
            environment = {
                "RELEASE_TAG": "v1.2.3", "GITHUB_REF": "refs/tags/v1.2.3", "GITHUB_SHA": "a" * 40,
                "RUNNER_TEMP": directory, "GITHUB_STEP_SUMMARY": str(root / "summary.md"),
                "CENTRAL_USERNAME": "unusable-test-user", "CENTRAL_PASSWORD": "11111111-1111-1111-1111-111111111111",
                "MAVEN_GPG_PASSPHRASE": "unusable-test-passphrase",
            }
            def run(command, cwd, stdout, stderr):
                self.assertIn("-Dcentral.skipUpload=false", command)
                secret_names = ("CENTRAL_USERNAME", "CENTRAL_PASSWORD", "MAVEN_GPG_PASSPHRASE")
                self.assertFalse(any(environment[name] in argument for name in secret_names for argument in command))
                stdout.write("Deployment 22222222-2222-2222-2222-222222222222 uploaded\n")
                stdout.write("deployment diagnostic 11111111-1111-1111-1111-111111111111\n")
                return subprocess.CompletedProcess(command, code)
            before = {"bundle_sha256": "old-signature-time", "payload_sha256": "same-bytes"}
            if after is None:
                after = {"bundle_sha256": "new-signature-time", "payload_sha256": "same-bytes"}
            error = None
            with patch.dict(os.environ, environment), patch.object(upload, "ROOT", root), \
                    patch.object(upload.ReleaseProject, "read") as read, \
                    patch.object(upload, "validate_ref"), patch.object(upload, "central_absent"), \
                    patch.object(upload, "verify_bundle", side_effect=[before, after]), \
                    patch.object(upload.subprocess, "run", side_effect=run):
                read.return_value.version = "1.2.3"
                try:
                    upload.main()
                except ValueError as caught:
                    error = caught
            audit = json.loads((root / "target/release-audit/deployment.json").read_text())
            self.assertFalse(list(root.glob("hyperraft-upload-*")), "Temporary credential-bearing logs must be deleted")
            self.assertNotIn(environment["CENTRAL_PASSWORD"], json.dumps(audit))
            self.assertEqual(["22222222-2222-2222-2222-222222222222"], audit["deployment_ids"])
            return audit, error

    def test_resigning_same_payload_remains_validated_not_published(self):
        audit, error = self.simulate(0)
        self.assertIsNone(error)
        self.assertEqual("VALIDATED", audit["sonatype_validation"])
        self.assertEqual("NOT_REQUESTED", audit["publicly_published"])
        self.assertTrue(audit["matches_preflight"])

    def test_failed_call_preserves_unknown_upload_outcome(self):
        audit, error = self.simulate(1)
        self.assertIsNotNone(error)
        self.assertEqual("UNKNOWN_OUTCOME", audit["upload"])
        self.assertEqual("UNKNOWN", audit["sonatype_validation"])

    def test_payload_drift_is_recorded_and_fails(self):
        audit, error = self.simulate(0, {"bundle_sha256": "changed", "payload_sha256": "different-bytes"})
        self.assertIsNotNone(error)
        self.assertFalse(audit["matches_preflight"])

    def test_bad_signature_after_upload_still_preserves_deployment_audit(self):
        audit, error = self.simulate(0, ValueError("invalid signature"))
        self.assertIsNotNone(error)
        self.assertEqual("SUCCESS", audit["upload"])
        self.assertEqual("FAIL", audit["artifact_verification"])


if __name__ == "__main__":
    unittest.main()
