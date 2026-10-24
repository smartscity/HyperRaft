"""Ensure exact-bundle upload never retries or claims an unknown outcome passed."""

import hashlib
import json
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile

import upload
from portal import PortalError


class UploadAuditTest(unittest.TestCase):
    def simulate(self, failure=None, mutation=False, validation_failure=None):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            bundle = root / "target/central-publishing/central-bundle.zip"
            bundle.parent.mkdir(parents=True)
            with zipfile.ZipFile(bundle, "w") as archive:
                archive.writestr("artifact.pom", b"verified payload")
            audit_dir = root / "target/release-audit"
            audit_dir.mkdir()
            (audit_dir / "snapshot-qualification.json").write_text('{}')
            env = dict(GITHUB_SHA="a" * 40, RELEASE_TAG="v0.1.0", GITHUB_REF="refs/tags/v0.1.0",
                       GITHUB_RUN_ID="123", GITHUB_RUN_ATTEMPT="1", GITHUB_STEP_SUMMARY=str(root / "summary"))
            verified = dict(bundle_sha256=hashlib.sha256(bundle.read_bytes()).hexdigest(),
                            payload_sha256="payload", artifacts=["hyperraft-parent"], signed_files=1)
            with patch.dict(os.environ, env), patch.object(upload, "ROOT", root), \
                    patch.object(upload.ReleaseProject, "read") as read, \
                    patch.object(upload, "validate_ref"), patch.object(upload, "inspect"), \
                    patch.object(upload, "central_absent"), patch.object(upload, "verify_bundle", return_value=verified), \
                    patch.object(upload, "PortalClient") as client_type:
                read.return_value.version = "0.1.0"
                read.return_value.artifacts = ("hyperraft-parent",)
                client = client_type.return_value
                def send(path, name):
                    self.assertEqual(verified["bundle_sha256"], hashlib.sha256(path.read_bytes()).hexdigest())
                    if failure:
                        raise failure
                    if mutation:
                        path.write_bytes(b"unexpected change")
                    return "11111111-1111-1111-1111-111111111111"
                client.upload.side_effect = send
                client.wait_validated.return_value = {"deploymentState": "VALIDATED"}
                if validation_failure:
                    client.wait_validated.side_effect = validation_failure
                error = None
                try:
                    upload.main()
                except ValueError as caught:
                    error = caught
                client.upload.assert_called_once()
                return json.loads((audit_dir / "deployment.json").read_text()), error

    def test_exact_bundle_is_validated_but_not_published(self):
        audit, error = self.simulate()
        self.assertIsNone(error)
        self.assertEqual("VALIDATED", audit["sonatype_validation"])
        self.assertEqual("USER_MANAGED", audit["publishing_type"])
        self.assertEqual("NOT_REQUESTED", audit["publicly_published"])
        self.assertTrue(audit["matches_preflight"])

    def test_failed_upload_retains_unknown_outcome_without_retry(self):
        audit, error = self.simulate(PortalError("transport timeout"))
        self.assertIsNotNone(error)
        self.assertEqual("UNKNOWN_OUTCOME", audit["upload"])
        self.assertEqual("UNKNOWN", audit["sonatype_validation"])
        self.assertEqual([], audit["deployment_ids"])

    def test_bundle_mutation_cannot_claim_validation(self):
        audit, error = self.simulate(mutation=True)
        self.assertIsNotNone(error)
        self.assertEqual("SUCCESS", audit["upload"])
        self.assertEqual("UNKNOWN", audit["sonatype_validation"])
        self.assertEqual(1, len(audit["deployment_ids"]))

    def test_validation_failure_preserves_received_deployment_id(self):
        audit, error = self.simulate(validation_failure=ValueError("FAILED"))
        self.assertIsNotNone(error)
        self.assertEqual("SUCCESS", audit["upload"])
        self.assertEqual("UNKNOWN", audit["sonatype_validation"])
        self.assertEqual(1, len(audit["deployment_ids"]))
