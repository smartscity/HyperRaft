#!/usr/bin/env python3
"""Run a credential-free, signed release rehearsal in a disposable checkout."""

import argparse
import json
import os
from pathlib import Path
import secrets
import shutil
import subprocess
import tempfile

from release_model import require
from snapshot_model import SnapshotIdentity


ROOT = Path(__file__).resolve().parents[2]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--snapshot", action="store_true")
    args = parser.parse_args()
    require(shutil.which("gpg") and shutil.which("gpgconf"), "GnuPG is required for a signed rehearsal")
    files = subprocess.check_output(["git", "ls-files", "-z"], cwd=ROOT).decode().split("\0")
    with tempfile.TemporaryDirectory(prefix="hr-") as directory:
        temp = Path(directory)
        checkout = temp / "checkout"
        checkout.mkdir()
        for name in filter(None, files):
            source = ROOT / name
            require(not source.is_symlink(), f"Refusing to follow a checkout symlink: {name}")
            target = checkout / name
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(source, target)
        keyring = temp / "gpg"
        keyring.mkdir(mode=0o700)
        env = dict(os.environ)
        for name in ("CENTRAL_USERNAME", "CENTRAL_PASSWORD", "GPG_PRIVATE_KEY", "MAVEN_ARGS"):
            env.pop(name, None)
        env["GNUPGHOME"] = str(keyring)
        env["MAVEN_GPG_PASSPHRASE"] = secrets.token_urlsafe(32)
        settings = temp / "settings.xml"
        settings.write_text('<settings xmlns="http://maven.apache.org/SETTINGS/1.2.0"/>\n')
        maven = [str(checkout / "mvnw"), "-B", "-ntp", "-s", str(settings)]
        try:
            subprocess.run([
                "gpg", "--batch", "--pinentry-mode", "loopback", "--passphrase-fd", "0",
                "--quick-generate-key", "HyperRaft offline rehearsal <nobody@example.invalid>",
                "rsa3072", "sign", "1d",
            ], input=env["MAVEN_GPG_PASSPHRASE"] + "\n", text=True, env=env, check=True, timeout=120)
            subprocess.run(maven + ["versions:set", "-DnewVersion=0.0.0", "-DgenerateBackupPoms=false"],
                           cwd=checkout, env=env, check=True, timeout=300)
            profile = "snapshot" if args.snapshot else "release"
            if args.snapshot:
                source = subprocess.check_output(["git", "rev-parse", "HEAD"], cwd=ROOT, text=True).strip()
                identity = SnapshotIdentity.create(source, "v0.0.0-SNAPSHOT.1", "0.0.0")
                identity.prepare(checkout)
                audit = temp / "audit"
                audit.mkdir()
                (audit / "identity.json").write_text(json.dumps({"source_commit": source, "version": identity.version, "tag": identity.tag}))
                keys = subprocess.check_output(["gpg", "--with-colons", "--list-secret-keys"], env=env, text=True)
                env["SIGNING_FINGERPRINT"] = next(line.split(":")[9] for line in keys.splitlines() if line.startswith("fpr:"))
            subprocess.run(maven + ["-P" + profile, "-Dcentral.skipUpload=true", "-Dmaven.install.skip=true", "clean", "deploy"],
                           cwd=checkout, env=env, check=True, timeout=3600)
            destination = ROOT / ("target/snapshot-rehearsal" if args.snapshot else "target/release-rehearsal")
            destination.mkdir(parents=True, exist_ok=True)
            if args.snapshot:
                subprocess.run(["python3", "-B", "scripts/release/snapshot.py", "verify", "--output", str(audit)],
                               cwd=checkout, env=env, check=True, timeout=180)
                for name in ("tests.json", "gates.md", "staged.json"):
                    shutil.copyfile(audit / name, destination / name)
                consumer = temp / "consumer"
                shutil.copytree(checkout / "scripts/release/consumer", consumer)
                pom = consumer / "pom.xml"
                pom.write_text(pom.read_text().replace("SNAPSHOT_VERSION", identity.version))
                env["JAVA_TOOL_OPTIONS"] = "--add-exports=java.base/jdk.internal.misc=ALL-UNNAMED --add-opens=java.base/sun.nio.ch=ALL-UNNAMED"
                subprocess.run(maven + ["-f", str(pom), "-Dmaven.repo.local=" + str(checkout / "target/central-deferred"),
                                       "clean", "compile", "exec:java"], cwd=consumer, env=env, check=True, timeout=900)
                print("Signed SNAPSHOT rehearsal and local consumer passed at 0.0.0-SNAPSHOT; remote publication/consumption NOT RUN.")
            else:
                for options in (["tests"], ["bundle", "--verify-signatures", "--bundle", "target/central-publishing/central-bundle.zip"]):
                    subprocess.run(["python3", "-B", "scripts/release/preflight.py", *options],
                                   cwd=checkout, env=env, check=True, timeout=120)
                for name in ("tests.json", "gates.md", "bundle.json"):
                    shutil.copyfile(checkout / "target/release-audit" / name, destination / name)
                print("Signed release rehearsal passed at disposable 0.0.0; no Central upload or real release attempted.")
        finally:
            # Retain test evidence even on failure, before deleting the disposable
            # checkout. Never copy its keyring, environment, settings or bundles.
            destination = ROOT / ("target/snapshot-rehearsal" if args.snapshot else "target/release-rehearsal")
            for report in checkout.glob("hyperraft-*/target/surefire-reports/*"):
                if report.is_file() and report.suffix in (".xml", ".txt"):
                    target = destination / "test-reports" / report.relative_to(checkout)
                    target.parent.mkdir(parents=True, exist_ok=True)
                    shutil.copyfile(report, target)
            subprocess.run(["gpgconf", "--kill", "all"], env=env, check=False)


if __name__ == "__main__":
    main()
