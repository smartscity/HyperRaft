#!/usr/bin/env python3
"""Prepare, verify and upload a tag-bound SNAPSHOT without exposing credentials."""

import argparse
from dataclasses import asdict
import json
import os
from pathlib import Path
import subprocess
import tempfile

from preflight import ROOT, git, test_evidence
from release_model import ReleaseProject, require
from snapshot_model import SnapshotIdentity, staged_manifest, REPOSITORY
from upload_diagnostics import classify


def write_audit(directory, name, data):
    directory.mkdir(parents=True, exist_ok=True)
    (directory / name).write_text(json.dumps(data, indent=2) + "\n")


def validate_source(project):
    require(os.environ.get("GITHUB_REPOSITORY") == "smartscity/HyperRaft", "Unexpected repository")
    require(os.environ.get("GITHUB_EVENT_NAME") in ("push", "workflow_dispatch"), "PR publishing is forbidden")
    identity = SnapshotIdentity.create(os.environ["GITHUB_SHA"], os.environ["GITHUB_REF_NAME"], project.version)
    require(os.environ["GITHUB_REF"] == "refs/tags/" + identity.tag, "Use an immutable SNAPSHOT tag")
    require(git("rev-parse", "HEAD") == identity.source_commit, "Checkout/event mismatch")
    require(git("rev-parse", "refs/tags/" + identity.tag + "^{commit}") == identity.source_commit, "Retargeted tag")
    subprocess.run(["git", "merge-base", "--is-ancestor", identity.source_commit, "origin/main"], cwd=ROOT, check=True)
    require(not git("status", "--porcelain", "--untracked-files=no"), "Tracked checkout drift")
    project.check_gradle_parity()
    return identity


def verify_prepared(project, identity):
    require(git("rev-parse", "HEAD") == identity["source_commit"], "Prepared checkout SHA drift")
    paths = ["pom.xml", *(module + "/pom.xml" for module in project.modules)]
    require(set(git("diff", "--name-only", "HEAD").splitlines()) == set(paths), "Unexpected prepared checkout changes")
    for name in paths:
        original = git("show", "HEAD:" + name)
        expected = original.replace("<version>" + identity["version"].removesuffix("-SNAPSHOT") + "</version>",
                                    "<version>" + identity["version"] + "</version>")
        if name == "pom.xml":
            expected = expected.replace("<tag>v${project.version}</tag>", "<tag>" + identity["source_commit"] + "</tag>")
        require((ROOT / name).read_text().strip() == expected, "Prepared POM changed outside version/SCM substitution")


def upload(audit_dir, project, identity, fingerprint):
    require(os.environ.get("GITHUB_ACTIONS") == "true", "Remote upload requires the Actions Environment")
    require(identity["source_commit"] == os.environ["GITHUB_SHA"], "Source audit/event mismatch")
    require(identity["version"] == project.version and project.version.endswith("-SNAPSHOT"), "SNAPSHOT-only upload")
    require(identity["tag"] == os.environ["GITHUB_REF_NAME"], "Tag audit/event mismatch")
    for name in ("CENTRAL_USERNAME", "CENTRAL_PASSWORD", "MAVEN_GPG_PASSPHRASE"):
        require(bool(os.environ.get(name)), f"Missing required secret: {name}")
    verify_prepared(project, identity)
    before = staged_manifest(project, ROOT / "target/central-deferred", fingerprint)
    test_evidence(project, audit_dir)
    audit = {**identity, "repository": REPOSITORY, "upload": "UNKNOWN_OUTCOME", "public_release": "NOT_REQUESTED"}
    os.umask(0o077)
    try:
        with tempfile.TemporaryDirectory(prefix="hyperraft-snapshot-upload-", dir=os.environ["RUNNER_TEMP"]) as directory:
            settings = Path(directory) / "settings.xml"
            settings.write_bytes((ROOT / "scripts/release/settings.xml").read_bytes())
            log = Path(directory) / "maven.log"
            with log.open("w") as output:
                result = subprocess.run([str(ROOT / "mvnw"), "-B", "-ntp", "-s", str(settings),
                                         "-Psnapshot", "-Dcentral.skipUpload=false", "-Dmaven.install.skip=true", "deploy"],
                                        cwd=ROOT, stdout=output, stderr=subprocess.STDOUT, timeout=3600)
            audit["maven_exit_code"] = result.returncode
            if result.returncode:
                with log.open(errors="replace") as source:
                    audit.update(classify(source))
            require(result.returncode == 0, "SNAPSHOT deploy failed; inspect credential-free upload audit before retrying")
            verify_prepared(project, identity)
            after = staged_manifest(project, ROOT / "target/central-deferred", fingerprint)
            require({k: v for k, v in before.items() if not k.endswith(".asc")} ==
                    {k: v for k, v in after.items() if not k.endswith(".asc")}, "Rebuilt payload drift")
            test_evidence(project, audit_dir)
            audit.update(upload="SUCCESS", files=after, fingerprint=fingerprint,
                         artifacts=list(project.artifacts), consumer="NOT_RUN")
    finally:
        write_audit(audit_dir, "upload.json", audit)
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
            summary.write("### SNAPSHOT upload\n\n```json\n" + json.dumps({k: v for k, v in audit.items() if k != "files"}, indent=2) + "\n```\n")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=("validate", "prepare", "verify", "upload"))
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    project = ReleaseProject.read(ROOT)
    if args.mode in ("validate", "prepare"):
        identity = validate_source(project)
        if args.mode == "prepare":
            identity.prepare(ROOT)
            write_audit(args.output, "identity.json", {**asdict(identity), "run_id": os.environ["GITHUB_RUN_ID"],
                                                       "run_attempt": os.environ["GITHUB_RUN_ATTEMPT"]})
        print(json.dumps(asdict(identity)))
        return
    identity = json.loads((args.output / "identity.json").read_text())
    fingerprint = os.environ["SIGNING_FINGERPRINT"]
    if args.mode == "verify":
        files = staged_manifest(project, ROOT / "target/central-deferred", fingerprint)
        test_evidence(project, args.output)
        write_audit(args.output, "staged.json", {**identity, "files": files, "fingerprint": fingerprint})
        print(f"Verified {len(files) // 2} payloads and signatures across {len(project.artifacts)} artifacts")
    else:
        upload(args.output, project, identity, fingerprint)


if __name__ == "__main__":
    main()
