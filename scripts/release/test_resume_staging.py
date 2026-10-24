"""Fail closed before credentials when recovery provenance or release inputs drift."""

import os
import unittest
from unittest.mock import patch

import resume_staging as recovery


class RecoveryProvenanceTest(unittest.TestCase):
    def setUp(self):
        self.sha = "b" * 40
        self.env = dict(GITHUB_REPOSITORY="smartscity/HyperRaft", GITHUB_EVENT_NAME="workflow_dispatch",
                        GITHUB_REF="refs/tags/v0.1.0-verify.1", GITHUB_SHA=self.sha)
        self.responses = {
            ("rev-parse", "HEAD"): self.sha,
            ("rev-parse", self.env["GITHUB_REF"] + "^{commit}"): self.sha,
            ("rev-parse", "refs/tags/v0.1.0^{commit}"): recovery.SOURCE,
            ("rev-parse", "refs/tags/" + recovery.ARCHIVE_TAG): recovery.ORIGINAL_TAG_OBJECT,
            ("merge-base", "HEAD", "origin/main"): self.sha,
            ("status", "--porcelain", "--untracked-files=no"): "",
            ("diff", "--name-only", "--no-renames", recovery.SOURCE, "HEAD"): "scripts/release/portal.py",
        }
        self.artifact = dict(id=recovery.ARTIFACT, expired=False, name=f"central-audit-{recovery.RUN}-1",
                             workflow_run=dict(head_sha=recovery.SOURCE, id=recovery.RUN))

    def check(self):
        with patch.dict(os.environ, self.env), patch.object(recovery, "git", side_effect=lambda *a: self.responses[a]), \
                patch.object(recovery, "github_json", return_value=self.artifact):
            recovery.preflight()

    def test_original_release_and_upload_provenance_passes(self):
        self.check()

    def test_changed_release_tag_build_inputs_or_audit_fail(self):
        for key, value in ((('rev-parse', 'refs/tags/v0.1.0^{commit}'), self.sha),
                           (('diff', '--name-only', '--no-renames', recovery.SOURCE, 'HEAD'), 'pom.xml'),
                           (('status', '--porcelain', '--untracked-files=no'), ' M scripts/release/portal.py')):
            with self.subTest(key=key), patch.dict(self.responses, {key: value}), self.assertRaises(ValueError):
                self.check()
        self.artifact['workflow_run']['head_sha'] = self.sha
        with self.assertRaises(ValueError):
            self.check()
