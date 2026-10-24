"""Immutable raw run storage and a rebuildable local history index."""
from __future__ import annotations

import fcntl
import re
import shutil
import tempfile
from pathlib import Path

from plan import read_json
from reporting import collect_receipts, render, summarize


def archive(input_path, archive_root, run_id, shard):
    if not re.fullmatch(r'[A-Za-z0-9_-]{1,100}', run_id) or shard < 0:
        raise ValueError('invalid archive run/shard identity')
    input_path, archive_root = Path(input_path).resolve(), Path(archive_root).resolve()
    if archive_root.is_relative_to(input_path) or input_path.is_relative_to(archive_root):
        raise ValueError('archive and input must be separate trees')
    plan = read_json(input_path / 'plan.json')
    collect_receipts([input_path])
    archive_root.mkdir(parents=True, exist_ok=True)
    with (archive_root / '.archive.lock').open('a') as lock:
        fcntl.flock(lock, fcntl.LOCK_EX)
        run_root = archive_root / run_id
        run_root.mkdir(exist_ok=True)
        target = run_root / f'shard-{shard}'
        if target.exists():
            raise ValueError('archive identity already exists; raw evidence is immutable')
        with tempfile.TemporaryDirectory(prefix='.incoming-', dir=archive_root) as temporary:
            staged = Path(temporary) / 'shard'
            shutil.copytree(input_path, staged)
            staged.rename(target)
        plans = [read_json(p) for p in run_root.glob('shard-*/plan.json')]
        if any(p != plan for p in plans):
            raise ValueError('archive run contains conflicting plans; evidence retained')
        summary = summarize(plan, collect_receipts(list(run_root.glob('shard-*'))))
        render(summary, run_root / 'report')
        return sorted(archive_root.glob('*/report/summary.json'))
