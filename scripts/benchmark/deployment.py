"""Strict SSH inventory and bounded artifact packaging; never infer host identity."""
from __future__ import annotations

import hashlib
import io
import ipaddress
import re
import tarfile
from pathlib import Path, PurePosixPath

from plan import read_json

MAX_ARCHIVE = 128 * 1024 * 1024
MAX_EXPANDED = 256 * 1024 * 1024


def inventory(path):
    value = read_json(path)
    if set(value) != {"schemaVersion", "client", "servers"} or value["schemaVersion"] != 1:
        raise ValueError("inventory requires schemaVersion, client and servers")
    if not isinstance(value["servers"], list) or len(value["servers"]) not in (3, 5):
        raise ValueError("inventory needs 3 or 5 servers")
    common = {"ssh", "host", "root", "javaHome", "cpuSet", "hardwareId", "environmentId", "storageId"}
    endpoints = set()
    for role, host in [("client", value["client"])] + [("server", h) for h in value["servers"]]:
        extra = {"replyPort"} if role == "client" else {"port", "controlPort"}
        if set(host) != common | extra:
            raise ValueError("unexpected/missing inventory host fields")
        if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_.@-]{0,127}", host["ssh"]):
            raise ValueError("ssh must be a host alias, not command options")
        address = ipaddress.IPv4Address(host["host"])
        if address.is_unspecified or address.is_multicast or address.is_loopback:
            raise ValueError("SSH inventory requires concrete non-loopback IPv4 addresses")
        for field in ("root", "javaHome"):
            root = PurePosixPath(host[field])
            if not root.is_absolute() or ".." in root.parts or str(root) != host[field] or len(root.parts) < 3:
                raise ValueError("host paths must be absolute normalized lab directories")
        for field in ("hardwareId", "environmentId", "storageId"):
            if not isinstance(host[field], str) or not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_.-]{0,127}", host[field]) or host[field] == "UNKNOWN":
                raise ValueError(f"explicit operator evidence required: {field}")
        cpus = host["cpuSet"]
        if not isinstance(cpus, list) or not cpus or len(set(cpus)) != len(cpus) or any(type(c) is not int or not 0 <= c < 4096 for c in cpus):
            raise ValueError("cpuSet must list unique nonnegative CPU IDs")
        for field in extra:
            port = host[field]
            if type(port) is not int or not 1024 <= port <= 65535 or (host["host"], port) in endpoints:
                raise ValueError("invalid or overlapping host endpoint")
            endpoints.add((host["host"], port))
    hosts = [value["client"]] + value["servers"]
    for index, left in enumerate(hosts):
        for right in hosts[index + 1:]:
            same_host = any(left[key] == right[key] for key in ("hardwareId", "host", "ssh"))
            if same_host and set(left["cpuSet"]) & set(right["cpuSet"]):
                raise ValueError("co-located processes must have disjoint CPU sets")
    return value


def package(distribution):
    """Transfer installed bytes and this launcher, never repository credentials/data."""
    output = io.BytesIO()
    with tarfile.open(fileobj=output, mode="w:gz") as archive:
        for name in ("bin", "lib"):
            for path in sorted((distribution / name).rglob("*")):
                if path.is_symlink():
                    raise ValueError("distribution symlinks are unsupported")
                if path.is_file():
                    archive.add(path, arcname="distribution/" + path.relative_to(distribution).as_posix(), recursive=False)
        archive.add(distribution / "benchmark-build.json", arcname="distribution/benchmark-build.json", recursive=False)
        for path in sorted(Path(__file__).parent.glob("*.py")):
            if not path.name.startswith("test_"):
                archive.add(path, arcname="scripts/benchmark/" + path.name, recursive=False)
    data = output.getvalue()
    if len(data) > MAX_ARCHIVE:
        raise ValueError("deployment bundle exceeds 128 MiB")
    return data, hashlib.sha256(data).hexdigest()


def extract(data, destination):
    """Reject links/traversal before writing any collected artifact."""
    if len(data) > MAX_ARCHIVE:
        raise ValueError("archive too large")
    with tarfile.open(fileobj=io.BytesIO(data), mode="r:gz") as archive:
        members = archive.getmembers()
        total = 0
        seen = set()
        for member in members:
            name = PurePosixPath(member.name)
            total += member.size
            if name.is_absolute() or ".." in name.parts or not member.isfile() or member.name in seen or total > MAX_EXPANDED:
                raise ValueError("unsafe artifact archive")
            seen.add(member.name)
            if not (destination / member.name).resolve().is_relative_to(destination.resolve()):
                raise ValueError("artifact escapes destination")
        for member in members:
            target = destination / member.name
            target.parent.mkdir(parents=True, exist_ok=True)
            with target.open("xb") as output:
                output.write(archive.extractfile(member).read())


# Sent as fixed Python code over SSH. Only a new, private run directory is writable.
# The SHA is verified before parsing; symlinks, devices and traversal are rejected.
BOOTSTRAP = r'''
import hashlib, io, json, os, pathlib, shutil, sys, tarfile
root = pathlib.Path(sys.argv[1])
expected = sys.argv[2]
data = sys.stdin.buffer.read(128 * 1024 * 1024 + 1)
if len(data) > 128 * 1024 * 1024 or hashlib.sha256(data).hexdigest() != expected:
    raise ValueError("bundle digest mismatch")
if root.parent.resolve() != root.parent or not root.parent.is_dir():
    raise ValueError("lab root must exist without symlink ancestors")
root.mkdir(mode=0o700)
try:
    with tarfile.open(fileobj=io.BytesIO(data), mode="r:gz") as archive:
        members = archive.getmembers()
        total, seen = 0, set()
        for member in members:
            path = pathlib.PurePosixPath(member.name)
            total += member.size
            if path.is_absolute() or ".." in path.parts or not member.isfile() or member.name in seen or total > 256 * 1024 * 1024:
                raise ValueError("unsafe bundle")
            seen.add(member.name)
        for member in members:
            path = root / member.name
            path.parent.mkdir(parents=True, exist_ok=True)
            with path.open("xb") as output:
                shutil.copyfileobj(archive.extractfile(member), output)
            path.chmod(0o755 if member.name.startswith("distribution/bin/") else 0o600)
    (root / "bundle.sha256").write_text(expected)
    (root / "benchmark-owner.json").write_text(json.dumps({"root": str(root), "bundleSha256": expected}))
except BaseException:
    shutil.rmtree(root)
    raise
'''
