"""Bind native held-ACK correctness evidence to the actual measured binaries.

The reviewed upstream source record is a separate, previously executed review.
Neither its presence nor configured window numbers replace the native gate.
This module only reads/copies evidence; it issues no requests or network calls.
"""
import hashlib
import re
import shutil
from pathlib import Path

from normal_write_source_qualification import WINDOW_POLICY
from plan import read_json, write_json

REPOSITORY = Path(__file__).resolve().parents[2]
SOURCE_REVIEW = REPOSITORY / ('docs/benchmark/analysis/2026-11-14-write-performance-five/'
                            'publication/fairness/jraft-source-review.json')
FILES = ('hyperraft.json', 'jraft.json', 'jraft-source-review.json')


def digest(path):
    if path.is_symlink() or not path.is_file():
        raise ValueError('missing or linked native window evidence')
    return hashlib.sha256(path.read_bytes()).hexdigest()


def require_source_review(path):
    if digest(path) != WINDOW_POLICY['sourceReviewReceiptSha256']:
        raise ValueError('reviewed upstream source receipt changed')
    proof = read_json(path)
    replicator = proof.get('files', {}).get('core/Replicator.java', {})
    if (proof.get('version') != WINDOW_POLICY['jraftVersion']
            or proof.get('sourceArtifactSha256') != WINDOW_POLICY['jraftSourceArtifactSha256']
            or replicator.get('sourceJarSha256') != WINDOW_POLICY['jraftReplicatorSourceSha256']
            or replicator.get('githubTagSha256') != WINDOW_POLICY['jraftReplicatorSourceSha256']
            or replicator.get('identicalBytes') is not True):
        raise ValueError('reviewed upstream source identity differs')
    return dict(status='SOURCE_REVIEWED', receiptSha256=digest(path),
                currentRunnerSourceDownload=False, nativeBinaryQualification='SEPARATE')


def binary_identity(files, harness):
    jraft = [(path, sha) for path, sha in files.items() if Path(path).name == 'jraft-core-1.4.1.jar']
    if len(jraft) != 1 or harness not in files:
        raise ValueError('one actual common harness and JRaft core binary required')
    result = dict(agentJarName=Path(harness).name, agentJarSha256=files[harness],
                  jraftCoreJarName=Path(jraft[0][0]).name, jraftCoreJarSha256=jraft[0][1])
    if any(not isinstance(result[key], str) or not re.fullmatch(r'[a-f0-9]{64}', result[key])
           or result[key] == '0' * 64 for key in ('agentJarSha256', 'jraftCoreJarSha256')):
        raise ValueError('invalid actual binary digest')
    return result


def validate(proof, engine, source, binaries):
    expected = dict(schemaVersion='native-window-qualification-v1', status='PASS', engine=engine,
        jraftVersion='1.4.1', codec='LEGACY', requestBytes=29, setupRequests=1,
        measuredPerformance=False, nativeConfiguredWindow=2 if engine == 'HYPERRAFT' else 1,
        effectiveDataWindow=2, maxEntries=32, maxBodyBytes=49152,
        thirdFullBatchEligible=True, thirdDataRequestBlocked=True,
        releasedBusinessResults=128, replicaStatesAgree=True)
    if engine not in ('HYPERRAFT', 'JRAFT') or any(type(proof.get(key)) is not type(value)
            or proof.get(key) != value for key, value in expected.items()):
        raise ValueError('native window population or correctness outcome differs')
    identity = proof.get('identity', {})
    if (not re.fullmatch(r'[a-f0-9]{40}', source.get('commit', ''))
            or source.get('dirty') is not False or identity.get('gitDirty') is not False
            or identity.get('gitCommit') != source.get('commit')
            or any(identity.get(key) != value for key, value in binaries.items())):
        raise ValueError('native window source or actual loaded binary mismatch')
    agents = [arg for arg in identity.get('jvmArguments', []) if arg.startswith('-javaagent:')]
    if (len(agents) != 1 or Path(agents[0][len('-javaagent:'):].split('=', 1)[0]).name != binaries['agentJarName']
            or '-Dhyperraft.diagnostics=true' not in identity.get('jvmArguments', [])):
        raise ValueError('native window must use the common actual agent')
    for name in ('hyperraftWindowClassSha256', 'jraftReplicatorClassSha256'):
        if not re.fullmatch(r'[a-f0-9]{64}', identity.get(name, '')) or identity[name] == '0' * 64:
            raise ValueError('native window loaded class identity missing')
    base, eligible = proof.get('baseIndex'), proof.get('eligibleThrough')
    if type(base) is not int or base < 1 or type(eligible) is not int or eligible != base + 128:
        raise ValueError('native window accepted request/index population differs')
    details = proof.get('qualification', {})
    peers, refusals, held = details.get('peers', {}), details.get('nativeRefusal', []), details.get('heldNanos')
    if (not isinstance(peers, dict) or len(peers) != 2 or not isinstance(refusals, list) or len(refusals) != 2
            or type(held) is not int or not 25_000_000 <= held < 250_000_000):
        raise ValueError('native window needs two peers and a bounded pre-retry observation')
    for peer in peers.values():
        ranges = peer.get('ranges', [])
        if len(ranges) != 2 or peer.get('acknowledgements') != 2 or peer.get('retries') != 0:
            raise ValueError('native window must hold exactly two real data ACKs without retries')
        next_index, term, sizes = base + 1, None, []
        for item in ranges:
            if (any(type(item.get(key)) is not int for key in ('term', 'first', 'last'))
                    or item['term'] < 1 or item['first'] != next_index
                    or not 1 <= item['last'] - item['first'] + 1 <= 32
                    or (term is not None and term != item['term'])):
                raise ValueError('native window data ranges are not two ordered contiguous batches')
            term, next_index = item['term'], item['last'] + 1
            sizes.append(item['last'] - item['first'] + 1)
        if (eligible - (next_index - 1) < 32 or peer.get('maxEntries') != max(sizes)
                or peer.get('maxBodyBytes') != 29 * max(sizes)
                or any(type(peer.get(key)) is not int or peer[key] < 0 for key in ('heartbeats', 'probes'))):
            raise ValueError('native window third batch or business-data byte evidence differs')
    if len({item.get('peer') for item in refusals}) != 2:
        raise ValueError('duplicate native owner refusal')
    for item in refusals:
        if (item.get('nativeInflights') != 2 or item.get('allowsNextData') is not False
                or (engine == 'JRAFT' and item.get('getNextSendIndex') != -1)):
            raise ValueError('native owner did not refuse the third eligible data request')
    return dict(status='PASS', engine=engine, effectiveDataWindow=2, nativeConfiguredWindow=expected['nativeConfiguredWindow'],
        setupRequests=1, qualificationRequests=128, timedCases=0, dataPeers=2,
        heldNanos=held, codec='LEGACY', requestBytes=29, maximumBusinessDataBytes=max(p['maxBodyBytes'] for p in peers.values()),
        bodyThresholdBoundaryTested=False, checkpointsTested=['FINAL'], sbeWindowSeparatelyTested=False)


def details(folder, source, files, harness):
    if folder.is_symlink():
        raise ValueError('linked native window directory')
    for name in FILES:
        digest(folder / name)
    binary_proof = binary_identity(files, harness)
    return dict(sourceReview=require_source_review(folder / FILES[2]), binaries=binary_proof,
        engines={engine: validate(read_json(folder / name), engine, source, binary_proof)
                 for name, engine in zip(FILES[:2], ('HYPERRAFT', 'JRAFT'))})


def preserve(original, output, source, files, harness):
    """Preserve the already executed build fixtures, with no additional workload."""
    if original.is_symlink():
        raise ValueError('linked native window fixture root')
    require_source_review(SOURCE_REVIEW)
    for name, engine in zip(FILES[:2], ('HYPERRAFT', 'JRAFT')):
        digest(original / name)
        validate(read_json(original / name), engine, source, binary_identity(files, harness))
    output.mkdir(parents=True, exist_ok=False)
    originals = {name: digest(original / name) for name in FILES[:2]}
    originals[FILES[2]] = digest(SOURCE_REVIEW)
    for name in FILES[:2]:
        shutil.copyfile(original / name, output / name)
    shutil.copyfile(SOURCE_REVIEW, output / FILES[2])
    if {name: digest(output / name) for name in FILES} != originals:
        raise ValueError('native window original bytes changed during preservation')
    proof = dict(status='PASS', purpose='NATIVE_WINDOW_CORRECTNESS_ONLY', timedCases=0,
        source=source, harness=harness, files=originals, details=details(output, source, files, harness))
    write_json(output / 'binding.json', proof)
    return proof


def require(folder, source, files, harness):
    digest(folder / 'binding.json')
    proof = read_json(folder / 'binding.json')
    expected = dict(status='PASS', purpose='NATIVE_WINDOW_CORRECTNESS_ONLY', timedCases=0,
        source=source, harness=harness, files={name: digest(folder / name) for name in FILES},
        details=details(folder, source, files, harness))
    if proof != expected:
        raise ValueError('native window original evidence or binary binding drift')
    return proof
