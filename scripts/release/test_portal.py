"""Portal state, origin, redaction and staged-consumer boundary regression tests."""

import hashlib
import os
import shutil
from pathlib import Path
import tempfile
import unittest
from unittest.mock import Mock, patch
import urllib.error

from portal import NoRedirect, PortalClient, PortalError, normalized_purls
from preflight import ROOT
from qualification import FINGERPRINT
from release_model import ReleaseProject
from staged_consumer import StagedRepository, verify_deployment


ID = "11111111-1111-1111-1111-111111111111"


class PortalTest(unittest.TestCase):
    def client(self):
        with patch.dict(os.environ, CENTRAL_USERNAME="test-user", CENTRAL_PASSWORD="test-secret"):
            return PortalClient()

    def test_upload_is_user_managed_multipart_and_called_once(self):
        client = self.client()
        with tempfile.TemporaryDirectory() as directory:
            path = Path(directory) / "bundle.zip"
            path.write_bytes(b"exact verified zip")
            with patch.object(client, "_request", return_value=ID.encode()) as request:
                self.assertEqual(ID, client.upload(path, "HyperRaft-0.1.0-a-123"))
                request.assert_called_once()
                args = request.call_args.args
                self.assertIn("publishingType=USER_MANAGED", args[0])
                self.assertEqual("POST", args[1])
                self.assertIn(b"exact verified zip", args[2])
                self.assertNotIn("AUTOMATIC", args[0])

    def test_failures_are_redacted_and_redirects_not_followed(self):
        client = self.client()
        error = urllib.error.HTTPError("https://central.sonatype.com", 401, "secret-body", {}, None)
        with patch.object(client._opener, "open", side_effect=error), self.assertRaises(PortalError) as raised:
            client.status(ID)
        self.assertNotIn("secret", str(raised.exception))
        self.assertIsNone(NoRedirect().redirect_request(None, None, 302, None, {}, "https://evil.invalid"))

    def test_wrong_deployment_identifier_and_path_rejected(self):
        client = self.client()
        for bad in ("../publish", "https://evil.invalid", "x"):
            with self.subTest(bad=bad), self.assertRaises(ValueError):
                client.download(ID, bad)
            with self.assertRaises(ValueError):
                StagedRepository(bad)
        with patch.object(client, "_request", return_value=b'{"deploymentId":"other"}'), self.assertRaises(ValueError):
            client.status(ID)

    def test_validation_is_bounded_and_never_accepts_publishing_states(self):
        client = self.client()
        for state in ("PENDING", "VALIDATING", "FAILED", "PUBLISHED", "PUBLISHING", "UNKNOWN"):
            with self.subTest(state=state), patch.object(client, "status", return_value={"deploymentState": state}), self.assertRaises(ValueError):
                client.wait_validated(ID, ["expected"], timeout=0)
        with patch.object(client, "status", return_value={"deploymentState": "VALIDATED", "purls": ["wrong"]}), self.assertRaises(ValueError):
            client.wait_validated(ID, ["expected"], timeout=0)
        with patch.object(client, "status", return_value={"deploymentState": "VALIDATED", "purls": ["expected"]}):
            self.assertEqual("VALIDATED", client.wait_validated(ID, ["expected"], timeout=0)["deploymentState"])

    def test_staging_repository_uses_env_header_without_storing_secret(self):
        repository = StagedRepository(ID)
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            shutil.copytree(ROOT / "scripts/release/consumer", root, dirs_exist_ok=True)
            for name in ("pom.xml", "build.gradle.kts"):
                path = root / name
                path.write_text(path.read_text().replace("SNAPSHOT_VERSION", "0.1.0"))
            repository.configure(root)
            repository.configure_settings(root / "settings.xml")
            text = "".join(path.read_text() for path in root.iterdir() if path.is_file())
            self.assertIn("${env.CENTRAL_BEARER}", text)
            self.assertIn('System.getenv("CENTRAL_BEARER")', text)
            self.assertIn(repository.url, text)
            self.assertNotIn("test-secret", text)
            self.assertNotIn("snapshotsOnly", text)
            java = (root / "src/main/java/example/SnapshotConsumer.java").read_text()
            self.assertIn('!source.endsWith("-0.1.0.jar")', java)
            self.assertNotIn('!source.contains("SNAPSHOT")', java)
            self.assertIn('SNAPSHOT_CONSUMER_PASS:', java)

    def test_staged_manifest_must_be_complete_before_network(self):
        client = Mock()
        project = ReleaseProject.read(ROOT)
        audit = dict(upload="SUCCESS", sonatype_validation="VALIDATED", publishing_type="USER_MANAGED",
                     publicly_published="NOT_REQUESTED", fingerprint=FINGERPRINT,
                     artifacts=list(project.artifacts), deployment_ids=[ID], files={})
        with self.assertRaises(ValueError):
            verify_deployment(client, project, audit, Path("unused"))
        client.download.assert_not_called()

    def test_remote_byte_mismatch_never_reaches_signature_verification(self):
        client = Mock()
        project = ReleaseProject.read(ROOT)
        files = {}
        for name in project.payload_files():
            for suffix in ("", ".asc", ".md5", ".sha1"):
                files[name + suffix] = hashlib.sha256(b"expected").hexdigest()
        audit = dict(upload="SUCCESS", sonatype_validation="VALIDATED", publishing_type="USER_MANAGED",
                     publicly_published="NOT_REQUESTED", fingerprint=FINGERPRINT,
                     artifacts=list(project.artifacts), deployment_ids=[ID], files=files)
        client.download.return_value = b"wrong remote bytes"
        with tempfile.TemporaryDirectory() as directory, patch("staged_consumer.verify_signature") as signature:
            with self.assertRaisesRegex(ValueError, "Staged bytes differ"):
                verify_deployment(client, project, audit, Path(directory))
            signature.assert_not_called()


class PortalCoordinateTest(unittest.TestCase):
    def test_parent_pom_qualifier_and_duplicate_identity_are_supported(self):
        base = "pkg:maven/com.smartscity/hyperraft-parent@0.1.0"
        self.assertEqual({base}, normalized_purls([base, base + "?type=pom"]))

    def test_other_qualifiers_versions_and_artifacts_are_not_discarded(self):
        base = "pkg:maven/com.smartscity/hyperraft-parent@0.1.0"
        for value in (base + "?type=jar", base + "?type=pom&classifier=wrong",
                      "pkg:maven/com.smartscity/hyperraft-client@0.1.0?type=pom",
                      "pkg:maven/com.smartscity/hyperraft-parent@0.1.1?type=pom"):
            with self.subTest(value=value):
                self.assertNotEqual({base}, normalized_purls([value]))


class ConsumerDiagnosticTest(unittest.TestCase):
    def test_failure_excerpt_removes_secrets_headers_and_urls(self):
        from consumer_project import failure_summary
        environment = dict(CENTRAL_PASSWORD="private-secret", CENTRAL_BEARER="Bearer encoded-token")
        text = "\n".join(("[ERROR] resolution failed private-secret encoded-token",
                         "[ERROR] Authorization: Bearer encoded-token",
                         "[ERROR] https://example.invalid/auth?token=private-secret",
                         "[ERROR] Not the requested release JAR"))
        result = failure_summary(text, environment)
        self.assertNotIn("private-secret", result)
        self.assertNotIn("encoded-token", result)
        self.assertNotIn("Authorization", result)
        self.assertNotIn("https://", result)
        self.assertIn("Not the requested release JAR", result)
