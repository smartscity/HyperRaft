#!/usr/bin/env python3
"""Legacy configured-window experiment starting from the measured COMMIT_ONLY source."""
import argparse
import json
from pathlib import Path
from normal_owner_progress import build_controls, PACKAGE
from normal_five_changes import Experiment, execute, compatibility, reduce_output

BASE = '4fc6c8a647c0a46545ca2c795f1f083991219c95'
PRE_ACK = 'dccd50191be7eab0bab8738cc63e41541409f86e'
EXPERIMENT = Experiment((
    ('COMMIT_BASE', 'base', 'HYPERRAFT', 'SHARED', 1),
    ('WAKE_ONLY', 'wake', 'HYPERRAFT', 'SHARED', 1),
    ('ORDER_ONLY', 'order', 'HYPERRAFT', 'SHARED', 1),
    ('CANDIDATE_W1', 'r5', 'HYPERRAFT', 'SHARED', 1),
    ('CANDIDATE_W2', 'r5', 'HYPERRAFT', 'SHARED', 2),
    ('J_SHARED', 'r5', 'JRAFT', 'SHARED', 1),
    ('J_W2', 'r5', 'JRAFT', 'SHARED', 2),
), admission=True, align_jraft=True)


def recipes(head):
    base = {'ReplicaAgent.java': PRE_ACK, 'ReplicaStorage.java': BASE,
            'LeaderAppendFlow.java': BASE}
    return {'base': base, 'wake': dict(base, **{'ReplicaStorage.java': head}),
            'order': dict(base, **{'LeaderAppendFlow.java': head})}


def validate(output):
    summary = reduce_output(output, experiment=EXPERIMENT)
    receipt = json.loads((output/'receipt.json').read_text())
    shared = [{Path(k).name:v for k,v in jars.items() if not Path(k).name.startswith('hyperraft-runtime-')}
              for jars in receipt['binaries'].values()]
    if any(value != shared[0] for value in shared):
        raise ValueError('common harness/dependencies differ')
    for sample, case in zip(summary['samples'], receipt['cases']):
        if '-Dbenchmark.alignJraft=true' not in case['command']:
            raise ValueError('alignment was not enabled')
        if sample['kind'] == 'diagnostic' and sample['engine'] != 'JRAFT':
            continue
        filename = 'account.json' if sample['kind'] == 'diagnostic' else 'matrix.json'
        native = json.loads((output/sample['folder']/filename).read_text())['nativeSettings']
        if sample['engine'] == 'JRAFT':
            expected = dict(maxReplicatorInflightMsgs=sample['window'], maxEntriesSize=32,
                            maxByteCountPerRpc=49152, applyBatch=32, pipeline=True, sync=True, syncMeta=True)
        else:
            expected = dict(replicationWindowRequested=sample['window'], appendEntries=32, appendBytes=49152)
        if any(native.get(k) != v for k,v in expected.items()):
            raise ValueError('actual native options do not match: '+sample['name'])
    return summary


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('command', choices=['build','compatibility','run','validate'])
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--roots', type=Path)
    parser.add_argument('--data-root', type=Path)
    args = parser.parse_args()
    if args.command == 'build':
        build_controls(Path.cwd(), args.output.resolve(), BASE, recipes,
                       ('LeaderAppendFlow.java','StorageCompletionSignal.java'))
    elif args.command == 'validate':
        validate(args.output.resolve())
    else:
        roots = {k:Path(v) for k,v in json.loads(args.roots.read_text()).items()}
        function = execute if args.command == 'run' else compatibility
        function(roots,args.output.resolve(),args.data_root.resolve(),experiment=EXPERIMENT)
        if args.command == 'run':
            validate(args.output.resolve())
