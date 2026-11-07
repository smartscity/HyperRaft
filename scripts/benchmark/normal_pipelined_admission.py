#!/usr/bin/env python3
"""Bounded source-controlled comparison of accepted/durable admission separation."""
import argparse
import json
from pathlib import Path

from normal_owner_progress import build_controls
from normal_five_changes import Experiment, compatibility, execute, reduce_output

BASE = '52858aa3f4d273ba2a4166479af01d8fcbb02f6d'
EXPERIMENT = Experiment((
    ('BASE_W1', 'base', 'HYPERRAFT', 'SHARED', 1),
    ('CANDIDATE_W1', 'r5', 'HYPERRAFT', 'SHARED', 1),
    ('J_SHARED', 'r5', 'JRAFT', 'SHARED', 1),
    ('BASE_W2', 'base', 'HYPERRAFT', 'SHARED', 2),
    ('CANDIDATE_W2', 'r5', 'HYPERRAFT', 'SHARED', 2),
    ('J_W2', 'r5', 'JRAFT', 'SHARED', 2),
), admission=True, align_jraft=True)
RESTORED = ('ReplicaAgent.java', 'ReplicaInbox.java', 'ReplicaProtocol.java', 'LeaderAppendFlow.java')
EXTRA = ('ReplicaProtocol.java', 'LeaderAppendFlow.java', 'PendingLeaderAppends.java')


def recipes(head):
    return {'base': dict.fromkeys(RESTORED, BASE)}


def validate(output):
    summary = reduce_output(output, experiment=EXPERIMENT)
    receipt = json.loads((output/'receipt.json').read_text())
    shared = [{Path(k).name: v for k, v in jars.items()
               if not Path(k).name.startswith('hyperraft-runtime-')}
              for jars in receipt['binaries'].values()]
    if any(value != shared[0] for value in shared):
        raise ValueError('common non-runtime binaries differ')
    for sample, case in zip(summary['samples'], receipt['cases']):
        if '-Dbenchmark.alignJraft=true' not in case['command']:
            raise ValueError('native alignment is missing')
        if sample['engine'] != 'JRAFT' and sample['kind'] == 'diagnostic':
            continue
        filename = 'account.json' if sample['kind'] == 'diagnostic' else 'matrix.json'
        native = json.loads((output/sample['folder']/filename).read_text())['nativeSettings']
        expected = (dict(maxReplicatorInflightMsgs=sample['window'], maxEntriesSize=32,
                         maxByteCountPerRpc=49152, applyBatch=32, pipeline=True, sync=True, syncMeta=True)
                    if sample['engine'] == 'JRAFT' else
                    dict(replicationWindowRequested=sample['window'], appendEntries=32, appendBytes=49152))
        if any(native.get(k) != v for k, v in expected.items()):
            raise ValueError('native options differ: '+sample['name'])
    return summary


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('command', choices=['build', 'compatibility', 'run', 'validate'])
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--roots', type=Path)
    parser.add_argument('--data-root', type=Path)
    args = parser.parse_args()
    if args.command == 'build':
        build_controls(Path.cwd(), args.output.resolve(), BASE, recipes, EXTRA)
    elif args.command == 'validate':
        validate(args.output.resolve())
    else:
        roots = {k: Path(v) for k, v in json.loads(args.roots.read_text()).items()}
        action = execute if args.command == 'run' else compatibility
        action(roots, args.output.resolve(), args.data_root.resolve(), experiment=EXPERIMENT)
        if args.command == 'run':
            validate(args.output.resolve())
