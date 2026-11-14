"""Qualify existing native receipt evidence without issuing any workload."""
import hashlib
import json
import shutil
from pathlib import Path

from normal_delivery_wait_analysis import analyze as wait_analysis
from normal_single_analysis import analyze as single_analysis
from normal_atomic_analysis import analyze as atomic_analysis
from normal_delivery_analysis import analyze as delivery_analysis
from normal_write_source_qualification import retirement_signature
from plan import read_json, write_json

REPOSITORY = Path(__file__).resolve().parents[2]
FILES = ('single.json', 'environment.json', 'stages.jfr', 'stages.jfr.jsonl', 'stages.jfr.metadata.json')


def wait_detail(folder, barriers, expected):
    if barriers.get('status') != 'PASS' or barriers.get('count') != expected:
        raise ValueError('incomplete retirement barrier population')
    detail = wait_analysis(folder, barriers)
    if detail.get('status') != 'PASS' or detail.get('count') != expected:
        raise ValueError('incomplete seven-operation retirement population')
    return dict(status='PASS', requests=expected, operationsPerRequest=7)


def atomic_finish(folder, commit):
    """Read the pinned signature, then require the actual agent's matching event."""
    signature = retirement_signature(REPOSITORY, commit)
    single = read_json(folder / 'single.json')
    if (single.get('engine') != 'HYPERRAFT' or single.get('diagnostic') is not True
            or single.get('atomicProbeProfile') is not True):
        raise ValueError('one diagnostic HyperRaft first-write fixture required')
    with (folder / 'stages.jfr.jsonl').open() as stream:
        events = [event for line in stream if (event := json.loads(line)).get('type') ==
                  'io.hyperraft.AtomicWriteProbe' and event.get('method') == signature['method']]
    if (len(events) != 1 or events[0].get('descriptor') != signature['descriptor']
            or events[0].get('failed') is not False
            or not isinstance(events[0].get('startNanos'), int)
            or not isinstance(events[0].get('endNanos'), int)
            or events[0]['startNanos'] > events[0]['endNanos']):
        raise ValueError('missing, duplicate, failed or mismatched native finish signature')
    return dict(status='PASS', calls=1, sourceSignature=signature)


def fixture_details(folder, commit):
    """The existing one-request native artifact also needs all parent/leaf closures."""
    sample = single_analysis(folder, expected_window=2)
    if sample['engine'] != 'HYPERRAFT' or not sample['diagnostic']:
        raise ValueError('native retirement fixture is not a diagnostic H first write')
    sample['atomic'] = atomic_analysis(folder, sample)
    delivery_analysis(folder, sample, require_startup=True)
    return dict(firstWrite='PASS', atomicHierarchy='PASS', deliveryOperations='PASS',
                atomicRetirement=atomic_finish(folder, commit))


def digests(folder):
    if folder.is_symlink() or any((folder / name).is_symlink() for name in FILES):
        raise ValueError('linked native retirement fixture')
    return {name: hashlib.sha256((folder / name).read_bytes()).hexdigest() for name in FILES}


def preserve(original, output, source, commit, harness_digest):
    """Copy the already executed final native first write, never create another case."""
    environment = read_json(original / 'environment.json')
    arguments = environment.get('jvmArguments', [])
    agents = [value[len('-javaagent:'):] for value in arguments if value.startswith('-javaagent:')]
    if (len(agents) != 1 or not Path(agents[0]).is_file()
            or hashlib.sha256(Path(agents[0]).read_bytes()).hexdigest() != harness_digest
            or '-Dbenchmark.atomicWriteProbes=true' not in arguments):
        raise ValueError('native retirement fixture did not use the current atomic agent')
    if (environment.get('gitCommit') != source['commit'] or environment.get('gitDirty') is not False):
        raise ValueError('native retirement fixture source mismatch')
    original_hashes = digests(original)
    details = fixture_details(original, commit)
    output.mkdir(parents=True, exist_ok=False)
    for name in FILES:
        shutil.copyfile(original / name, output / name)
    if digests(output) != original_hashes:
        raise ValueError('native retirement original bytes changed during preservation')
    proof = dict(status='PASS', purpose='NATIVE_ATOMIC_RETIREMENT_CORRECTNESS_ONLY', timedCases=0,
                 businessRequests=1, source=source, productionCheckpoint=commit,
                 harnessSha256=harness_digest, files=original_hashes, details=details)
    write_json(output / 'qualification.json', proof)
    return proof


def require(folder, source, commit, harness_digest):
    if (folder / 'qualification.json').is_symlink():
        raise ValueError('linked native retirement receipt')
    proof = read_json(folder / 'qualification.json')
    expected = dict(status='PASS', purpose='NATIVE_ATOMIC_RETIREMENT_CORRECTNESS_ONLY', timedCases=0,
                    businessRequests=1, source=source, productionCheckpoint=commit,
                    harnessSha256=harness_digest, files=digests(folder))
    if any(proof.get(key) != value for key, value in expected.items()):
        raise ValueError('native retirement fixture identity or original digest mismatch')
    environment = read_json(folder / 'environment.json')
    if environment.get('gitCommit') != source['commit'] or environment.get('gitDirty') is not False:
        raise ValueError('archived native retirement fixture source mismatch')
    if proof.get('details') != fixture_details(folder, commit):
        raise ValueError('native retirement signature or delivery qualification drift')
    return proof
