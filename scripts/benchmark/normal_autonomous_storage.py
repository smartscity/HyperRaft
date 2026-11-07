#!/usr/bin/env python3
"""Same-run storage-consumer comparison with an explicit capacity-only control."""
import argparse
import hashlib
import json
from pathlib import Path
from normal_owner_progress import build_controls, PACKAGE
from normal_five_changes import Experiment, compatibility, execute, reduce_output

BASE = 'fe916b7bbdf51114b9ca1ec04f26e2818710f8a6'
RESTORED = ('ReplicaAgent.java', 'ReplicaInbox.java', 'ReplicaProtocol.java', 'ReplicaStorage.java',
            'LeaderAppendFlow.java', 'LeaderReplicationFlow.java', 'AppendMailbox.java', 'PendingLeaderAppends.java')
EXTRA = (*RESTORED, 'OrderedStorageQueue.java', 'StorageWrite.java', 'LeaderLogReservations.java', 'AppendCapacity.java')
EXPERIMENT = Experiment(tuple((name + suffix, runtime, engine, 'SHARED', window)
    for window, suffix in [(1, '_W1'), (2, '_W2')]
    for name, runtime, engine in [('BASE', 'base', 'HYPERRAFT'), ('WIDE', 'wide', 'HYPERRAFT'),
                                  ('CANDIDATE', 'r5', 'HYPERRAFT'), ('J', 'r5', 'JRAFT')]),
    admission=True, align_jraft=True)
# Preserve the established default-window JRaft report key.
EXPERIMENT = Experiment(tuple((('J_SHARED' if name == 'J_W1' else name), *rest)
    for name, *rest in EXPERIMENT.variants), admission=True, align_jraft=True)


def recipes(head):
    return {key: dict.fromkeys(RESTORED, BASE) for key in ['base', 'wide']}


def widen(source):
    """Change only pending capacity; keep owner-driven dispatch and batch policy."""
    substitutions = [('2 * settings.maxEntries()', 'settings.capacity()'),
                     ('2L * settings.maxBytes()', 'settings.queuedBytes()')]
    for old, new in substitutions:
        if source.count(old) != 2:
            raise ValueError('capacity-control source differs from its pinned template')
        source = source.replace(old, new)
    return source.replace('At most two configured\n * batches wait here',
                          'Configured entry and byte credits bound work waiting here')


def transform(checkout, key):
    if key != 'wide':
        return {}
    name = PACKAGE + 'PendingLeaderAppends.java'
    file = checkout/name
    original = file.read_bytes()
    file.write_text(widen(original.decode()))
    return {name: dict(sourceCommit=BASE, originalSha256=hashlib.sha256(original).hexdigest(),
        sha256=hashlib.sha256(file.read_bytes()).hexdigest(),
        transformation='Only replace the two-batch pending count/byte bounds with configured capacity/queuedBytes; retain owner-driven flushing.')}


def validate(output):
    summary = reduce_output(output, experiment=EXPERIMENT)
    receipt = json.loads((output/'receipt.json').read_text())
    shared = [{Path(path).name: digest for path, digest in jars.items()
               if not Path(path).name.startswith('hyperraft-runtime-')}
              for jars in receipt['binaries'].values()]
    if any(jars != shared[0] for jars in shared):
        raise ValueError('non-runtime binary differs')
    for sample, case in zip(summary['samples'], receipt['cases']):
        if '-Dbenchmark.alignJraft=true' not in case['command']:
            raise ValueError('native alignment missing')
        if sample['engine'] != 'JRAFT' and sample['kind'] == 'diagnostic':
            continue
        filename = 'account.json' if sample['kind'] == 'diagnostic' else 'matrix.json'
        native = json.loads((output/sample['folder']/filename).read_text())['nativeSettings']
        expected = (dict(maxReplicatorInflightMsgs=sample['window'], maxEntriesSize=32,
                         maxByteCountPerRpc=49152, applyBatch=32, pipeline=True,
                         sync=True, syncMeta=True, disruptorBufferSize=4096)
                    if sample['engine'] == 'JRAFT' else
                    dict(replicationWindowRequested=sample['window'], appendEntries=32, appendBytes=49152))
        if any(native.get(k) != v for k, v in expected.items()):
            raise ValueError('native option mismatch: ' + sample['name'])
    return summary


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('command', choices=['build', 'compatibility', 'run', 'validate'])
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--roots', type=Path)
    parser.add_argument('--data-root', type=Path)
    args = parser.parse_args()
    if args.command == 'build':
        build_controls(Path.cwd(), args.output.resolve(), BASE, recipes, EXTRA, transform)
    elif args.command == 'validate':
        validate(args.output.resolve())
    else:
        roots = {k: Path(v) for k, v in json.loads(args.roots.read_text()).items()}
        action = execute if args.command == 'run' else compatibility
        action(roots, args.output.resolve(), args.data_root.resolve(), experiment=EXPERIMENT)
        if args.command == 'run':
            validate(args.output.resolve())
