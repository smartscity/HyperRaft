#!/usr/bin/env python3
"""Upload exactly the verified bundle once as USER_MANAGED and stop at VALIDATED."""

import hashlib
import json
import os
import zipfile

from portal import PortalClient
from preflight import ROOT, central_absent, validate_ref, verify_bundle
from qualification import FINGERPRINT, inspect
from release_model import ReleaseProject, require


def write_audit(directory, audit):
    directory.mkdir(parents=True, exist_ok=True)
    (directory / "deployment.json").write_text(json.dumps(audit, indent=2) + "\n")


def main():
    project = ReleaseProject.read(ROOT)
    project.check_gradle_parity()
    validate_ref(project, os.environ["RELEASE_TAG"], os.environ["GITHUB_SHA"], os.environ["GITHUB_REF"])
    audit_dir = ROOT / "target/release-audit"
    qualification = json.loads((audit_dir / "snapshot-qualification.json").read_text())
    inspect(project).verify(qualification, project)
    central_absent(project)
    bundle = ROOT / "target/central-publishing/central-bundle.zip"
    verified = verify_bundle(project, bundle, True)
    with zipfile.ZipFile(bundle) as archive:
        files = {name: hashlib.sha256(archive.read(name)).hexdigest()
                 for name in archive.namelist() if not name.endswith("/")}
    name = f"HyperRaft-{project.version}-{os.environ['GITHUB_SHA'][:12]}-{os.environ['GITHUB_RUN_ID']}"
    audit = dict(commit=os.environ["GITHUB_SHA"], tag=os.environ["RELEASE_TAG"], version=project.version,
                 run_id=os.environ["GITHUB_RUN_ID"], run_attempt=os.environ["GITHUB_RUN_ATTEMPT"],
                 deployment_name=name, deployment_ids=[], upload="UNKNOWN_OUTCOME", sonatype_validation="UNKNOWN",
                 publicly_published="NOT_REQUESTED", publishing_type="USER_MANAGED", fingerprint=FINGERPRINT,
                 files=files, **verified)
    client = PortalClient()
    write_audit(audit_dir, audit)
    try:
        identifier = client.upload(bundle, name)
        audit.update(deployment_ids=[identifier], upload="SUCCESS")
        write_audit(audit_dir, audit)
        expected = [f"pkg:maven/com.smartscity/{artifact}@{project.version}" for artifact in project.artifacts]
        status = client.wait_validated(identifier, expected)
        require(hashlib.sha256(bundle.read_bytes()).hexdigest() == audit["bundle_sha256"], "Bundle changed during upload")
        audit.update(sonatype_validation=status["deploymentState"], artifact_verification="PASS", matches_preflight=True)
        write_audit(audit_dir, audit)
        print(f"Sonatype VALIDATED: {identifier}; Publish NOT REQUESTED")
    finally:
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
            safe = {key: value for key, value in audit.items() if key != "files"}
            summary.write("### Formal staging\n\n```json\n" + json.dumps(safe, indent=2) + "\n```\n")
            summary.write("Stops before Publish. A successful staged-consumer check and maintainer confirmation are still required.\n")


if __name__ == "__main__":
    main()
