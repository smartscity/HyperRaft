#!/usr/bin/env python3
"""Upload through the pinned Maven plugin; retain only credential-free audit fields."""

import json
import os
from pathlib import Path
import re
import subprocess
import tempfile
import zipfile

from preflight import ROOT, central_absent, validate_ref, verify_bundle
from release_model import ReleaseProject, require


def main():
    project = ReleaseProject.read(ROOT)
    project.check_gradle_parity()
    validate_ref(project, os.environ["RELEASE_TAG"], os.environ["GITHUB_SHA"], os.environ["GITHUB_REF"])
    for secret in ("CENTRAL_USERNAME", "CENTRAL_PASSWORD", "MAVEN_GPG_PASSPHRASE"):
        require(bool(os.environ.get(secret)), f"Missing required secret: {secret}")
    central_absent(project)
    audit_dir = ROOT / "target/release-audit"
    bundle = ROOT / "target/central-publishing/central-bundle.zip"
    before = verify_bundle(project, bundle, True)
    # No Maven output is sent to Actions logs or uploaded as an artifact. The file
    # is private, bounded by job timeout, and deleted even on failed uploads.
    os.umask(0o077)
    with tempfile.TemporaryDirectory(prefix="hyperraft-upload-", dir=os.environ["RUNNER_TEMP"]) as temp:
        settings = Path(temp) / "settings.xml"
        settings.write_bytes((ROOT / "scripts/release/settings.xml").read_bytes())
        log = Path(temp) / "maven.log"
        with log.open("w") as output:
            result = subprocess.run([
                str(ROOT / "mvnw"), "-B", "-ntp", "-s", str(settings), "-Prelease",
                "-Dcentral.skipUpload=false", "deploy",
            ], cwd=ROOT, stdout=output, stderr=subprocess.STDOUT)
        deployment_ids = set()
        with log.open(errors="replace") as output:
            for line in output:
                for name in ("CENTRAL_USERNAME", "CENTRAL_PASSWORD", "MAVEN_GPG_PASSPHRASE"):
                    line = line.replace(os.environ[name], "[redacted]")
                if "deployment" in line.lower():
                    deployment_ids.update(re.findall(r"\b[0-9a-f]{8}(?:-[0-9a-f]{4}){3}-[0-9a-f]{12}\b", line))
    # An unsuccessful call can have uploaded before losing its response. Never
    # auto-retry or report NOT_UPLOADED when the outcome may be unknown.
    audit = {
        "commit": os.environ["GITHUB_SHA"], "tag": os.environ["RELEASE_TAG"],
        "version": project.version, "deployment_ids": sorted(deployment_ids),
        "portal": "https://central.sonatype.com/publishing/deployments",
        "upload": "SUCCESS" if result.returncode == 0 else "UNKNOWN_OUTCOME",
        "sonatype_validation": "VALIDATED" if result.returncode == 0 else "UNKNOWN",
        "publicly_published": "NOT_REQUESTED",
    }
    audit_dir.mkdir(parents=True, exist_ok=True)
    if result.returncode == 0:
        try:
            after = verify_bundle(project, bundle, True)
            # OpenPGP signature creation times legitimately change between signings.
            # Compare every original POM/JAR byte, and verify each signature afresh.
            audit["bundle_sha256"] = after["bundle_sha256"]
            audit["payload_sha256"] = after["payload_sha256"]
            audit["matches_preflight"] = before["payload_sha256"] == after["payload_sha256"]
            audit["artifact_verification"] = "PASS"
        except (ValueError, OSError, subprocess.CalledProcessError, zipfile.BadZipFile):
            audit["artifact_verification"] = "FAIL"
            audit["matches_preflight"] = False
    (audit_dir / "deployment.json").write_text(json.dumps(audit, indent=2) + "\n")
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
        summary.write("### Maven Central staging\n\n```json\n" + json.dumps(audit, indent=2) + "\n```\n\n")
        summary.write("Workflow success means uploaded and Sonatype-validated. A maintainer must Publish in the Portal.\n")
    require(result.returncode == 0,
            "Maven upload or Sonatype validation failed; inspect the Portal by deployment name before retrying. Raw credential-bearing logs were deleted.")
    require(audit["matches_preflight"], "Rebuilt payload differs from the locally verified artifacts; inspect deployment before publishing")


if __name__ == "__main__":
    main()
