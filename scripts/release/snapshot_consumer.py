#!/usr/bin/env python3
"""Verify remote SNAPSHOT bytes, then build isolated Maven and Gradle consumers."""

import argparse
from concurrent.futures import ThreadPoolExecutor
from dataclasses import replace
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import time
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET

from preflight import ROOT
from release_model import ReleaseProject, require
from snapshot_model import REPOSITORY, expected_files, verify_signature


MAX_FILE_BYTES = 32 * 1024 * 1024


def download(relative):
    require(re.fullmatch(r"com/smartscity/[a-z-]+/[0-9.]+-SNAPSHOT/[A-Za-z0-9._-]+", relative) is not None,
            "Unsafe repository path")
    for attempt in range(6):
        try:
            with urllib.request.urlopen(REPOSITORY + relative, timeout=30) as response:
                data = response.read(MAX_FILE_BYTES + 1)
                require(0 < len(data) <= MAX_FILE_BYTES, "Empty or oversized repository file")
                return data
        except urllib.error.HTTPError as error:
            if error.code not in (404, 429, 500, 502, 503, 504) or attempt == 5:
                raise
        time.sleep(min(2 ** attempt, 10))
    raise ValueError("Repository propagation did not complete")


def metadata(project, artifact):
    prefix = f"com/smartscity/{artifact}/{project.version}/"
    root = ET.fromstring(download(prefix + "maven-metadata.xml"))
    require(root.findtext("groupId") == "com.smartscity" and root.findtext("artifactId") == artifact,
            "Remote metadata coordinate mismatch")
    require(root.findtext("version") == project.version, "Remote metadata version mismatch")
    result = {}
    pattern = re.escape(project.version.removesuffix("-SNAPSHOT")) + r"-\d{8}\.\d{6}-[1-9]\d*"
    for item in root.findall("versioning/snapshotVersions/snapshotVersion"):
        value = item.findtext("value", "")
        require(re.fullmatch(pattern, value) is not None, "Unsafe timestamped snapshot version")
        key = (item.findtext("classifier", ""), item.findtext("extension", ""))
        require(key not in result, "Ambiguous snapshot metadata")
        result[key] = value
    return result


def remote_files(project, versions):
    result = {}
    for artifact in project.artifacts:
        prefix = f"com/smartscity/{artifact}/{project.version}/{artifact}-"
        pairs = [("", "pom")]
        if artifact != "hyperraft-parent":
            pairs += [("", "jar"), ("sources", "jar"), ("javadoc", "jar")]
        for classifier, extension in pairs:
            suffix = ("-" + classifier if classifier else "") + "." + extension
            local = prefix + project.version + suffix
            for extra in ("", ".asc"):
                key = (classifier, extension + extra)
                require(key in versions[artifact], f"Missing published file metadata: {artifact}/{key}")
                result[local + extra] = prefix + versions[artifact][key] + suffix + extra
    return result


def verify_remote(project, audit, destination):
    payloads = expected_files(project)
    require(set(audit["files"]) == set(payloads) | {n + ".asc" for n in payloads}, "Unexpected upload manifest")
    versions = {artifact: metadata(project, artifact) for artifact in project.artifacts}
    paths = remote_files(project, versions)
    def fetch(item):
        local, remote = item
        data = download(remote)
        require(hashlib.sha256(data).hexdigest() == audit["files"][local], f"Remote hash mismatch: {local}")
        path = destination / local
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
        return local
    with ThreadPoolExecutor(max_workers=6) as workers:
        list(workers.map(fetch, paths.items()))
    for name in payloads:
        verify_signature(destination / name, audit["fingerprint"])
    require(versions == {artifact: metadata(project, artifact) for artifact in project.artifacts},
            "SNAPSHOT changed during remote verification")
    return paths, versions


def verify_maven_cache(project, cache, expected):
    for name in expected_files(project):
        if name.endswith(("-sources.jar", "-javadoc.jar")):
            continue
        # Control-plane is directly declared; together with client/server/starter
        # it resolves all published libraries, without reactor or install outputs.
        path = cache / name
        require(path.is_file(), f"Consumer did not resolve {name}")
        require(hashlib.sha256(path.read_bytes()).hexdigest() == expected[name], f"Consumer resolved wrong bytes: {name}")


def verify_gradle_cache(project, cache, expected):
    for artifact in project.artifacts:
        if artifact == "hyperraft-parent":
            continue
        name = project.artifact_path(artifact, "jar")
        directory = cache / "caches/modules-2/files-2.1/com.smartscity" / artifact / project.version
        jars = list(directory.rglob("*.jar"))
        require(len(jars) == 1, f"Gradle did not resolve exactly one {artifact} JAR")
        require(hashlib.sha256(jars[0].read_bytes()).hexdigest() == expected[name], f"Gradle resolved wrong bytes: {artifact}")


def consume(project, audit, work):
    template = ROOT / "scripts/release/consumer"
    project_dir = work / "consumer"
    shutil.copytree(template, project_dir)
    for name in ("pom.xml", "build.gradle.kts"):
        path = project_dir / name
        path.write_text(path.read_text().replace("SNAPSHOT_VERSION", project.version))
    maven_cache = work / "maven-cache"
    gradle_cache = work / "gradle-cache"
    require(not maven_cache.exists() and not gradle_cache.exists(), "Consumer caches must start empty")
    settings = work / "empty-settings.xml"
    settings.write_text('<settings xmlns="http://maven.apache.org/SETTINGS/1.2.0"/>\n')
    environment = dict(os.environ)
    for key in ("CENTRAL_USERNAME", "CENTRAL_PASSWORD", "GPG_PRIVATE_KEY", "GPG_PASSPHRASE", "MAVEN_GPG_PASSPHRASE", "MAVEN_ARGS"):
        environment.pop(key, None)
    environment["JAVA_TOOL_OPTIONS"] = "--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED --add-opens=java.base/sun.nio.ch=ALL-UNNAMED"
    commands = [
        [str(ROOT / "mvnw"), "-B", "-ntp", "-U", "-s", str(settings), "-gs", str(settings),
         "-f", str(project_dir / "pom.xml"), "-Dmaven.repo.local=" + str(maven_cache), "clean", "compile", "exec:java"],
        [str(ROOT / "gradlew"), "-p", str(project_dir), "--gradle-user-home", str(gradle_cache),
         "--no-daemon", "--console=plain", "--refresh-dependencies", "clean", "run"],
    ]
    for command in commands:
        subprocess.run(command, cwd=project_dir, env=environment, check=True, timeout=900)
    verify_maven_cache(project, maven_cache, audit["files"])
    verify_gradle_cache(project, gradle_cache, audit["files"])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--audit", type=Path, required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    audit = json.loads(args.audit.read_text())
    require(audit["upload"] == "SUCCESS" and audit["repository"] == REPOSITORY, "No successful snapshot upload")
    require(audit["source_commit"] == os.environ["GITHUB_SHA"] and audit["run_id"] == os.environ["GITHUB_RUN_ID"] and audit["run_attempt"] == os.environ["GITHUB_RUN_ATTEMPT"],
            "Consumer evidence must come from this source and workflow run")
    require(audit["fingerprint"] == os.environ["SIGNING_FINGERPRINT"], "Unexpected signing identity")
    original = ReleaseProject.read(ROOT)
    require(audit["version"] == original.version + "-SNAPSHOT", "Consumer version drift")
    project = replace(original, version=audit["version"])
    with tempfile.TemporaryDirectory(prefix="hyperraft-external-consumer-", dir=os.environ["RUNNER_TEMP"]) as directory:
        work = Path(directory)
        paths, versions = verify_remote(project, audit, work / "downloaded")
        consume(project, audit, work)
        require(versions == {artifact: metadata(project, artifact) for artifact in project.artifacts},
                "SNAPSHOT changed during consumer execution")
    result = {**audit, "consumer": "PASS", "maven_consumer": "PASS", "gradle_consumer": "PASS",
              "remote_paths": paths, "signature_checks": len(expected_files(project)),
              "scenario": "three embedded Aeron servers, client write/read, replicated value 42, Spring metadata, clean shutdown"}
    args.output.mkdir(parents=True, exist_ok=True)
    (args.output / "qualification.json").write_text(json.dumps(result, indent=2) + "\n")
    with open(os.environ["GITHUB_STEP_SUMMARY"], "a") as summary:
        summary.write("### SNAPSHOT qualification PASS\n\nMaven and Gradle consumers used empty caches and remote artifacts; 3 replicas applied value 42. "
                      "All 15 coordinates and 57 signatures verified. Formal release remains paused.\n")


if __name__ == "__main__":
    main()
