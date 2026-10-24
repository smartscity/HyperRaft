"""Run independent Maven/Gradle consumers with empty caches and exact-byte checks."""

import hashlib
import os
import re
from urllib.parse import quote
import shutil
import subprocess

from preflight import ROOT
from release_model import require


def failure_summary(text, environment):
    """Emit only bounded error lines after removing every known credential variant."""
    values = [environment.get(key, "") for key in (
        "CENTRAL_USERNAME", "CENTRAL_PASSWORD", "CENTRAL_BEARER", "GH_TOKEN", "GITHUB_TOKEN",
        "GPG_PRIVATE_KEY", "GPG_PASSPHRASE", "MAVEN_GPG_PASSPHRASE")]
    values += [value.removeprefix("Bearer ") for value in values if value.startswith("Bearer ")]
    for value in sorted(filter(None, values), key=len, reverse=True):
        text = text.replace(value, "[REDACTED]").replace(quote(value, safe=""), "[REDACTED]")
    lines = []
    for line in text.splitlines():
        if "Authorization" in line or "Bearer " in line:
            continue
        if any(marker in line for marker in ("[ERROR]", "Caused by:", "* What went wrong:", "> Could not", "Exception")):
            lines.append(re.sub(r"https?://[^ ]+", "[repository URL]", line)[:700])
    return "\n".join(lines[-20:])


def verify_maven_cache(project, cache, expected):
    for name in project.payload_files():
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


def consume(project, audit, work, repository=None):
    template = ROOT / "scripts/release/consumer"
    project_dir = work / "consumer"
    shutil.copytree(template, project_dir)
    for name in ("pom.xml", "build.gradle.kts"):
        path = project_dir / name
        path.write_text(path.read_text().replace("SNAPSHOT_VERSION", project.version))
    if repository is not None:
        repository.configure(project_dir)
    maven_cache = work / "maven-cache"
    gradle_cache = work / "gradle-cache"
    require(not maven_cache.exists() and not gradle_cache.exists(), "Consumer caches must start empty")
    settings = work / "empty-settings.xml"
    settings.write_text('<settings xmlns="http://maven.apache.org/SETTINGS/1.2.0"/>\n')
    environment = dict(os.environ)
    for key in ("CENTRAL_USERNAME", "CENTRAL_PASSWORD", "GPG_PRIVATE_KEY", "GPG_PASSPHRASE", "MAVEN_GPG_PASSPHRASE", "MAVEN_ARGS", "GH_TOKEN", "GITHUB_TOKEN"):
        environment.pop(key, None)
    if repository is not None:
        repository.configure_settings(settings)
    else:
        environment.pop("CENTRAL_BEARER", None)
    environment["JAVA_TOOL_OPTIONS"] = "--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED --add-opens=java.base/sun.nio.ch=ALL-UNNAMED"
    commands = [
        [str(ROOT / "mvnw"), "-B", "-ntp", "-U", "-s", str(settings), "-gs", str(settings),
         "-f", str(project_dir / "pom.xml"), "-Dmaven.repo.local=" + str(maven_cache), "clean", "compile", "exec:java"],
        [str(ROOT / "gradlew"), "-p", str(project_dir), "--gradle-user-home", str(gradle_cache),
         "--no-daemon", "--console=plain", "--refresh-dependencies", "clean", "run"],
    ]
    for number, command in enumerate(commands):
        if repository is None:
            subprocess.run(command, cwd=project_dir, env=environment, check=True, timeout=900)
        else:
            # Authenticated tool logs remain private and are destroyed with work.
            log = work / f"consumer-{number}.log"
            with log.open("w") as output:
                result = subprocess.run(command, cwd=project_dir, env=environment, stdout=output,
                                        stderr=subprocess.STDOUT, timeout=900)
            if result.returncode != 0:
                print(failure_summary(log.read_text(), dict(os.environ)), flush=True)
            require(result.returncode == 0, f"Staged consumer {number} failed with exit {result.returncode}; private log not exported")
            require("SNAPSHOT_CONSUMER_PASS:" in log.read_text(), "Missing executable consumer result")
            print(("Maven" if number == 0 else "Gradle") + " staged consumer PASS: 3 replicas, write/read 42, clean shutdown", flush=True)
    verify_maven_cache(project, maven_cache, audit["files"])
    verify_gradle_cache(project, gradle_cache, audit["files"])
