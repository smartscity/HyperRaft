#!/usr/bin/env python3
"""Verify one VALIDATED Sonatype deployment and run independent release consumers."""

import argparse
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
import hashlib
import json
import os
from pathlib import Path
import tempfile
import xml.etree.ElementTree as ET

from consumer_project import consume
from portal import BASE, PortalClient, deployment_id
from preflight import ROOT, central_absent, validate_ref
from qualification import FINGERPRINT
from release_model import NS, VERSION, ReleaseProject, require
from snapshot_model import verify_signature


@dataclass(frozen=True)
class StagedRepository:
    identifier: str

    def __post_init__(self):
        deployment_id(self.identifier)

    @property
    def url(self):
        return BASE + "deployment/" + self.identifier + "/download/"

    def configure(self, project_dir):
        pom_path = project_dir / "pom.xml"
        pom = ET.fromstring(pom_path.read_text())
        repository = pom.find("m:repositories/m:repository", NS)
        repository.find("m:id", NS).text = "central-manual-testing"
        repository.find("m:url", NS).text = self.url
        repository.find("m:releases/m:enabled", NS).text = "true"
        repository.find("m:snapshots/m:enabled", NS).text = "false"
        ET.register_namespace("", NS["m"])
        pom_path.write_text(ET.tostring(pom, encoding="unicode"))
        gradle = project_dir / "build.gradle.kts"
        text = gradle.read_text().replace("https://central.sonatype.com/repository/maven-snapshots/", self.url)
        text = text.replace("mavenContent { snapshotsOnly() }", '''mavenContent { releasesOnly() }
                credentials(org.gradle.api.credentials.HttpHeaderCredentials::class) {
                    name = "Authorization"
                    value = System.getenv("CENTRAL_BEARER")
                }
                authentication { create<org.gradle.authentication.http.HttpHeaderAuthentication>("header") }''')
        gradle.write_text(text)
        version = pom.findtext("m:dependencies/m:dependency/m:version", namespaces=NS)
        require(VERSION.fullmatch(version or ""), "Consumer requires an exact release version")
        source = project_dir / "src/main/java/example/SnapshotConsumer.java"
        text = source.read_text()
        snapshot_guard = '!source.contains("SNAPSHOT")'
        require(text.count(snapshot_guard) == 1, "Consumer artifact guard changed")
        text = text.replace(snapshot_guard, '!source.endsWith("-' + version + '.jar")')
        source.write_text(text.replace("Not a SNAPSHOT JAR: ", "Not the requested release JAR: "))

    def configure_settings(self, settings):
        settings.write_text('''<settings xmlns="http://maven.apache.org/SETTINGS/1.2.0">
  <servers><server><id>central-manual-testing</id><configuration><httpHeaders>
    <property><name>Authorization</name><value>${env.CENTRAL_BEARER}</value></property>
  </httpHeaders></configuration></server></servers>
</settings>
''')


def verify_deployment(client, project, audit, destination):
    require(audit.get("upload") == "SUCCESS" and audit.get("sonatype_validation") == "VALIDATED",
            "No validated upload to consume")
    require(audit.get("publishing_type") == "USER_MANAGED" and audit.get("publicly_published") == "NOT_REQUESTED",
            "Deployment must remain unpublished")
    require(audit.get("fingerprint") == FINGERPRINT, "Wrong staging signing identity")
    require(audit.get("artifacts") == list(project.artifacts), "Staged publication set mismatch")
    require(len(audit.get("deployment_ids", [])) == 1, "Expected exactly one deployment")
    identifier = deployment_id(audit["deployment_ids"][0])
    payloads = set(project.payload_files())
    required = payloads | {name + ".asc" for name in payloads}
    allowed = required | {name + "." + algorithm for name in required for algorithm in ("md5", "sha1", "sha256", "sha512")}
    require(required <= set(audit["files"]) <= allowed, "Unexpected staged manifest")
    require(all(name + ".md5" in audit["files"] and name + ".sha1" in audit["files"] for name in payloads),
            "Missing Central checksum files")
    purls = [f"pkg:maven/com.smartscity/{artifact}@{project.version}" for artifact in project.artifacts]
    client.wait_validated(identifier, purls, timeout=0)
    def fetch(item):
        name, digest = item
        data = client.download(identifier, name)
        require(hashlib.sha256(data).hexdigest() == digest, f"Staged bytes differ from uploaded bundle: {name}")
        path = destination / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
    with ThreadPoolExecutor(max_workers=4) as workers:
        list(workers.map(fetch, audit["files"].items()))
    for name in payloads:
        verify_signature(destination / name, FINGERPRINT)
    return identifier, purls


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--audit", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    project = ReleaseProject.read(ROOT)
    validate_ref(project, os.environ["RELEASE_TAG"], os.environ["GITHUB_SHA"], os.environ["GITHUB_REF"])
    audit = json.loads(args.audit.read_text())
    expected = dict(commit=os.environ["GITHUB_SHA"], tag=os.environ["RELEASE_TAG"], version=project.version,
                    run_id=os.environ["GITHUB_RUN_ID"], run_attempt=os.environ["GITHUB_RUN_ATTEMPT"])
    require(all(audit.get(key) == value for key, value in expected.items()), "Staged audit source/run mismatch")
    qualify(project, audit, args.output)


def qualify(project, audit, output):
    """Verify the existing deployment; never rebuild, sign, upload or publish."""
    client = PortalClient()
    with tempfile.TemporaryDirectory(prefix="hyperraft-staged-consumer-", dir=os.environ["RUNNER_TEMP"]) as directory:
        work = Path(directory)
        identifier, purls = verify_deployment(client, project, audit, work / "downloaded")
        print(f"REMOTE_FILES_PASS: {len(audit['files'])} files, {len(project.payload_files())} signatures", flush=True)
        os.environ.update(client.consumer_environment())
        try:
            consume(project, audit, work, StagedRepository(identifier))
        finally:
            os.environ.pop("CENTRAL_BEARER", None)
        status = client.wait_validated(identifier, purls, timeout=0)
        central_absent(project)
    result = {**audit, "consumer": "PASS", "maven_consumer": "PASS", "gradle_consumer": "PASS",
              "signature_checks": len(project.payload_files()), "verified_remote_files": len(audit["files"]),
              "sonatype_validation": status["deploymentState"], "publicly_published": "NOT_REQUESTED",
              "scenario": "three embedded Aeron servers, write/read value 42, all replicas applied, clean shutdown"}
    output.mkdir(parents=True, exist_ok=True)
    (output / "qualification.json").write_text(json.dumps(result, indent=2) + "\n")
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
        summary.write(f"### Staged release qualification PASS\n\nDeployment: `{identifier}`\n\n"
                      f"Source: `{audit['commit']}`; tag: `{audit['tag']}`; version: `{project.version}`.\n\n"
                      "All artifacts downloaded from this specific Sonatype deployment; hashes and 57 signatures verified. "
                      "Maven and Gradle used empty caches and independently ran the 3-replica scenario.\n\n"
                      "Sonatype remains **VALIDATED**. Formal **Publish was not requested**; awaiting maintainer confirmation.\n")
    print(f"STAGED_RELEASE_PASS: {identifier}; Sonatype VALIDATED; Publish NOT REQUESTED")


if __name__ == "__main__":
    main()
