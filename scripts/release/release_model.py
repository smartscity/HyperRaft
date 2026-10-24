"""Publication coordinates and invariants shared by offline and remote preflight."""

from dataclasses import dataclass
from pathlib import Path
import re
import xml.etree.ElementTree as ET


NS = {"m": "http://maven.apache.org/POM/4.0.0"}
VERSION = re.compile(r"(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\.(0|[1-9][0-9]*)\Z")
BUILD_ONLY = {"hyperraft-control-app", "hyperraft-integration-test"}


def require(condition, message):
    if not condition:
        raise ValueError(message)


def value(element, path):
    return element.findtext("/".join("m:" + part for part in path.split("/")), namespaces=NS)


@dataclass(frozen=True)
class ReleaseProject:
    root: Path
    version: str
    modules: tuple[str, ...]
    artifacts: tuple[str, ...]

    @classmethod
    def read(cls, root):
        root = Path(root).resolve()
        pom = ET.parse(root / "pom.xml").getroot()
        require(value(pom, "groupId") == "com.smartscity", "Unexpected groupId")
        require(value(pom, "artifactId") == "hyperraft-parent", "Unexpected parent")
        require(value(pom, "packaging") == "pom", "Parent must be a POM")
        version = value(pom, "version")
        require(bool(version), "Missing version")
        scm = value(pom, "scm/tag")
        snapshot_scm = version.endswith("-SNAPSHOT") and re.fullmatch(r"[0-9a-f]{40}", scm or "")
        require(scm == "v${project.version}" or snapshot_scm,
                "SCM tag must derive from the shared project version or identify the prepared SNAPSHOT commit")
        modules = tuple(m.text for m in pom.findall("m:modules/m:module", NS))
        require(len(modules) == len(set(modules)), "Duplicate reactor module")
        require(BUILD_ONLY <= set(modules), "Missing build-only acceptance modules")
        for field in ("name", "description", "url", "licenses/license/name",
                      "licenses/license/url", "developers/developer/id",
                      "developers/developer/name", "scm/connection", "scm/url"):
            require(bool(value(pom, field)), f"Missing parent metadata: {field}")
        require((root / "LICENSE").is_file(), "Missing LICENSE")
        for name in modules:
            require(re.fullmatch(r"hyperraft-[a-z-]+", name) is not None, "Unsafe module path")
            child = ET.parse(root / name / "pom.xml").getroot()
            require(value(child, "artifactId") == name, f"Artifact mismatch: {name}")
            require(value(child, "parent/version") == version, f"Parent version drift: {name}")
            require(value(child, "parent/groupId") == "com.smartscity", f"Parent group drift: {name}")
            require(value(child, "parent/artifactId") == "hyperraft-parent", f"Parent drift: {name}")
            require(value(child, "version") is None, f"Independent child version: {name}")
            require(value(child, "name") and value(child, "description"), f"Missing metadata: {name}")
        published = tuple(m for m in modules if m not in BUILD_ONLY)
        require(len(published) == 14, "Review the publication plan before changing module count")
        return cls(root, version, modules, ("hyperraft-parent",) + published)

    def validate_tag(self, tag):
        require(VERSION.fullmatch(self.version) is not None, "Release requires X.Y.Z, without SNAPSHOT or prerelease")
        require(tag == "v" + self.version, "Tag must exactly equal v + POM version")

    def artifact_path(self, artifact, extension="pom"):
        require(artifact in self.artifacts, "Unknown publication artifact")
        return f"com/smartscity/{artifact}/{self.version}/{artifact}-{self.version}.{extension}"

    def payload_files(self):
        """Return the exact POM, binary, sources and Javadoc publication set."""
        files = []
        for artifact in self.artifacts:
            pom = self.artifact_path(artifact)
            files.append(pom)
            if artifact != "hyperraft-parent":
                files.extend(pom[:-4] + suffix for suffix in (".jar", "-sources.jar", "-javadoc.jar"))
        return tuple(files)

    def check_gradle_parity(self):
        """Compare direct declared edges; Maven compile covers Gradle api/implementation."""
        settings = (self.root / "settings.gradle.kts").read_text()
        declared = set(re.findall(r'"(hyperraft-[a-z-]+)"', settings)) - {"hyperraft-benchmark"}
        require(declared == set(self.modules), "Maven and Gradle reactor modules differ")
        for name in self.modules:
            gradle = (self.root / name / "build.gradle.kts").read_text()
            expected = set()
            for config, project, external in re.findall(
                    r'(api|implementation|runtimeOnly|testImplementation|testRuntimeOnly)\('
                    r'(?:project\(":([^\"]+)"\)|"([^\"]+)")\)', gradle):
                scope = "test" if config.startswith("test") else "runtime" if config == "runtimeOnly" else "compile"
                if project:
                    expected.add(("com.smartscity", project, self.version, scope))
                else:
                    parts = external.split(":")
                    if not parts[0].startswith("org.junit"):
                        expected.add((*parts, scope))
            pom = ET.parse(self.root / name / "pom.xml").getroot()
            actual = set()
            for dep in pom.findall("m:dependencies/m:dependency", NS):
                version = value(dep, "version")
                actual.add((value(dep, "groupId"), value(dep, "artifactId"),
                            self.version if version == "${project.version}" else version,
                            value(dep, "scope") or "compile"))
            require(expected == actual, f"Dependency drift in {name}: Gradle={expected - actual}, Maven={actual - expected}")
        root_gradle = (self.root / "build.gradle.kts").read_text()
        require('group = "com.smartscity"' in root_gradle and 'version = releaseVersion' in root_gradle,
                "Gradle must use Maven coordinates and the shared POM version")
