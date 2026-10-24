"""Immutable SNAPSHOT identity and exact publication-file policy."""

from dataclasses import dataclass
import hashlib
import re
import subprocess
import xml.etree.ElementTree as ET
import zipfile

from release_model import NS, ReleaseProject, VERSION, require, value


REPOSITORY = "https://central.sonatype.com/repository/maven-snapshots/"
TAG = re.compile(r"v((?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*)\.(?:0|[1-9][0-9]*))-SNAPSHOT\.([1-9][0-9]*)\Z")
SHA = re.compile(r"[0-9a-f]{40}\Z")


@dataclass(frozen=True)
class SnapshotIdentity:
    source_commit: str
    tag: str
    version: str

    @classmethod
    def create(cls, source_commit, tag, base_version):
        match = TAG.fullmatch(tag)
        require(match is not None and match[1] == base_version, "SNAPSHOT tag/base version mismatch")
        require(SHA.fullmatch(source_commit) is not None, "Invalid source commit")
        require(VERSION.fullmatch(base_version) is not None, "SNAPSHOT must start from an exact base version")
        return cls(source_commit, tag, base_version + "-SNAPSHOT")

    def prepare(self, root):
        project = ReleaseProject.read(root)
        require(project.version + "-SNAPSHOT" == self.version, "Unexpected unprepared version")
        project.check_gradle_parity()
        for path in [root / "pom.xml", *(root / module / "pom.xml" for module in project.modules)]:
            text = path.read_text()
            old = f"<version>{project.version}</version>"
            require(text.count(old) == 1, f"Ambiguous version in {path.name}")
            text = text.replace(old, f"<version>{self.version}</version>")
            if path == root / "pom.xml":
                text = text.replace("<tag>v${project.version}</tag>", f"<tag>{self.source_commit}</tag>")
            path.write_text(text)
        prepared = ReleaseProject.read(root)
        prepared.check_gradle_parity()
        return prepared


def expected_files(project):
    require(project.version.endswith("-SNAPSHOT"), "Only SNAPSHOT artifacts are accepted")
    expected = []
    for artifact in project.artifacts:
        pom = project.artifact_path(artifact)
        expected.append(pom)
        if artifact != "hyperraft-parent":
            expected.extend(pom[:-4] + suffix for suffix in (".jar", "-sources.jar", "-javadoc.jar"))
    return tuple(expected)


def verify_signature(path, fingerprint):
    require(SHA.fullmatch(fingerprint.lower()) is not None, "Expected one full signing fingerprint")
    result = subprocess.run(["gpg", "--batch", "--status-fd", "1", "--verify", str(path) + ".asc", str(path)],
                            check=True, stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True, timeout=30)
    valid = [line.split() for line in result.stdout.splitlines() if line.startswith("[GNUPG:] VALIDSIG ")]
    require(len(valid) == 1 and fingerprint.upper() in (valid[0][2], valid[0][-1]),
            "Artifact signature does not match the configured primary key")


def staged_manifest(project, directory, fingerprint):
    expected = expected_files(project)
    payload_paths = {name for name in expected} | {name + ".asc" for name in expected}
    actual = {str(path.relative_to(directory)) for path in directory.rglob("*")
              if path.is_file() and path.suffix in (".pom", ".jar", ".asc")}
    require(actual == payload_paths, "Staged publication contains missing or unexpected artifacts")
    files = {}
    for name in expected:
        path = directory / name
        for item in (path, directory / (name + ".asc")):
            require(not item.is_symlink() and item.stat().st_size > 0, "Missing or unsafe staged file")
        verify_signature(path, fingerprint)
        if name.endswith(".pom"):
            pom = ET.parse(path).getroot()
            require((value(pom, "groupId") or value(pom, "parent/groupId")) == "com.smartscity", "Published POM group drift")
            require(value(pom, "artifactId") == name.split("/")[-3], "Published POM artifact drift")
            require((value(pom, "version") or value(pom, "parent/version")) == project.version,
                    "Published POM version drift")
            for dep in pom.findall("m:dependencies/m:dependency", NS):
                if value(dep, "groupId") == "com.smartscity":
                    require(value(dep, "artifactId") in project.artifacts, "Internal dependency is not published")
                    require(value(dep, "version") == "${project.version}", "Internal dependency version drift")
        elif name.endswith(".jar"):
            with zipfile.ZipFile(path) as jar:
                require(not any("codec/sbe/example/" in n or "/generated/account/" in n for n in jar.namelist()), "Test fixture leaked")
                if not name.endswith("-javadoc.jar"):
                    require("META-INF/LICENSE" in jar.namelist(), "Missing binary/source JAR license")
                if name.endswith("-sources.jar"):
                    require(any(n.endswith(".java") for n in jar.namelist()), "Missing source files")
                elif name.endswith("-javadoc.jar"):
                    require("index.html" in jar.namelist(), "Missing Javadoc index")
        for item in (name, name + ".asc"):
            files[item] = hashlib.sha256((directory / item).read_bytes()).hexdigest()
    return files
