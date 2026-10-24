#!/usr/bin/env python3
"""Fail closed on invalid tags, existing Central coordinates or incomplete evidence."""

import argparse
import hashlib
import importlib.util
import json
import os
from pathlib import Path
import shutil
import subprocess
import urllib.error
import urllib.request
import xml.etree.ElementTree as ET
import zipfile

from release_model import NS, ReleaseProject, require, value


ROOT = Path(__file__).resolve().parents[2]


def git(*args):
    return subprocess.check_output(["git", *args], cwd=ROOT, text=True).strip()


def central_absent(project, opener=urllib.request.urlopen):
    for artifact in project.artifacts:
        url = "https://repo.maven.apache.org/maven2/" + project.artifact_path(artifact)
        request = urllib.request.Request(url, method="HEAD")
        try:
            with opener(request, timeout=30) as response:
                require(response.status == 404, f"Version already published: {artifact}")
        except urllib.error.HTTPError as error:
            with error:
                require(error.code == 404, f"Central preflight failed with HTTP {error.code}; refusing upload")


def validate_ref(project, tag, sha, ref):
    project.validate_tag(tag)
    require(ref == "refs/tags/" + tag, "Run workflow_dispatch on the existing release TAG, not a branch")
    require(git("rev-parse", "HEAD") == sha, "Checkout SHA differs from event SHA")
    require(git("rev-parse", "refs/tags/" + tag + "^{commit}") == sha, "Tag no longer identifies the checked commit")
    subprocess.run(["git", "merge-base", "--is-ancestor", sha, "origin/main"], cwd=ROOT, check=True)
    require(not git("status", "--porcelain", "--untracked-files=no"), "Tracked files changed after checkout")


def test_evidence(project, output):
    totals = dict(tests=0, failures=0, errors=0, skipped=0, integration=0)
    reports_root = output / "gate-input"
    for module in project.modules:
        paths = sorted((ROOT / module / "target/surefire-reports").glob("TEST-*.xml"))
        sources = list((ROOT / module / "src/test/java").rglob("*Test.java"))
        require(not sources or paths, f"Missing test reports: {module}")
        module_tests = 0
        for path in paths:
            suite = ET.parse(path).getroot()
            for key in ("tests", "failures", "errors", "skipped"):
                totals[key] += int(suite.get(key, "0"))
            module_tests += int(suite.get("tests", "0"))
            destination = reports_root / module / "test-results/test" / path.name
            destination.parent.mkdir(parents=True, exist_ok=True)
            shutil.copyfile(path, destination)
        require(not sources or module_tests > 0, f"No tests executed: {module}")
        if module == "hyperraft-integration-test":
            totals["integration"] = module_tests
    require(totals["tests"] > 0 and totals["integration"] > 0, "Missing executable acceptance evidence")
    require(not any(totals[k] for k in ("failures", "errors", "skipped")), f"Unacceptable test results: {totals}")
    spec = importlib.util.spec_from_file_location("gate_results", ROOT / "scripts/generate_gate_results.py")
    gates = importlib.util.module_from_spec(spec)
    spec.loader.exec_module(gates)
    report = gates.render("PASS: Maven clean verify; Maven XML adapted without changing mapped assertions", reports_root)
    report = report.replace("and Gradle JUnit XML", "and Maven Surefire JUnit XML")
    (output / "gates.md").write_text(report)
    for line in report.splitlines():
        if line.startswith("| HR-"):
            require(line.split("|")[6].strip() == "PASS", f"Gate not passing: {line.split('|')[1].strip()}")
    (output / "tests.json").write_text(json.dumps(totals, indent=2) + "\n")
    print(json.dumps(totals))


def verify_bundle(project, path, verify_signatures):
    """Whitelist exact repository paths; verify checksums and optional detached signatures."""
    import tempfile
    project.validate_tag("v" + project.version)
    required = set()
    for artifact in project.artifacts:
        base = project.artifact_path(artifact)
        files = [base]
        if artifact != "hyperraft-parent":
            stem = base[:-4]
            files += [stem + suffix for suffix in (".jar", "-sources.jar", "-javadoc.jar")]
        for name in files:
            required.add(name)
            required.add(name + ".asc")
    with zipfile.ZipFile(path) as bundle:
        names = [name for name in bundle.namelist() if not name.endswith("/")]
        require(len(names) == len(set(names)), "Duplicate bundle entry")
        payload = {n for n in names if not n.endswith((".md5", ".sha1", ".sha256", ".sha512"))}
        require(payload == required, f"Unexpected bundle contents: missing={required - payload}, extra={payload - required}")
        allowed = required | {n + "." + algorithm for n in required
                              for algorithm in ("md5", "sha1", "sha256", "sha512")}
        require(set(names) <= allowed, "Unexpected checksum path in bundle")
        payload_hashes = {name: hashlib.sha256(bundle.read(name)).hexdigest()
                          for name in sorted(required) if not name.endswith(".asc")}
        with tempfile.TemporaryDirectory(prefix="hyperraft-bundle-") as directory:
            for name in sorted(required):
                data = bundle.read(name)
                require(bool(data), f"Empty artifact: {name}")
                for algorithm in ("md5", "sha1", "sha256", "sha512"):
                    checksum = name + "." + algorithm
                    if checksum in names:
                        require(bundle.read(checksum).decode().strip() == hashlib.new(algorithm, data).hexdigest(),
                                f"Checksum mismatch: {name}")
                if not name.endswith(".asc"):
                    require(name + ".sha1" in names and name + ".md5" in names, f"Missing Central checksums: {name}")
                if name.endswith(".pom"):
                    pom = ET.fromstring(data)
                    require((value(pom, "groupId") or value(pom, "parent/groupId")) == "com.smartscity",
                            f"Wrong artifact group: {name}")
                    require(value(pom, "artifactId") == name.split("/")[-3], f"Wrong artifact ID: {name}")
                    require((value(pom, "version") or value(pom, "parent/version")) == project.version,
                            f"Wrong artifact version: {name}")
                    for dep in pom.findall("m:dependencies/m:dependency", NS):
                        if value(dep, "groupId") == "com.smartscity" and (value(dep, "scope") or "compile") != "test":
                            require(value(dep, "artifactId") in project.artifacts, f"Unpublished internal dependency: {name}")
                            require(value(dep, "version") in (project.version, "${project.version}"), f"Internal dependency version drift: {name}")
                if name.endswith(".jar"):
                    import io
                    with zipfile.ZipFile(io.BytesIO(data)) as jar:
                        require(len(jar.namelist()) > 1, f"Empty JAR: {name}")
                        require(not any("codec/sbe/example/" in n or "/generated/account/" in n for n in jar.namelist()),
                                f"Test fixtures leaked: {name}")
                        if name.endswith("-sources.jar"):
                            require(any(n.endswith(".java") for n in jar.namelist()), f"No Java sources: {name}")
                        elif name.endswith("-javadoc.jar"):
                            require("index.html" in jar.namelist(), f"No Javadoc index: {name}")
                if verify_signatures and not name.endswith(".asc"):
                    artifact_file = Path(directory) / "artifact"
                    signature_file = Path(directory) / "artifact.asc"
                    artifact_file.write_bytes(data)
                    signature_file.write_bytes(bundle.read(name + ".asc"))
                    if os.environ.get("SIGNING_FINGERPRINT"):
                        from snapshot_model import verify_signature
                        verify_signature(artifact_file, os.environ["SIGNING_FINGERPRINT"])
                    else:
                        subprocess.run(["gpg", "--batch", "--verify", str(signature_file), str(artifact_file)],
                                       check=True, stdout=subprocess.DEVNULL, stderr=subprocess.PIPE)
    return {"bundle_sha256": hashlib.sha256(path.read_bytes()).hexdigest(),
            "payload_sha256": hashlib.sha256(json.dumps(payload_hashes, sort_keys=True).encode()).hexdigest(),
            "artifacts": list(project.artifacts), "signed_files": len(required) // 2}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("mode", choices=("metadata", "validate", "tests", "bundle"))
    parser.add_argument("--tag", default=os.environ.get("RELEASE_TAG"))
    parser.add_argument("--sha", default=os.environ.get("GITHUB_SHA"))
    parser.add_argument("--ref", default=os.environ.get("GITHUB_REF"))
    parser.add_argument("--check-central", action="store_true")
    parser.add_argument("--bundle", type=Path)
    parser.add_argument("--verify-signatures", action="store_true")
    parser.add_argument("--output", type=Path, default=ROOT / "target/release-audit")
    args = parser.parse_args()
    project = ReleaseProject.read(ROOT)
    project.check_gradle_parity()
    args.output.mkdir(parents=True, exist_ok=True)
    if args.mode == "validate":
        validate_ref(project, args.tag, args.sha, args.ref)
    if args.check_central:
        project.validate_tag(args.tag)
        central_absent(project)
    if args.mode == "tests":
        test_evidence(project, args.output)
    elif args.mode == "bundle":
        require(args.bundle is not None, "--bundle is required")
        result = verify_bundle(project, args.bundle, args.verify_signatures)
        (args.output / "bundle.json").write_text(json.dumps(result, indent=2) + "\n")
        print(json.dumps(result))
    else:
        audit = dict(version=project.version, tag=args.tag, commit=args.sha,
                     artifacts=list(project.artifacts), public_status="NOT_PUBLISHED_BY_THIS_WORKFLOW")
        (args.output / "release.json").write_text(json.dumps(audit, indent=2) + "\n")
        print(json.dumps(audit))


if __name__ == "__main__":
    main()
