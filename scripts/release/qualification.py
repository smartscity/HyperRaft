#!/usr/bin/env python3
"""Bind formal staging to authenticated, successful SNAPSHOT evidence and a narrowly bounded first-release engineering delta."""

import argparse
from dataclasses import dataclass, replace
import json
import os
from pathlib import Path
import re
import urllib.error
import urllib.request

from preflight import ROOT, git, validate_ref
from release_model import ReleaseProject, require
from snapshot_model import REPOSITORY, SnapshotIdentity


REPOSITORY_NAME = "smartscity/HyperRaft"
FINGERPRINT = "72E658F844C6E10E426E9ADE56538764408137DC"
ORIGINAL_TAG_OBJECT = "fa7bc51597b4d0cc4aef7bbac2a582a58386c5dc"
ARCHIVE_TAG = "archive/v0.1.0-original"

QUALIFIED_010_SOURCE = "e9a1b9871f1f2998f67258b5ab0ec37d219bc981"
QUALIFIED_010_RUN = 40104204959
RELEASE_ENGINEERING_FILES = frozenset({
    ".github/workflows/release.yml", "docs/RELEASE.md",
    "scripts/release/consumer_project.py", "scripts/release/portal.py",
    "scripts/release/preflight.py", "scripts/release/qualification.py",
    "scripts/release/release_model.py", "scripts/release/snapshot_consumer.py",
    "scripts/release/snapshot_model.py", "scripts/release/staged_consumer.py",
    "scripts/release/test_portal.py", "scripts/release/test_qualification.py",
    "scripts/release/test_upload.py", "scripts/release/upload.py",
})


def verify_source_delta(version, qualified, release, run_id, changed_paths):
    if qualified == release:
        require(not changed_paths, "Unexpected diff for identical source")
        return
    require(version == "0.1.0" and qualified == QUALIFIED_010_SOURCE and run_id == QUALIFIED_010_RUN,
            "Different source requires new SNAPSHOT qualification")
    require(bool(changed_paths) and set(changed_paths) <= RELEASE_ENGINEERING_FILES,
            "Only the approved 0.1.0 release engineering files may differ from SNAPSHOT.1")


@dataclass(frozen=True)
class Qualification:
    run_id: int
    attempt: int
    source_commit: str
    tag: str
    artifact_id: int
    artifact_name: str

    @classmethod
    def from_run(cls, run, jobs, artifacts, project, source_commit, run_id):
        require(run.get("id") == run_id, "Unexpected SNAPSHOT run ID")
        require(run.get("repository", {}).get("full_name") == REPOSITORY_NAME,
                "SNAPSHOT run belongs to another repository")
        require(run.get("path") == ".github/workflows/snapshot.yml", "Unexpected qualification workflow")
        require(run.get("event") in ("push", "workflow_dispatch"), "Untrusted SNAPSHOT event")
        require(run.get("status") == "completed" and run.get("conclusion") == "success",
                "SNAPSHOT workflow did not complete successfully")
        require(run.get("head_sha") == source_commit, "SNAPSHOT and release must use the exact same source SHA")
        identity = SnapshotIdentity.create(source_commit, run.get("head_branch", ""), project.version)
        attempt = run.get("run_attempt")
        require(type(attempt) is int and attempt > 0, "Invalid SNAPSHOT attempt")
        require(jobs.get("total_count") == 3 and len(jobs.get("jobs", [])) == 3, "Incomplete qualification jobs")
        require({job.get("name") for job in jobs["jobs"]} == {"validate", "publish", "consume"}, "Unexpected qualification jobs")
        require(all(job.get("conclusion") == "success" and job.get("status") == "completed"
                    and job.get("run_id") == run_id for job in jobs["jobs"]), "A qualification job did not pass")
        name = f"snapshot-qualification-{run_id}-{attempt}"
        require(artifacts.get("total_count", 101) <= 100, "Artifact list requires pagination")
        matching = [item for item in artifacts.get("artifacts", []) if item.get("name") == name]
        require(len(matching) == 1 and matching[0].get("expired") is False, "Missing, expired or ambiguous qualification artifact")
        artifact = matching[0]
        require(artifact.get("workflow_run", {}).get("head_sha") == source_commit, "Artifact source drift")
        require(type(artifact.get("id")) is int and artifact["id"] > 0, "Invalid qualification artifact ID")
        return cls(run_id, attempt, source_commit, identity.tag, artifact["id"], name)

    def verify(self, report, project):
        expected = dict(source_commit=self.source_commit, tag=self.tag, version=project.version + "-SNAPSHOT",
                        run_id=str(self.run_id), run_attempt=str(self.attempt), repository=REPOSITORY,
                        upload="SUCCESS", consumer="PASS", maven_consumer="PASS", gradle_consumer="PASS",
                        fingerprint=FINGERPRINT)
        require(all(report.get(key) == value for key, value in expected.items()), "Qualification identity or result mismatch")
        snapshot = replace(project, version=expected["version"])
        files = set(snapshot.payload_files())
        signed = files | {name + ".asc" for name in files}
        require(report.get("artifacts") == list(project.artifacts), "Qualification publication set drift")
        require(report.get("signature_checks") == len(files), "Incomplete signing verification")
        require(set(report.get("files", {})) == signed and set(report.get("remote_paths", {})) == signed,
                "Incomplete qualification manifest")
        require(all(re.fullmatch(r"[0-9a-f]{64}", value or "") for value in report["files"].values()),
                "Invalid qualification file hash")
        for local, remote in report["remote_paths"].items():
            prefix, filename = local.rsplit("/", 1)
            timestamped = re.escape(filename).replace(re.escape(snapshot.version),
                re.escape(project.version) + r"-\d{8}\.\d{6}-[1-9]\d*")
            require(re.fullmatch(re.escape(prefix) + "/" + timestamped, remote or "") is not None,
                    "Unexpected qualification repository path")


class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, req, fp, code, msg, headers, newurl):
        return None


def github_json(path):
    token = os.environ["GH_TOKEN"]
    request = urllib.request.Request("https://api.github.com/repos/" + REPOSITORY_NAME + "/" + path,
        headers={"Authorization": "Bearer " + token, "Accept": "application/vnd.github+json",
                 "X-GitHub-Api-Version": "2022-11-28"})
    try:
        with urllib.request.build_opener(NoRedirect).open(request, timeout=30) as response:
            data = response.read(2 * 1024 * 1024 + 1)
            require(len(data) <= 2 * 1024 * 1024, "Oversized GitHub evidence response")
            return json.loads(data)
    except urllib.error.HTTPError as error:
        error.close()
        raise ValueError(f"GitHub qualification API HTTP {error.code}") from None


def inspect(project):
    run_text = os.environ["SNAPSHOT_RUN_ID"]
    require(re.fullmatch(r"[1-9][0-9]*", run_text) is not None, "Invalid SNAPSHOT run ID")
    run_id = int(run_text)
    run = github_json(f"actions/runs/{run_id}")
    attempt = run.get("run_attempt")
    require(type(attempt) is int and attempt > 0, "Invalid run attempt")
    jobs = github_json(f"actions/runs/{run_id}/attempts/{attempt}/jobs?per_page=100")
    artifacts = github_json(f"actions/runs/{run_id}/artifacts?per_page=100")
    qualified = run.get("head_sha", "")
    require(re.fullmatch(r"[0-9a-f]{40}", qualified) is not None, "Invalid qualified source")
    release = os.environ["GITHUB_SHA"]
    changed = git("diff", "--name-only", "--no-renames", qualified, release).splitlines()
    verify_source_delta(project.version, qualified, release, run_id, changed)
    require(git("merge-base", qualified, release) == qualified, "Release must descend from qualified source")
    evidence = Qualification.from_run(run, jobs, artifacts, project, qualified, run_id)
    require(git("rev-parse", "refs/tags/" + evidence.tag + "^{commit}") == evidence.source_commit,
            "Qualification tag moved")
    return evidence


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=("inspect", "verify"))
    parser.add_argument("--report", type=Path)
    args = parser.parse_args()
    require(os.environ["GITHUB_EVENT_NAME"] == "workflow_dispatch", "Formal staging requires explicit dispatch")
    require(os.environ["GITHUB_REPOSITORY"] == REPOSITORY_NAME, "Unexpected staging repository")
    project = ReleaseProject.read(ROOT)
    validate_ref(project, os.environ["RELEASE_TAG"], os.environ["GITHUB_SHA"], os.environ["GITHUB_REF"])
    if project.version == "0.1.0":
        require(git("rev-parse", "refs/tags/" + ARCHIVE_TAG) == ORIGINAL_TAG_OBJECT,
                "Original 0.1.0 tag must be archived exactly before staging")
        require(git("rev-parse", "refs/tags/" + ARCHIVE_TAG + "^{commit}") != os.environ["GITHUB_SHA"],
                "Old 0.1.0 source is not the approved candidate")
    evidence = inspect(project)
    if args.mode == "inspect":
        with open(os.environ["GITHUB_OUTPUT"], "a") as output:
            output.write(f"artifact_id={evidence.artifact_id}\nartifact_name={evidence.artifact_name}\n")
    else:
        require(args.report is not None and args.report.stat().st_size <= 1024 * 1024, "Missing or oversized qualification report")
        report = json.loads(args.report.read_text())
        evidence.verify(report, project)
        destination = ROOT / "target/release-audit"
        destination.mkdir(parents=True, exist_ok=True)
        (destination / "snapshot-qualification.json").write_text(json.dumps(report, indent=2) + "\n")
        (destination / "source-equivalence.json").write_text(json.dumps(dict(
            snapshot_source=evidence.source_commit, release_source=os.environ["GITHUB_SHA"],
            snapshot_run=evidence.run_id,
            changed_paths=git("diff", "--name-only", "--no-renames", evidence.source_commit, os.environ["GITHUB_SHA"]).splitlines(),
            policy="exact-source-or-approved-0.1.0-engineering-only", result="PASS"), indent=2) + "\n")
        print(f"Qualified source {evidence.source_commit} from SNAPSHOT run {evidence.run_id}, attempt {evidence.attempt}")


if __name__ == "__main__":
    main()
