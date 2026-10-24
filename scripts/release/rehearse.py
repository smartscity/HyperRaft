#!/usr/bin/env python3
"""Run a credential-free, signed release rehearsal in a disposable checkout."""

import os
from pathlib import Path
import secrets
import shutil
import subprocess
import tempfile

from release_model import require


ROOT = Path(__file__).resolve().parents[2]


def main():
    require(shutil.which("gpg") and shutil.which("gpgconf"), "GnuPG is required for a signed rehearsal")
    files = subprocess.check_output(["git", "ls-files", "-z"], cwd=ROOT).decode().split("\0")
    with tempfile.TemporaryDirectory(prefix="hyperraft-rehearsal-") as directory:
        temp = Path(directory)
        checkout = temp / "checkout"
        checkout.mkdir()
        for name in filter(None, files):
            source = ROOT / name
            require(not source.is_symlink(), f"Refusing to follow a checkout symlink: {name}")
            target = checkout / name
            target.parent.mkdir(parents=True, exist_ok=True)
            shutil.copy2(source, target)
        keyring = temp / "gnupg"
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
            subprocess.run(maven + ["-Prelease", "-Dcentral.skipUpload=true", "-Dmaven.install.skip=true", "clean", "deploy"],
                           cwd=checkout, env=env, check=True, timeout=3600)
            for args in (["tests"], ["bundle", "--verify-signatures", "--bundle", "target/central-publishing/central-bundle.zip"]):
                subprocess.run(["python3", "-B", "scripts/release/preflight.py", *args],
                               cwd=checkout, env=env, check=True, timeout=120)
            destination = ROOT / "target/release-rehearsal"
            destination.mkdir(parents=True, exist_ok=True)
            for name in ("tests.json", "gates.md", "bundle.json"):
                shutil.copyfile(checkout / "target/release-audit" / name, destination / name)
            print("Signed rehearsal passed at disposable version 0.0.0; no Central upload or real release was attempted.")
        finally:
            subprocess.run(["gpgconf", "--kill", "all"], env=env, check=False)


if __name__ == "__main__":
    main()
