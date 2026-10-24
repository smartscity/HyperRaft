"""Bind an installed JVM harness to production sources and actual artifact bytes."""
from __future__ import annotations

import hashlib
import os
import subprocess
import sys
from pathlib import Path

from plan import digest, read_json, write_json

ROOT = Path(__file__).resolve().parents[2]


def code_fingerprint():
    paths = subprocess.check_output(['git', 'ls-files', '-z', '--cached', '--others',
                                     '--exclude-standard'], cwd=ROOT, timeout=15).split(b'\0')
    values = {}
    for raw in sorted(set(paths) - {b''}):
        relative = Path(os.fsdecode(raw))
        if ('src/main/' not in relative.as_posix() and not relative.name.endswith('.gradle.kts')
                and relative.name not in ('gradle.properties', 'gradle-wrapper.properties', 'libs.versions.toml')):
            continue
        path = ROOT / relative
        if path.is_symlink():
            raise ValueError('production source symlink is not supported for benchmark provenance')
        values[relative.as_posix()] = hashlib.sha256(path.read_bytes()).hexdigest() if path.is_file() else 'DELETED'
    return digest(values)


def artifacts(distribution):
    paths = sorted(p for directory in ('bin', 'lib') for p in (distribution / directory).rglob('*') if p.is_file())
    if not paths or not (distribution / 'bin/hyperraft-benchmark').is_file():
        raise ValueError('incomplete installed distribution')
    return {p.relative_to(distribution).as_posix(): hashlib.sha256(p.read_bytes()).hexdigest() for p in paths}


def stamp(distribution):
    distribution = Path(distribution)
    value = {'schemaVersion': 1, 'sourceCodeSha256': code_fingerprint(), 'artifacts': artifacts(distribution)}
    write_json(distribution / 'benchmark-build.json', value)


def verify(distribution):
    distribution = Path(distribution)
    value = read_json(distribution / 'benchmark-build.json')
    if value.get('schemaVersion') != 1 or value['sourceCodeSha256'] != code_fingerprint():
        raise ValueError('installed harness is stale; rebuild :hyperraft-benchmark:installDist')
    if value['artifacts'] != artifacts(distribution):
        raise ValueError('installed harness artifacts changed after build')
    return value


if __name__ == '__main__':
    stamp(Path(sys.argv[1]))
