#!/usr/bin/env python3
"""Bounded owner-progress experiment using the existing fixed-work executor."""
import argparse
import hashlib
import json
import os
from pathlib import Path
import subprocess
import tarfile

from normal_five_changes import Experiment, compatibility, execute, reduce_output, schedule

BASE = 'dccd50191be7eab0bab8738cc63e41541409f86e'
R4 = '3e4935c474a4343d1e8cd304d7bbd4e8ca5d9c09'
PACKAGE = 'hyperraft-runtime/src/main/java/io/hyperraft/runtime/replica/'
FILES = ['ReplicaAgent.java', 'ReplicaInbox.java', 'ReplicaStorage.java', 'LeaderReplicationFlow.java']
VARIANTS = (
    ('F00', 'f00', 'HYPERRAFT', 'SHARED', 1),
    ('F10', 'f10', 'HYPERRAFT', 'SHARED', 1),
    ('F01', 'f01', 'HYPERRAFT', 'SHARED', 1),
    ('R5_W1', 'base', 'HYPERRAFT', 'SHARED', 1),
    ('ACK_ONLY', 'ack', 'HYPERRAFT', 'SHARED', 1),
    ('COMMIT_ONLY', 'commit', 'HYPERRAFT', 'SHARED', 1),
    ('CANDIDATE_W1', 'r5', 'HYPERRAFT', 'SHARED', 1),
    ('CANDIDATE_W2', 'r5', 'HYPERRAFT', 'SHARED', 2),
    ('CANDIDATE_W4', 'r5', 'HYPERRAFT', 'SHARED', 4),
    ('J_SHARED', 'r5', 'JRAFT', 'SHARED', 1),
)
EXPERIMENT = Experiment(VARIANTS, admission=True)


def validate(output):
    """Require identical non-Runtime binaries, including the common business model."""
    summary = reduce_output(output, experiment=EXPERIMENT)
    receipt = json.loads((output/'receipt.json').read_text())
    reference = None
    for jars in receipt['binaries'].values():
        shared = {Path(path).name: digest for path, digest in jars.items()
                  if not Path(path).name.startswith('hyperraft-runtime-')}
        if reference is not None and shared != reference:
            raise ValueError('non-Runtime binary differs across owner controls')
        reference = shared
    return summary


def recipe(kind, head):
    refs = dict.fromkeys(FILES, BASE)
    if kind in ('f00', 'f01'):
        refs['ReplicaAgent.java'] = R4
    if kind in ('f00', 'f10'):
        refs['ReplicaInbox.java'] = R4
    if kind == 'ack':
        refs['ReplicaAgent.java'] = head
    if kind == 'commit':
        refs['ReplicaStorage.java'] = refs['LeaderReplicationFlow.java'] = head
    if kind not in ('f00', 'f01', 'f10', 'base', 'ack', 'commit'):
        raise ValueError('unknown source control')
    return refs


def build_controls(root, output, baseline=BASE, control_recipes=None, extra_files=(), control_transform=None):
    """Materialize auditable source controls, not additional user worktrees."""
    output.mkdir(parents=True, exist_ok=False)
    head = subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=root, text=True).strip()
    changed = subprocess.check_output(['git', 'diff', '--name-only', baseline, head, '--',
                                      ':(glob)hyperraft-*/src/main/**'], cwd=root, text=True).splitlines()
    allowed = {PACKAGE+name for name in (*FILES, *extra_files)}
    if any(path not in allowed and not path.startswith('hyperraft-benchmark/') for path in changed):
        raise ValueError('unmodelled production change would contaminate source controls')
    archive = output/'source.tar'
    subprocess.run(['git', 'archive', '--format=tar', '-o', str(archive), head], cwd=root, check=True)
    roots = {'r5': str(root)}
    provenance = {'harnessCommit': head, 'baselineCommit': baseline, 'prePhase5Commit': R4,
                  'controls': {}, 'note': 'Derived local commits identify source controls, not upstream revisions.'}
    if control_recipes:
        provenance.pop('prePhase5Commit')
    recipes = control_recipes(head) if control_recipes else {key: recipe(key, head) for key in ['f00', 'f10', 'f01', 'base', 'ack', 'commit']}
    for key, refs in recipes.items():
        checkout = output/key
        checkout.mkdir()
        with tarfile.open(archive) as source:
            source.extractall(checkout, filter='data')
        files = {}
        for name, ref in refs.items():
            data = subprocess.check_output(['git', 'show', f'{ref}:{PACKAGE}{name}'], cwd=root)
            (checkout/PACKAGE/name).write_bytes(data)
            files[PACKAGE+name] = dict(sourceCommit=ref, sha256=hashlib.sha256(data).hexdigest())
        if control_transform:
            files.update(control_transform(checkout, key))
        subprocess.run(['git', 'init', '-q', '-b', 'fixture'], cwd=checkout, check=True)
        subprocess.run(['git', 'add', '.'], cwd=checkout, check=True)
        stamp = subprocess.check_output(['git', 'show', '-s', '--format=%cI', head], cwd=root, text=True).strip()
        env = dict(os.environ, GIT_AUTHOR_DATE=stamp, GIT_COMMITTER_DATE=stamp)
        subprocess.run(['git', '-c', 'user.name=Benchmark source fixture',
                        '-c', 'user.email=benchmark@invalid', '-c', 'commit.gpgsign=false',
                        '-c', 'core.hooksPath=/dev/null', 'commit', '-qm',
                        f'test(benchmark): materialize {key} owner-progress source control\n\n'
                        f'- Common source: {head}\n- Explicit substitutions recorded in control-sources.json\n'
                        'Validation: NOT_RUN; compatibility required before timing\nBenchmark: NOT_RUN'],
                       cwd=checkout, env=env, check=True)
        derived = subprocess.check_output(['git', 'rev-parse', 'HEAD'], cwd=checkout, text=True).strip()
        provenance['controls'][key] = dict(derivedLocalCommit=derived, files=files)
        (output/'control-sources.json').write_text(json.dumps(provenance, indent=2)+'\n')
        with (output/(key+'-build.log')).open('w') as log:
            subprocess.run(['./gradlew', ':hyperraft-runtime:jar', '--no-daemon', '--console=plain'],
                           cwd=checkout, stdout=log, stderr=subprocess.STDOUT, check=True)
        # All other dependencies and the harness are byte-identical to the current distribution.
        import shutil
        target = checkout/'hyperraft-benchmark/build/install/hyperraft-benchmark/lib'
        shutil.copytree(root/'hyperraft-benchmark/build/install/hyperraft-benchmark/lib', target)
        jars = list((checkout/'hyperraft-runtime/build/libs').glob('hyperraft-runtime-*.jar'))
        jars = [p for p in jars if not p.name.endswith(('-sources.jar', '-javadoc.jar'))]
        if len(jars) != 1:
            raise ValueError('exactly one compiled runtime jar required')
        shutil.copy2(jars[0], target/jars[0].name)
        roots[key] = str(checkout)
        print(key+': source materialized and runtime built', flush=True)
    (output/'roots.json').write_text(json.dumps(roots, indent=2)+'\n')
    archive.unlink()


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('command', choices=['build', 'compatibility', 'run', 'validate'])
    parser.add_argument('--roots', type=Path)
    parser.add_argument('--output', type=Path, required=True)
    parser.add_argument('--data-root', type=Path)
    args = parser.parse_args()
    if args.command == 'build':
        build_controls(Path.cwd(), args.output.resolve())
    elif args.command == 'validate':
        validate(args.output.resolve())
    else:
        roots = {k: Path(v) for k, v in json.loads(args.roots.read_text()).items()}
        function = compatibility if args.command == 'compatibility' else execute
        function(roots, args.output.resolve(), args.data_root.resolve(), experiment=EXPERIMENT)
        if args.command == 'run':
            validate(args.output.resolve())
