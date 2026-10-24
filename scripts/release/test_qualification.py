"""Reject unrelated, incomplete, expired or modified SNAPSHOT qualification."""

import copy
from dataclasses import replace
import unittest

from preflight import ROOT
from qualification import FINGERPRINT, Qualification, QUALIFIED_010_SOURCE, QUALIFIED_010_RUN, verify_source_delta
from release_model import ReleaseProject
from snapshot_model import REPOSITORY


class QualificationTest(unittest.TestCase):
    def setUp(self):
        self.project = ReleaseProject.read(ROOT)
        self.sha = "a" * 40
        self.run = dict(id=123, repository={"full_name": "smartscity/HyperRaft"},
                        path=".github/workflows/snapshot.yml", event="push", status="completed", conclusion="success",
                        head_sha=self.sha, head_branch="v0.1.0-SNAPSHOT.2", run_attempt=1)
        self.jobs = dict(total_count=3, jobs=[dict(name=name, status="completed", conclusion="success", run_id=123)
                                           for name in ("validate", "publish", "consume")])
        self.artifacts = dict(total_count=1, artifacts=[dict(id=789, name="snapshot-qualification-123-1", expired=False,
                                                           workflow_run={"head_sha": self.sha})])
        snapshot = replace(self.project, version="0.1.0-SNAPSHOT")
        files = set(snapshot.payload_files())
        files |= {name + ".asc" for name in files}
        self.report = dict(source_commit=self.sha, tag="v0.1.0-SNAPSHOT.2", version=snapshot.version,
                           run_id="123", run_attempt="1", repository=REPOSITORY, upload="SUCCESS", consumer="PASS",
                           maven_consumer="PASS", gradle_consumer="PASS", fingerprint=FINGERPRINT,
                           artifacts=list(self.project.artifacts), signature_checks=57,
                           files={name: "b" * 64 for name in files}, remote_paths={name: name.rsplit("/", 1)[0] + "/" + name.rsplit("/", 1)[1].replace("0.1.0-SNAPSHOT", "0.1.0-20261024.120000-2") for name in files})

    def qualification(self):
        return Qualification.from_run(self.run, self.jobs, self.artifacts, self.project, self.sha, 123)

    def test_complete_exact_source_evidence_passes(self):
        self.qualification().verify(self.report, self.project)

    def test_wrong_source_repository_workflow_event_and_status_fail(self):
        changes = [dict(head_sha="b" * 40), dict(repository={"full_name": "fork/HyperRaft"}),
                   dict(path=".github/workflows/ci.yml"), dict(event="pull_request"), dict(conclusion="failure"),
                   dict(status="in_progress"), dict(head_branch="main"), dict(run_attempt=0), dict(id=124)]
        for change in changes:
            with self.subTest(change=change), self.assertRaises(ValueError):
                Qualification.from_run(self.run | change, self.jobs, self.artifacts, self.project, self.sha, 123)

    def test_missing_or_skipped_jobs_are_not_success(self):
        for state in ("skipped", "neutral", "cancelled", "failure"):
            jobs = copy.deepcopy(self.jobs)
            jobs["jobs"][-1]["conclusion"] = state
            with self.subTest(state=state), self.assertRaises(ValueError):
                Qualification.from_run(self.run, jobs, self.artifacts, self.project, self.sha, 123)
        self.jobs["jobs"].pop()
        with self.assertRaises(ValueError):
            self.qualification()

    def test_expired_duplicate_or_wrong_attempt_artifact_fails(self):
        for update in (dict(expired=True), dict(name="snapshot-qualification-123-2"), dict(workflow_run={"head_sha": "b" * 40})):
            artifacts = copy.deepcopy(self.artifacts)
            artifacts["artifacts"][0].update(update)
            with self.subTest(update=update), self.assertRaises(ValueError):
                Qualification.from_run(self.run, self.jobs, artifacts, self.project, self.sha, 123)
        self.artifacts["artifacts"] *= 2
        with self.assertRaises(ValueError):
            self.qualification()

    def test_tampered_report_or_manifest_fails(self):
        for change in (dict(source_commit="b" * 40), dict(run_attempt="2"), dict(version="0.1.1-SNAPSHOT"),
                       dict(fingerprint="C" * 40), dict(consumer="FAIL"), dict(signature_checks=56), dict(files={})):
            with self.subTest(change=change), self.assertRaises(ValueError):
                self.qualification().verify(self.report | change, self.project)
        report = copy.deepcopy(self.report)
        first = next(iter(report["remote_paths"]))
        report["remote_paths"][first] = "../../private"
        with self.assertRaises(ValueError):
            self.qualification().verify(report, self.project)


class SourceDeltaTest(unittest.TestCase):
    def test_approved_engineering_delta_passes(self):
        verify_source_delta("0.1.0", QUALIFIED_010_SOURCE, "b" * 40, QUALIFIED_010_RUN,
                            [".github/workflows/release.yml", "scripts/release/portal.py"])

    def test_source_build_dependency_or_other_run_change_fails(self):
        for path in ("pom.xml", "hyperraft-client/src/main/java/Client.java", "build.gradle.kts",
                     "scripts/release/consumer/pom.xml", "scripts/release/signing-public.asc"):
            with self.subTest(path=path), self.assertRaises(ValueError):
                verify_source_delta("0.1.0", QUALIFIED_010_SOURCE, "b" * 40, QUALIFIED_010_RUN, [path])
        for version, source, run in (("0.1.1", QUALIFIED_010_SOURCE, QUALIFIED_010_RUN),
                                     ("0.1.0", "a" * 40, QUALIFIED_010_RUN),
                                     ("0.1.0", QUALIFIED_010_SOURCE, 123)):
            with self.subTest(version=version, source=source, run=run), self.assertRaises(ValueError):
                verify_source_delta(version, source, "b" * 40, run, ["docs/RELEASE.md"])

    def test_exact_source_remains_supported(self):
        verify_source_delta("0.2.0", "a" * 40, "a" * 40, 123, [])
