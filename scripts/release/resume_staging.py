#!/usr/bin/env python3
"""Read-only recovery of the existing 0.1.0 deployment after POM purl normalization."""

import argparse
import json
import os
from pathlib import Path
import re

from portal import PortalClient
from preflight import ROOT, git
from qualification import ARCHIVE_TAG, ORIGINAL_TAG_OBJECT, github_json
from release_model import ReleaseProject, require
from staged_consumer import qualify


SOURCE = "3a72355442eb4840d26264b0d7e8bcce4a067756"
RUN = 40111938808
ARTIFACT = 12567585950
DEPLOYMENT = "31ff129d-13a2-4970-a4a1-4765896ed93f"
BUNDLE = "71e6695e2cfcee5aad2f89add48fcfd0d0f9636b0b72fb8cebd813594088d2f1"
ALLOWED = {"scripts/release/portal.py", "scripts/release/test_portal.py",
           "scripts/release/consumer_project.py",
           "scripts/release/staged_consumer.py", "scripts/release/resume_staging.py",
           "scripts/release/test_resume_staging.py",
           ".github/workflows/verify-staged.yml", "docs/RELEASE.md"}


def preflight():
    require(os.environ["GITHUB_REPOSITORY"] == "smartscity/HyperRaft", "Unexpected repository")
    require(os.environ["GITHUB_EVENT_NAME"] == "workflow_dispatch", "Explicit dispatch required")
    require(re.fullmatch(r"refs/tags/v0\.1\.0-verify\.[1-9][0-9]*", os.environ["GITHUB_REF"]), "Verification tag required")
    require(git("rev-parse", "HEAD") == os.environ["GITHUB_SHA"], "Verifier source drift")
    require(git("rev-parse", os.environ["GITHUB_REF"] + "^{commit}") == os.environ["GITHUB_SHA"], "Verifier tag drift")
    require(git("rev-parse", "refs/tags/v0.1.0^{commit}") == SOURCE, "Formal release tag changed")
    require(git("rev-parse", "refs/tags/" + ARCHIVE_TAG) == ORIGINAL_TAG_OBJECT, "Archive changed")
    require(git("merge-base", "HEAD", "origin/main") == git("rev-parse", "HEAD"), "Untrusted verifier source")
    require(not git("status", "--porcelain", "--untracked-files=no"), "Modified verifier checkout")
    require(set(git("diff", "--name-only", "--no-renames", SOURCE, "HEAD").splitlines()) <= ALLOWED,
            "Release source, build inputs or consumer template changed")
    artifact = github_json(f"actions/artifacts/{ARTIFACT}")
    require(artifact.get("id") == ARTIFACT and artifact.get("expired") is False
            and artifact.get("name") == f"central-audit-{RUN}-1"
            and artifact.get("workflow_run", {}).get("head_sha") == SOURCE
            and artifact.get("workflow_run", {}).get("id") == RUN,
            "Original upload audit identity mismatch")
    print(f"Read-only verification of deployment {DEPLOYMENT}; release source {SOURCE}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--audit", type=Path)
    parser.add_argument("--output", type=Path)
    args = parser.parse_args()
    preflight()
    if args.audit is None:
        return
    require(args.output is not None, "Missing output directory")
    project = ReleaseProject.read(ROOT)
    require(project.version == "0.1.0", "Unexpected version")
    audit = json.loads(args.audit.read_text())
    expected = dict(commit=SOURCE, tag="v0.1.0", version="0.1.0", run_id=str(RUN), run_attempt="1",
                    upload="SUCCESS", deployment_ids=[DEPLOYMENT], bundle_sha256=BUNDLE,
                    publishing_type="USER_MANAGED", publicly_published="NOT_REQUESTED")
    require(all(audit.get(key) == value for key, value in expected.items()), "Original upload audit mismatch")
    require(audit.get("sonatype_validation") in ("UNKNOWN", "VALIDATED"), "Unexpected prior validation state")
    purls = [f"pkg:maven/com.smartscity/{artifact}@0.1.0" for artifact in project.artifacts]
    status = PortalClient().wait_validated(DEPLOYMENT, purls, timeout=0)
    audit = {**audit, "sonatype_validation": status["deploymentState"],
             "verification_commit": os.environ["GITHUB_SHA"],
             "verification_run_id": os.environ["GITHUB_RUN_ID"],
             "verification_run_attempt": os.environ["GITHUB_RUN_ATTEMPT"],
             "validation_reconciled_from": "UNKNOWN (parent-POM purl qualifier)"}
    qualify(project, audit, args.output)


if __name__ == "__main__":
    main()
