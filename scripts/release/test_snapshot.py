"""Fail-closed SNAPSHOT boundaries; no network, real keys or service writes."""

from dataclasses import replace
import json
import os
from pathlib import Path
import shutil
import subprocess
import tempfile
import unittest
from unittest.mock import patch

from preflight import ROOT
from release_model import ReleaseProject
from snapshot import validate_source, verify_prepared
from snapshot_consumer import download, metadata, remote_files, verify_remote
from snapshot_model import SnapshotIdentity, expected_files, staged_manifest, verify_signature
from upload_diagnostics import classify


class SnapshotPolicyTest(unittest.TestCase):
    def setUp(self):
        self.original = ReleaseProject.read(ROOT)
        self.project = replace(self.original, version="0.1.0-SNAPSHOT")
        self.sha = "a" * 40
        self.env = dict(GITHUB_REPOSITORY="smartscity/HyperRaft", GITHUB_EVENT_NAME="push",
                        GITHUB_SHA=self.sha, GITHUB_REF_NAME="v0.1.0-SNAPSHOT.1", GITHUB_REF="refs/tags/v0.1.0-SNAPSHOT.1")

    def test_exact_snapshot_identity(self):
        self.assertEqual("0.1.0-SNAPSHOT", SnapshotIdentity.create(self.sha, "v0.1.0-SNAPSHOT.1", "0.1.0").version)
        for tag in ("v0.1.0", "v0.1.0-SNAPSHOT.0", "v0.1.0-SNAPSHOT.01", "v0.1.1-SNAPSHOT.1", "v0.1.0-SNAPSHOT.1\n", "v0.1.0-SNAPSHOT.1;id"):
            with self.subTest(tag=tag), self.assertRaises(ValueError):
                SnapshotIdentity.create(self.sha, tag, "0.1.0")
        with self.assertRaises(ValueError):
            SnapshotIdentity.create("HEAD", "v0.1.0-SNAPSHOT.1", "0.1.0")

    def test_untrusted_events_repositories_and_branch_refs_rejected(self):
        for changes in (dict(GITHUB_EVENT_NAME="pull_request"), dict(GITHUB_EVENT_NAME="pull_request_target"),
                        dict(GITHUB_REPOSITORY="fork/HyperRaft"), dict(GITHUB_REF="refs/heads/main")):
            with self.subTest(changes=changes), patch.dict(os.environ, self.env | changes, clear=True), patch("snapshot.git") as git:
                with self.assertRaises(ValueError):
                    validate_source(self.original)
                git.assert_not_called()

    def test_moved_tag_and_non_main_source_rejected(self):
        with patch.dict(os.environ, self.env, clear=True), patch("snapshot.git", side_effect=[self.sha, "b" * 40]):
            with self.assertRaisesRegex(ValueError, "Retargeted"):
                validate_source(self.original)
        with patch.dict(os.environ, self.env, clear=True), patch("snapshot.git", side_effect=[self.sha, self.sha]), patch("snapshot.subprocess.run", side_effect=subprocess.CalledProcessError(1, "git")):
            with self.assertRaises(subprocess.CalledProcessError):
                validate_source(self.original)

    def test_prepare_exact_versions_and_reject_pom_tampering(self):
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            names = ["pom.xml", "LICENSE", "settings.gradle.kts", "build.gradle.kts"]
            names += [module + "/" + name for module in self.original.modules for name in ("pom.xml", "build.gradle.kts")]
            for name in names:
                (root / name).parent.mkdir(parents=True, exist_ok=True)
                shutil.copyfile(ROOT / name, root / name)
            originals = {name: (root / name).read_text().strip() for name in names}
            identity = SnapshotIdentity.create(self.sha, "v0.1.0-SNAPSHOT.1", "0.1.0")
            prepared = identity.prepare(root)
            paths = ["pom.xml"] + [module + "/pom.xml" for module in prepared.modules]
            audit = dict(source_commit=self.sha, version=identity.version)
            def git(*args):
                if args[0] == "rev-parse":
                    return self.sha
                if args[0] == "diff":
                    return "\n".join(paths)
                return originals[args[1].removeprefix("HEAD:")]
            with patch("snapshot.ROOT", root), patch("snapshot.git", side_effect=git):
                verify_prepared(prepared, audit)
                pom = root / "pom.xml"
                pom.write_text(pom.read_text().replace("<central.skipUpload>true", "<central.skipUpload>false"))
                with self.assertRaisesRegex(ValueError, "outside version/SCM"):
                    verify_prepared(prepared, audit)
            with self.assertRaises(ValueError):
                prepared.validate_tag("v0.1.0")

    def test_missing_or_unexpected_files_rejected_before_signing(self):
        self.assertEqual(57, len(expected_files(self.project)))
        with tempfile.TemporaryDirectory() as directory, patch("snapshot_model.verify_signature") as verify:
            with self.assertRaisesRegex(ValueError, "missing or unexpected"):
                staged_manifest(self.project, Path(directory), self.sha)
            verify.assert_not_called()
        with self.assertRaises(ValueError):
            expected_files(self.original)

    def test_wrong_signing_key_rejected(self):
        result = subprocess.CompletedProcess([], 0, stdout="[GNUPG:] VALIDSIG " + "B" * 40 + " 2026 0 0 4 0 1 10 00 " + "B" * 40 + "\n")
        with patch("snapshot_model.subprocess.run", return_value=result), self.assertRaisesRegex(ValueError, "configured primary"):
            verify_signature(Path("artifact.jar"), self.sha)

    def test_remote_metadata_rejects_wrong_coordinates_paths_and_duplicates(self):
        good = '<metadata><groupId>com.smartscity</groupId><artifactId>hyperraft-parent</artifactId><version>0.1.0-SNAPSHOT</version><versioning><snapshotVersions><snapshotVersion><extension>pom</extension><value>0.1.0-20261024.100000-1</value></snapshotVersion></snapshotVersions></versioning></metadata>'
        with patch("snapshot_consumer.download", return_value=good.encode()):
            self.assertEqual({("", "pom"): "0.1.0-20261024.100000-1"}, metadata(self.project, "hyperraft-parent"))
        entry = '<snapshotVersion><extension>pom</extension><value>0.1.0-20261024.100000-1</value></snapshotVersion>'
        for bad in (good.replace("com.smartscity", "evil"), good.replace("0.1.0-20261024.100000-1", "../../secret"), good.replace(entry, entry * 2)):
            with patch("snapshot_consumer.download", return_value=bad.encode()), self.assertRaises(ValueError):
                metadata(self.project, "hyperraft-parent")
        with self.assertRaises(ValueError):
            download("../../private")

    def test_incomplete_upload_manifest_rejected_before_network(self):
        with patch("snapshot_consumer.metadata") as fetch, self.assertRaisesRegex(ValueError, "Unexpected upload manifest"):
            verify_remote(self.project, {"files": {}}, Path("unused"))
        fetch.assert_not_called()
        with self.assertRaisesRegex(ValueError, "Missing published file"):
            remote_files(self.project, {artifact: {} for artifact in self.project.artifacts})

    def test_diagnostics_cannot_echo_credentials(self):
        secret = "secret-user:secret-password-401-tail"
        result = classify(["Authorization: Basic " + secret, "status code: 401 Unauthorized at https://" + secret])
        self.assertEqual([401], result["http_statuses"])
        self.assertEqual(["AUTHENTICATION_REJECTED"], result["failure_categories"])
        self.assertNotIn(secret, json.dumps(result))
        self.assertEqual(["UNCLASSIFIED"], classify([secret])["failure_categories"])


class SnapshotUploadAuditTest(unittest.TestCase):
    def exercise(self, exit_code, after=None):
        from snapshot import upload
        project = replace(ReleaseProject.read(ROOT), version="0.1.0-SNAPSHOT")
        identity = dict(source_commit="a" * 40, version=project.version, tag="v0.1.0-SNAPSHOT.1", run_id="123", run_attempt="1")
        before = {"artifact.jar": "payload", "artifact.jar.asc": "signature"}
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            audit_dir = root / "audit"
            env = dict(GITHUB_ACTIONS="true", GITHUB_SHA=identity["source_commit"], GITHUB_REF_NAME=identity["tag"],
                       RUNNER_TEMP=directory, GITHUB_STEP_SUMMARY=str(root / "summary.md"),
                       CENTRAL_USERNAME="test-user", CENTRAL_PASSWORD="DO-NOT-RETAIN", MAVEN_GPG_PASSPHRASE="test-passphrase")
            def run(*args, **kwargs):
                kwargs["stdout"].write("status code: 401 Unauthorized DO-NOT-RETAIN\n" if exit_code else "success\n")
                return subprocess.CompletedProcess([], exit_code)
            with patch.dict(os.environ, env, clear=True), patch("snapshot.verify_prepared"), patch("snapshot.test_evidence"), patch("snapshot.staged_manifest", side_effect=[before, after or before]), patch("snapshot.subprocess.run", side_effect=run):
                if exit_code or (after is not None and after["artifact.jar"] != before["artifact.jar"]):
                    with self.assertRaises(ValueError):
                        upload(audit_dir, project, identity, "A" * 40)
                else:
                    upload(audit_dir, project, identity, "A" * 40)
            result = json.loads((audit_dir / "upload.json").read_text())
            self.assertFalse(list(root.glob("hyperraft-snapshot-upload-*")))
            self.assertNotIn("DO-NOT-RETAIN", (audit_dir / "upload.json").read_text())
            self.assertNotIn("DO-NOT-RETAIN", (root / "summary.md").read_text())
            return result

    def test_failed_upload_preserves_unknown_outcome_without_raw_log(self):
        audit = self.exercise(1)
        self.assertEqual("UNKNOWN_OUTCOME", audit["upload"])
        self.assertEqual([401], audit["http_statuses"])
        self.assertEqual("NOT_REQUESTED", audit["public_release"])

    def test_post_upload_payload_drift_is_not_success(self):
        audit = self.exercise(0, {"artifact.jar": "changed", "artifact.jar.asc": "resigned"})
        self.assertEqual("UNKNOWN_OUTCOME", audit["upload"])
        self.assertNotIn("files", audit)

    def test_success_still_requires_independent_consumption(self):
        audit = self.exercise(0, {"artifact.jar": "payload", "artifact.jar.asc": "resigned"})
        self.assertEqual("SUCCESS", audit["upload"])
        self.assertEqual("NOT_RUN", audit["consumer"])
        self.assertEqual("NOT_REQUESTED", audit["public_release"])


if __name__ == "__main__":
    unittest.main()
