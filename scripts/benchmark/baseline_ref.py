#!/usr/bin/env python3
"""Resolve an explicit immutable commit or release tag, never an implicit branch."""
import re
import subprocess
import sys


def resolve(value):
    if not value or value.startswith('-'):
        raise ValueError('baseline_ref must be a full commit SHA or release tag')
    reference = value if re.fullmatch(r'[0-9a-fA-F]{40}', value) else 'refs/tags/' + value.removeprefix('refs/tags/')
    sha = subprocess.check_output(['git', 'rev-parse', '--verify', '--end-of-options',
                                   reference + '^{commit}'], text=True, timeout=10).strip()
    if not re.fullmatch(r'[0-9a-f]{40}', sha):
        raise ValueError('baseline ref did not resolve to a commit')
    return sha


if __name__ == '__main__':
    print(resolve(sys.argv[1]))
