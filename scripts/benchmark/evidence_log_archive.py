#!/usr/bin/env python3
"""Bounded secondary evidence backup through ordered, checksummed Actions log frames.

Only existing controlled benchmark evidence is archived. Measurement/cold trees
must exactly match their original manifests, including their case logs and JFR.
An explicit GATE_FAILURE archive preserves pre-measurement failure evidence only;
its separate manifest requires both measurement/cold roots to be absent and never
qualifies a benchmark. The default mode still requires a measured population.
No original file or manifest is rewritten, and this transport does not qualify
benchmark results. Restoration validates into a private staging directory before
publishing a new destination; it never extracts archive paths with extractall.
"""
import argparse
import base64
from dataclasses import dataclass
import hashlib
import json
import lzma
import math
from pathlib import Path, PurePosixPath
import re
import stat
import sys
import tarfile
import tempfile

PREFIX = 'HYPERRAFT_EVIDENCE_V1 '
CHUNK = 12 * 1024
BUFFER = 64 * 1024
SESSION = re.compile(r'[A-Za-z0-9_-]{1,80}\Z')
DIGEST = re.compile(r'[a-f0-9]{64}\Z')
# GitHub joins UTF-8 log blocks with a BOM before some timestamped lines.
# Accept that transport prefix only; a BOM in a frame or its payload is invalid.
STAMP = re.compile(r'^\ufeff?\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(?:\.\d+)?Z\s+')
CASE = re.compile(r'(?:fixed-(?:default|history)-[1-3]-[1-4]-(?:H_BEFORE|H_S1|H_AFTER|JRAFT)|diagnostic-[1-3]-[1-4]-(?:H_BEFORE|H_S1|H_AFTER|JRAFT)|(?:diagnostic|probe-free)-[1-3]-(?:HYPERRAFT|JRAFT))\Z')
DATA_NAMES = frozenset(('account.json', 'matrix.json', 'single.json', 'environment.json',
    'stage-summary.json', 'stages.jfr.metadata.json', 'stages.jfr', 'stages.jfr.jsonl',
    'request-stages.jsonl', 'fixture.json'))
ROOT_NAMES = frozenset(('receipt.json', 'manifest.json', 'summary.json', 'preflight.json'))
PROVENANCE_NAMES = frozenset(('request.json', 'roots.json', 'checkpoint-qualification.json',
    'gradle-bootstrap.json', 'gate-results.md', 'cpu.txt', 'memory.txt', 'filesystem.txt',
    'source.txt', 'dirty.txt', 'run.json'))
MEASURED = 'MEASURED'
WRITE_PERFORMANCE = 'WRITE_PERFORMANCE_V1'
GATE_FAILURE = 'GATE_FAILURE'
PERFORMANCE_CASE = re.compile(r'(?:fixed-(?:default|history)|diagnostic)-[1-3]-[1-8]-'
    r'(?:H_BEFORE|H_A1|H_BUFFERS|H_C1|H_A2|H_NOTICE|H_AFTER|JRAFT)\Z')
CODEC_CASE = re.compile(r'fixed-(?:default|history)-[1-3]-[1-2]-(?:H_SBE|J_SBE)\Z')
ATOMIC_RETIREMENT_FILES = frozenset(('single.json', 'environment.json', 'stages.jfr',
    'stages.jfr.jsonl', 'stages.jfr.metadata.json', 'qualification.json'))
CHECKPOINT_KEYS = frozenset(('before', 'a1', 'buffers', 'c1', 'a2', 'notice', 'r5', 'jraft-aligned'))
CHECKPOINT_FILES = frozenset(('account.json', 'environment.json', 'stage-summary.json',
    'request-stages.jsonl', 'stages.jfr', 'stages.jfr.jsonl', 'stages.jfr.metadata.json'))
FAILURE_MANIFEST = 'gate-failure/manifest.json'
SOURCE = re.compile(r'[a-f0-9]{40}\Z')
RUN_NUMBER = re.compile(r'[1-9][0-9]{0,19}\Z')
FIXTURE_RUN = re.compile(r'[0-9]{8}-[0-9]{6}-normal-(single|stages)-'
    r'[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12}\Z')
FIXTURE_RECORDINGS = frozenset(('stages.jfr', 'stages.jfr.jsonl', 'stages.jfr.metadata.json'))
SINGLE_ENGINES = frozenset(('HYPERRAFT', 'JRAFT', 'HYPERRAFT-preload', 'JRAFT-preload'))
NATIVE_LOG = re.compile(r'(?:node_metrics|node_describe|thread_pool_metrics)\.log'
    r'(?:[._-][0-9]{4}-[0-9]{2}-[0-9]{2}_[0-9]{2}-[0-9]{2}-[0-9]{2})?\Z')


@dataclass(frozen=True)
class Limits:
    total: int = 4 * 1024 ** 3
    file: int = 1024 ** 3
    files: int = 2000
    compressed: int = 256 * 1024 ** 2
    log: int = 384 * 1024 ** 2
    manifest: int = 4 * 1024 ** 2
    decoder_memory: int = 256 * 1024 ** 2


DEFAULT = Limits()
PERFORMANCE_LIMITS = Limits(total=8*1024**3, compressed=512*1024**2, log=768*1024**2)


def canonical(value):
    return json.dumps(value, sort_keys=True, separators=(',', ':'), ensure_ascii=True).encode()


def sha_file(path):
    digest = hashlib.sha256()
    with path.open('rb') as stream:
        for chunk in iter(lambda: stream.read(BUFFER), b''):
            digest.update(chunk)
    return digest.hexdigest()


def safe_name(name):
    if (not isinstance(name, str) or not name or len(name.encode()) > 240
            or not re.fullmatch(r'[A-Za-z0-9_./-]+', name)):
        raise ValueError('invalid archive path')
    path = PurePosixPath(name)
    if path.is_absolute() or str(path) != name or any(p in ('.', '..') or p.startswith('.') for p in path.parts):
        raise ValueError('unsafe archive path: ' + name)
    return path


def allowed_measured(name):
    path = safe_name(name)
    parts = path.parts
    if parts[0] in ('measurement', 'cold'):
        if len(parts) == 2:
            if parts[1] in ROOT_NAMES:
                return True
            stem = parts[1][:-4] if parts[1].endswith('.log') else (
                parts[1][:-14] if parts[1].endswith('-lifecycle.txt') else '')
            return bool(CASE.fullmatch(stem))
        return (len(parts) == 4 and CASE.fullmatch(parts[1]) is not None
                and parts[3] in DATA_NAMES)
    if parts[0] == 'analysis':
        return (len(parts) == 2 and path.suffix in ('.json', '.jsonl', '.csv', '.tsv', '.md')
                and not re.search(r'(?:secret|credential|token|password|private|\.env)', parts[1], re.I))
    if parts[0] == 'provenance':
        return ((len(parts) == 2 and parts[1] in PROVENANCE_NAMES)
                or (len(parts) >= 3 and parts[1] == 'tests' and parts[-1].startswith('TEST-')
                    and parts[-1].endswith('.xml')))
    return False


def allowed_write_performance(name):
    """Select the explicit eight-variant matrix and separate SBE controls.

    Legacy measured archives retain their original path and capacity policy.
    This policy admits no arbitrary case labels, directories or file extensions.
    """
    parts = safe_name(name).parts
    if parts[0] in ('measurement', 'codec'):
        cases = PERFORMANCE_CASE if parts[0] == 'measurement' else CODEC_CASE
        if len(parts) == 2:
            if parts[1] in ROOT_NAMES:
                return True
            stem = parts[1][:-4] if parts[1].endswith('.log') else (
                parts[1][:-14] if parts[1].endswith('-lifecycle.txt') else '')
            return cases.fullmatch(stem) is not None
        return (len(parts) == 4 and cases.fullmatch(parts[1]) is not None
                and parts[3] in DATA_NAMES)
    if name in ('provenance/archive-preflight.json', 'provenance/effective-window-test.init.gradle',
                'provenance/test-runtime-configuration.json'):
        return True
    if len(parts) == 3 and parts[:2] == ('provenance', 'normal-publication-fixtures'):
        return parts[2] in ('publication.json', 'stages.jfr')
    if len(parts) == 3 and parts[:2] == ('provenance', 'atomic-retirement-fixture'):
        return parts[2] in ATOMIC_RETIREMENT_FILES
    if len(parts) == 3 and parts[:2] == ('provenance', 'native-window-qualification'):
        return parts[2] in ('hyperraft.json', 'jraft.json', 'jraft-source-review.json', 'binding.json')
    if parts[:2] == ('provenance', 'checkpoint-fixtures'):
        return allowed_checkpoint_fixture(parts[2:])
    return allowed_measured(name)


def allowed_checkpoint_fixture(parts):
    """Keep only the eight approved complete-runtime correctness fixtures."""
    if len(parts) == 1:
        return parts[0] in ('qualification.json', 'manifest.json') or (
            parts[0].endswith('.log') and parts[0][:-4] in CHECKPOINT_KEYS)
    if len(parts) == 2 and parts[0] == 'native-logs':
        return NATIVE_LOG.fullmatch(parts[1]) is not None
    if len(parts) == 3 and parts[0] in CHECKPOINT_KEYS:
        run = FIXTURE_RUN.fullmatch(parts[1])
        return run is not None and run.group(1) == 'stages' and parts[2] in CHECKPOINT_FILES
    return False


def allowed_gate_failure(name):
    """Approve only the fixed pre-measurement provenance and native fixture shapes."""
    parts = safe_name(name).parts
    if name in (FAILURE_MANIFEST, 'provenance/archive-preflight.json',
                'provenance/effective-window-test.init.gradle', 'provenance/test-runtime-configuration.json'):
        return True
    if parts[0] != 'provenance' or len(parts) < 2:
        return False
    if len(parts) == 2:
        return parts[1] in PROVENANCE_NAMES
    if len(parts) == 3 and parts[1] == 'normal-publication-fixtures':
        return parts[2] in ('publication.json', 'stages.jfr')
    if len(parts) == 3 and parts[1] == 'atomic-retirement-fixture':
        return parts[2] in ATOMIC_RETIREMENT_FILES
    if len(parts) == 3 and parts[1] == 'native-window-qualification':
        return parts[2] in ('hyperraft.json', 'jraft.json', 'jraft-source-review.json', 'binding.json')
    if parts[1] == 'checkpoint-fixtures':
        return allowed_checkpoint_fixture(parts[2:])
    if parts[1] == 'tests':
        return (len(parts) == 7 and re.fullmatch(r'hyperraft-[a-z0-9-]+', parts[2]) is not None
                and parts[3:5] == ('build', 'test-results')
                and re.fullmatch(r'[A-Za-z][A-Za-z0-9]*', parts[5]) is not None
                and parts[6].startswith('TEST-') and parts[6].endswith('.xml'))
    if parts[1] in ('single-write-native-logs', 'normal-stage-native-logs',
                    'fixed-stage-case-native-logs'):
        return len(parts) == 3 and NATIVE_LOG.fullmatch(parts[2]) is not None
    if parts[1] == 'normal-stage-fixtures':
        return (len(parts) == 4 and parts[2] in ('HYPERRAFT', 'JRAFT')
                and parts[3] in FIXTURE_RECORDINGS | {'fixture.json'})
    if parts[1] == 'single-write-fixtures' and len(parts) == 4:
        return parts[2] in SINGLE_ENGINES and parts[3] == 'fixture-process.log'
    if parts[1] in ('single-write-fixtures', 'fixed-stage-case-fixtures') and len(parts) == 5:
        single = parts[1] == 'single-write-fixtures'
        engines = SINGLE_ENGINES if single else ('HYPERRAFT', 'JRAFT')
        run = FIXTURE_RUN.fullmatch(parts[3])
        return (parts[2] in engines and run is not None
                and run.group(1) == ('single' if single else 'stages')
                and parts[4] in FIXTURE_RECORDINGS | {'environment.json', 'single.json' if single else 'account.json'})
    return False


# The policy selects evidence, never numeric acceptance. The transport and its
# resource, framing and atomic-publication invariants are shared by both policies.
POLICIES = {MEASURED: allowed_measured, GATE_FAILURE: allowed_gate_failure,
            WRITE_PERFORMANCE: allowed_write_performance}


def allowed(name, purpose=MEASURED):
    if not isinstance(purpose, str) or purpose not in POLICIES:
        raise ValueError('unknown evidence purpose')
    return POLICIES[purpose](name)


def regular(root, name):
    """Reject links anywhere below the explicitly selected evidence root."""
    parts = safe_name(name).parts
    path = root
    for index, part in enumerate(parts):
        path = path/part
        mode = path.lstat().st_mode
        if stat.S_ISLNK(mode) or (index < len(parts)-1 and not stat.S_ISDIR(mode)):
            raise ValueError('link or non-directory ancestor: ' + name)
    if not stat.S_ISREG(mode):
        raise ValueError('not a regular evidence file: ' + name)
    return path


def read_json(path, maximum):
    if path.stat().st_size > maximum:
        raise ValueError('manifest exceeds size bound')
    return parse_json(path.read_text())


def parse_json(text):
    """Reject ambiguous duplicate fields in manifests and typed log frames alike."""
    def unique(pairs):
        result = {}
        for key, value in pairs:
            if key in result:
                raise ValueError('duplicate JSON key: ' + key)
            result[key] = value
        return result
    return json.loads(text, object_pairs_hook=unique)


def select(root, limits=DEFAULT, *, purpose=MEASURED):
    """Select exact manifest populations plus bounded analysis/provenance files."""
    if purpose == GATE_FAILURE:
        return select_gate_failure(root, limits)
    if purpose not in (MEASURED, WRITE_PERFORMANCE):
        raise ValueError('unknown evidence purpose')
    selected = set()
    populations = 0
    measured_bytes = 0
    population_names = ('measurement', 'cold', 'codec') if purpose == WRITE_PERFORMANCE else ('measurement', 'cold')
    for population in population_names:
        folder = root/population
        if not folder.exists() and not folder.is_symlink():
            continue
        populations += 1
        manifest_path = regular(root, population+'/manifest.json')
        manifest = read_json(manifest_path, limits.manifest)
        if not isinstance(manifest, dict) or len(manifest) > limits.files:
            raise ValueError('invalid benchmark manifest')
        expected = set()
        for relative, digest in manifest.items():
            name = population + '/' + relative
            if not allowed(name, purpose) or not isinstance(digest, str) or not DIGEST.fullmatch(digest):
                raise ValueError('manifest contains unapproved file or digest: ' + name)
            path = regular(root, name)
            size = path.stat().st_size
            measured_bytes += size
            if measured_bytes > limits.total or len(selected) >= limits.files:
                raise ValueError('measured population exceeds bounds')
            if size > limits.file or sha_file(path) != digest:
                raise ValueError('original manifest mismatch or oversized file: ' + name)
            expected.add(relative)
            selected.add(name)
        actual = set()
        for path in folder.rglob('*'):
            if path.is_symlink():
                raise ValueError('symlink in measured population')
            if path.is_file() and path.name not in ('manifest.json', 'summary.json'):
                actual.add(path.relative_to(folder).as_posix())
        if actual != expected:
            raise ValueError('measured population differs from complete original manifest')
        selected.add(population+'/manifest.json')
        if (folder/'summary.json').exists():
            selected.add(population+'/summary.json')
    if not populations:
        raise ValueError('at least one measured population manifest is required')
    for prefix in ('analysis', 'provenance'):
        folder = root/prefix
        if not folder.exists():
            continue
        if folder.is_symlink():
            raise ValueError('linked evidence subtree')
        for path in folder.rglob('*'):
            name = path.relative_to(root).as_posix()
            if path.is_symlink():
                raise ValueError('symlink in evidence subtree')
            if path.is_file() and allowed(name, purpose):
                selected.add(name)
    return file_rows(root, selected, limits)


def file_rows(root, selected, limits):
    """Hash the bounded selected population without modifying any source file."""
    if len(selected) > limits.files:
        raise ValueError('too many evidence files')
    rows = []
    total = 0
    for name in sorted(selected):
        path = regular(root, name)
        size = path.stat().st_size
        total += size
        if size > limits.file or total > limits.total:
            raise ValueError('evidence byte limit exceeded')
        rows.append(dict(path=name, size=size, sha256=sha_file(path)))
    if len(canonical(rows)) > limits.manifest:
        raise ValueError('transport manifest too large')
    return rows


def require_unmeasured(root):
    for name in ('measurement', 'cold', 'codec'):
        if (root/name).exists() or (root/name).is_symlink():
            raise ValueError('GATE_FAILURE forbids any measurement/cold root')


def validate_failure_identity(identity):
    if not isinstance(identity, dict) or set(identity) != {'runId', 'attempt', 'source', 'phase'}:
        raise ValueError('invalid gate failure identity')
    for name in ('runId', 'attempt'):
        if not isinstance(identity[name], str) or not RUN_NUMBER.fullmatch(identity[name]):
            raise ValueError('invalid gate failure run identity')
    if (not isinstance(identity['source'], str) or not SOURCE.fullmatch(identity['source'])
            or identity['phase'] != 'PRE_MEASUREMENT'):
        raise ValueError('invalid gate failure source or phase')


def qualify_failure_source(root, identity, limits):
    validate_failure_identity(identity)
    run = read_json(regular(root, 'provenance/run.json'), limits.manifest)
    source = regular(root, 'provenance/source.txt')
    if source.stat().st_size > 128:
        raise ValueError('oversized source provenance')
    if (not isinstance(run, dict) or run.get('jobStatus') != 'failure'
            or any(run.get(key) != identity[key] for key in ('runId', 'attempt', 'source'))
            or source.read_text().strip() != identity['source']):
        raise ValueError('failure marker does not match failed run/source provenance')


def failure_files(root, limits):
    folder = root/'provenance'
    if folder.is_symlink():
        raise ValueError('linked failure provenance')
    selected = set()
    for path in folder.rglob('*'):
        if path.is_symlink():
            raise ValueError('symlink in failure provenance')
        name = path.relative_to(root).as_posix()
        if path.is_file() and allowed(name, GATE_FAILURE):
            if len(selected) >= limits.files:
                raise ValueError('too many failure evidence files')
            selected.add(name)
    return file_rows(root, selected, limits)


def mark_gate_failure(root, identity, limits=DEFAULT):
    """Create a separate, immutable failure manifest after provenance collection."""
    root = root.resolve(strict=True)
    require_unmeasured(root)
    qualify_failure_source(root, identity, limits)
    marker = dict(schemaVersion=1, purpose=GATE_FAILURE, benchmarkStatus='NOT_RUN',
                  identity=identity, files=failure_files(root, limits))
    payload = canonical(marker)
    if len(payload) > min(limits.manifest, limits.file):
        raise ValueError('failure manifest exceeds size bound')
    if (len(marker['files']) + 1 > limits.files
            or sum(row['size'] for row in marker['files']) + len(payload) > limits.total):
        raise ValueError('failure evidence including its manifest exceeds bounds')
    # Never replace an earlier failure manifest or follow a marker-directory link.
    path = root/FAILURE_MANIFEST
    path.parent.mkdir()
    with path.open('xb') as target:
        target.write(payload)
    return marker


def select_gate_failure(root, limits):
    require_unmeasured(root)
    marker_path = regular(root, FAILURE_MANIFEST)
    marker = read_json(marker_path, limits.manifest)
    if (not isinstance(marker, dict)
            or set(marker) != {'schemaVersion', 'purpose', 'benchmarkStatus', 'identity', 'files'}
            or type(marker['schemaVersion']) is not int or marker['schemaVersion'] != 1
            or marker['purpose'] != GATE_FAILURE or marker['benchmarkStatus'] != 'NOT_RUN'):
        raise ValueError('invalid gate failure manifest')
    qualify_failure_source(root, marker['identity'], limits)
    rows = failure_files(root, limits)
    if marker['files'] != rows:
        raise ValueError('failure evidence differs from original failure manifest')
    for path in marker_path.parent.rglob('*'):
        if path.is_symlink() or path != marker_path:
            raise ValueError('unexpected failure marker member')
    return file_rows(root, {row['path'] for row in rows} | {FAILURE_MANIFEST}, limits)


class LimitedWriter:
    """Bound compressed bytes before they can reach the log transport."""
    def __init__(self, stream, maximum):
        self.stream, self.maximum, self.count = stream, maximum, 0

    def write(self, data):
        self.count += len(data)
        if self.count > self.maximum:
            raise ValueError('compressed archive exceeds byte limit')
        return self.stream.write(data)

    def flush(self):
        self.stream.flush()


class HashingReader:
    def __init__(self, stream):
        self.stream, self.digest = stream, hashlib.sha256()

    def read(self, count):
        data = self.stream.read(count)
        self.digest.update(data)
        return data


def pack(root, archive, limits=DEFAULT, *, purpose=MEASURED):
    rows = select(root, limits, purpose=purpose)
    with archive.open('xb') as target:
        bounded = LimitedWriter(target, limits.compressed)
        with lzma.LZMAFile(bounded, 'w', preset=1) as compressed:
            with tarfile.open(fileobj=compressed, mode='w|', format=tarfile.USTAR_FORMAT) as tar:
                for row in rows:
                    path = regular(root, row['path'])
                    before = path.stat()
                    if before.st_size != row['size']:
                        raise ValueError('source size changed during archive')
                    info = tarfile.TarInfo(row['path'])
                    info.size, info.mode, info.mtime = row['size'], 0o600, 0
                    with path.open('rb') as stream:
                        reader = HashingReader(stream)
                        tar.addfile(info, reader)
                        if reader.digest.hexdigest() != row['sha256']:
                            raise ValueError('source content changed during archive')
                    after = path.stat()
                    if (before.st_ino, before.st_size, before.st_mtime_ns) != (after.st_ino, after.st_size, after.st_mtime_ns):
                        raise ValueError('source identity changed during archive')
    return rows


def emit(root, session, output=sys.stdout, receipt=None, limits=DEFAULT, *, purpose=MEASURED):
    if not SESSION.fullmatch(session):
        raise ValueError('invalid session identifier')
    root = root.resolve(strict=True)
    if receipt is not None and receipt.resolve().is_relative_to(root):
        raise ValueError('transport receipt must be outside archived source')
    with tempfile.TemporaryDirectory(prefix='hyperraft-evidence-emit-') as temporary:
        archive = Path(temporary)/'evidence.tar.xz'
        rows = pack(root, archive, limits, purpose=purpose)
        size = archive.stat().st_size
        header = dict(session=session, codec='ustar.xz', purpose=purpose, files=len(rows),
            rawBytes=sum(row['size'] for row in rows), archiveBytes=size,
            archiveSha256=sha_file(archive), manifestSha256=hashlib.sha256(canonical(rows)).hexdigest(),
            chunks=math.ceil(size/CHUNK), chunkBytes=CHUNK)
        if purpose == GATE_FAILURE:
            marker = read_json(regular(root, FAILURE_MANIFEST), limits.manifest)
            header.update(benchmarkStatus='NOT_RUN', failure=marker['identity'])
        validate_header(header, limits)
        output.write(PREFIX+'BEGIN '+canonical(header).decode()+'\n')
        for row in rows:
            output.write(PREFIX+'FILE '+session+' '+canonical(row).decode()+'\n')
        with archive.open('rb') as stream:
            for index, chunk in enumerate(iter(lambda: stream.read(CHUNK), b''), 1):
                output.write(PREFIX+'CHUNK '+session+' '+str(index)+' '+hashlib.sha256(chunk).hexdigest()+' '+base64.b64encode(chunk).decode()+'\n')
        output.write(PREFIX+'END '+session+' '+header['archiveSha256']+'\n')
        output.flush()
        if receipt is not None:
            receipt.write_text(json.dumps(dict(status='EMITTED', transport=header, files=rows,
                scope=evidence_scope(purpose)), indent=2)+'\n')
        return header


def evidence_scope(purpose):
    return ('Gate failure evidence only; Benchmark NOT_RUN. Not a measured population.'
            if purpose == GATE_FAILURE else
            'Exact measured-population manifests; selected analysis/provenance. Not benchmark acceptance.')


def validate_rows(rows, header, limits):
    if len(rows) != header['files'] or len(canonical(rows)) > limits.manifest:
        raise ValueError('missing or oversized transport manifest')
    if hashlib.sha256(canonical(rows)).hexdigest() != header['manifestSha256']:
        raise ValueError('transport manifest checksum mismatch')
    names, total = [], 0
    for row in rows:
        if (not isinstance(row, dict) or set(row) != {'path', 'size', 'sha256'}
                or not allowed(row['path'], header.get('purpose', MEASURED))):
            raise ValueError('unapproved transport file')
        if type(row['size']) is not int or row['size'] < 0 or row['size'] > limits.file:
            raise ValueError('invalid file size')
        if not isinstance(row['sha256'], str) or not DIGEST.fullmatch(row['sha256']):
            raise ValueError('invalid file digest')
        names.append(row['path'])
        total += row['size']
    if names != sorted(set(names)) or total != header['rawBytes'] or total > limits.total:
        raise ValueError('duplicate/unordered files or invalid total')


def validate_header(header, limits):
    expected = {'session', 'codec', 'files', 'rawBytes', 'archiveBytes', 'archiveSha256',
                'manifestSha256', 'chunks', 'chunkBytes'}
    if not isinstance(header, dict):
        raise ValueError('invalid backup header')
    # Existing V1 archives predate purpose. Only that exact legacy schema is
    # interpreted as MEASURED; failure evidence always requires its explicit type.
    if 'purpose' in header:
        purpose = header['purpose']
        if not isinstance(purpose, str) or purpose not in POLICIES:
            raise ValueError('unknown evidence purpose')
        expected.add('purpose')
        if purpose == GATE_FAILURE:
            expected.update(('benchmarkStatus', 'failure'))
            if header.get('benchmarkStatus') != 'NOT_RUN':
                raise ValueError('gate failure cannot contain a measured benchmark status')
            validate_failure_identity(header.get('failure'))
    if (not isinstance(header, dict) or set(header) != expected or header['codec'] != 'ustar.xz'
            or not isinstance(header['session'], str) or not SESSION.fullmatch(header['session'])):
        raise ValueError('invalid backup header')
    for key, maximum in [('files', limits.files), ('rawBytes', limits.total),
                         ('archiveBytes', limits.compressed), ('chunks', math.ceil(limits.compressed/CHUNK))]:
        if type(header[key]) is not int or not 0 < header[key] <= maximum:
            raise ValueError('invalid bounded header field: '+key)
    if header['chunkBytes'] != CHUNK or header['chunks'] != math.ceil(header['archiveBytes']/CHUNK):
        raise ValueError('inconsistent chunk contract')
    if any(not isinstance(header[key], str) or not DIGEST.fullmatch(header[key])
           for key in ('archiveSha256', 'manifestSha256')):
        raise ValueError('invalid header digest')


def receive(log, archive, limits=DEFAULT):
    header, rows, count, size, scanned, ended = None, [], 0, 0, 0, False
    digest = hashlib.sha256()
    with log.open('r', encoding='utf-8', errors='strict') as source, archive.open('xb') as target:
        while True:
            line = source.readline(1024*1024+1)
            if not line:
                break
            scanned += len(line.encode())
            if len(line) > 1024*1024 or scanned > limits.log:
                raise ValueError('job log exceeds bounded input size')
            line = STAMP.sub('', line.rstrip('\r\n'), count=1)
            if not line.startswith(PREFIX):
                if PREFIX in line:
                    raise ValueError('malformed evidence frame prefix')
                continue
            kind, _, content = line[len(PREFIX):].partition(' ')
            if ended:
                raise ValueError('multiple sessions or trailing evidence frames')
            if kind == 'BEGIN':
                if header is not None:
                    raise ValueError('multiple evidence sessions')
                if len(content) > 2048:
                    raise ValueError('oversized evidence header')
                header = parse_json(content)
                validate_header(header, limits)
                continue
            if header is None:
                raise ValueError('evidence frame before BEGIN')
            session, _, body = content.partition(' ')
            if session != header['session']:
                raise ValueError('mixed evidence sessions')
            if kind == 'FILE':
                if count or len(rows) >= header['files'] or len(body) > 1024:
                    raise ValueError('late or excessive manifest rows')
                rows.append(parse_json(body))
            elif kind == 'CHUNK':
                if not count:
                    validate_rows(rows, header, limits)
                index, chunk_digest, encoded = body.split(' ', 2)
                if index != str(count+1) or count >= header['chunks'] or len(encoded) > CHUNK*4//3:
                    raise ValueError('missing, duplicate, reordered or oversized chunk')
                chunk = base64.b64decode(encoded, validate=True)
                expected = min(CHUNK, header['archiveBytes']-size)
                if len(chunk) != expected or hashlib.sha256(chunk).hexdigest() != chunk_digest:
                    raise ValueError('chunk checksum/length mismatch')
                count += 1
                size += len(chunk)
                digest.update(chunk)
                target.write(chunk)
            elif kind == 'END':
                if (count != header['chunks'] or size != header['archiveBytes']
                        or body != header['archiveSha256'] or digest.hexdigest() != body):
                    raise ValueError('truncated or corrupted archive')
                ended = True
            else:
                raise ValueError('unknown evidence frame')
    if not ended:
        raise ValueError('missing complete END frame')
    return header, rows


class PlainTarInfo(tarfile.TarInfo):
    """Reject extended metadata before tarfile reads attacker-sized payloads."""
    @classmethod
    def fromtarfile(cls, tar):
        try:
            return super().fromtarfile(tar)
        except tarfile.EmptyHeaderError as cause:
            raise ValueError('tar end marker is missing') from cause

    def _proc_pax(self, *args):
        raise ValueError('PAX metadata is not allowed')

    def _proc_gnulong(self, *args):
        raise ValueError('GNU long-name metadata is not allowed')

    def _proc_sparse(self, *args):
        raise ValueError('sparse archive members are not allowed')


class XzReader:
    """Stream one bounded XZ stream; reject extra streams and decompression bombs."""
    def __init__(self, source, maximum, memory):
        self.source = source
        self.decoder = lzma.LZMADecompressor(format=lzma.FORMAT_XZ, memlimit=memory)
        self.maximum, self.total, self.buffer, self.finished = maximum, 0, bytearray(), False

    def read(self, count):
        if count < 0:
            raise ValueError('unbounded decompression reads are forbidden')
        while len(self.buffer) < count and not self.finished:
            encoded = self.source.read(BUFFER) if self.decoder.needs_input else b''
            if self.decoder.needs_input and not encoded:
                raise ValueError('truncated compressed stream')
            data = self.decoder.decompress(encoded, max_length=BUFFER)
            self.total += len(data)
            if self.total > self.maximum:
                raise ValueError('decompressed archive exceeds limit')
            self.buffer.extend(data)
            if self.decoder.eof:
                if self.decoder.unused_data or self.source.read(1):
                    raise ValueError('extra compressed data/streams')
                self.finished = True
        data = bytes(self.buffer[:count])
        del self.buffer[:count]
        return data


def unpack(archive, target, rows, limits=DEFAULT):
    with archive.open('rb') as source:
        reader = XzReader(source, limits.total+limits.files*1024+10240, limits.decoder_memory)
        with tarfile.open(fileobj=reader, mode='r|', tarinfo=PlainTarInfo) as tar:
            count = 0
            for member in tar:
                if count >= len(rows):
                    raise ValueError('extra archive member')
                row = rows[count]
                if (not member.isfile() or member.type != tarfile.REGTYPE or member.name != row['path']
                        or member.size != row['size'] or member.pax_headers):
                    raise ValueError('unexpected member, path, type or size')
                path = target/row['path']
                path.parent.mkdir(parents=True, exist_ok=True)
                digest, length = hashlib.sha256(), 0
                with tar.extractfile(member) as content, path.open('xb') as output:
                    for chunk in iter(lambda: content.read(BUFFER), b''):
                        length += len(chunk)
                        if length > row['size']:
                            raise ValueError('member exceeds declared length')
                        digest.update(chunk)
                        output.write(chunk)
                if length != row['size'] or digest.hexdigest() != row['sha256']:
                    raise ValueError('member content checksum mismatch')
                count += 1
            if count != len(rows):
                raise ValueError('missing archive member')
            # Drain tarfile's read-ahead buffer too: bytes after an end marker
            # must not hide a second archive/member inside that buffer.
            while True:
                tail = tar.fileobj.read(BUFFER)
                if not tail:
                    break
                if any(tail):
                    raise ValueError('non-padding data after tar archive')
        # Force XZ checksum/trailer validation even when tar stops at its end marker.
        while True:
            tail = reader.read(BUFFER)
            if not tail:
                break
            if any(tail):
                raise ValueError('non-padding data after tar archive')
        minimum = sum(512 + ((row['size'] + 511)//512)*512 for row in rows) + 1024
        if reader.total < minimum:
            raise ValueError('tar requires two complete end-marker blocks')


def restore(log, output, limits=DEFAULT):
    if output.exists() or output.is_symlink():
        raise ValueError('restore destination must be new and absent')
    output.parent.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix='.hyperraft-evidence-', dir=output.parent) as temporary:
        temporary = Path(temporary)
        archive, staged = temporary/'archive.tar.xz', temporary/'files'
        header, rows = receive(log, archive, limits)
        staged.mkdir()
        unpack(archive, staged, rows, limits)
        purpose = header.get('purpose', MEASURED)
        if select(staged, limits, purpose=purpose) != rows:
            raise ValueError('restored original manifests or selected population differ')
        if purpose == GATE_FAILURE:
            marker = read_json(regular(staged, FAILURE_MANIFEST), limits.manifest)
            if marker['identity'] != header['failure']:
                raise ValueError('restored gate failure identity differs from header')
        receipt = dict(status=('RESTORED_GATE_FAILURE_NOT_RUN' if purpose == GATE_FAILURE
                               else 'RESTORED_AND_HASH_VERIFIED'), transport=header, files=rows,
                       scope=evidence_scope(purpose))
        # Keep this separate from measurement/cold; their original manifests stay exact.
        (staged/'evidence-log-restore.json').write_text(json.dumps(receipt, indent=2)+'\n')
        if output.exists() or output.is_symlink():
            raise ValueError('restore destination appeared during validation')
        staged.rename(output)
    return receipt


if __name__ == '__main__':
    parser = argparse.ArgumentParser(description=__doc__)
    actions = parser.add_subparsers(dest='action', required=True)
    encode = actions.add_parser('emit')
    encode.add_argument('--root', type=Path, required=True)
    encode.add_argument('--session', required=True)
    encode.add_argument('--receipt', type=Path)
    encode.add_argument('--purpose', choices=tuple(POLICIES), default=MEASURED)
    encode.add_argument('--profile', choices=('legacy', 'write-performance-v1'), default='legacy')
    failure = actions.add_parser('mark-failure')
    failure.add_argument('--root', type=Path, required=True)
    failure.add_argument('--run-id', required=True)
    failure.add_argument('--attempt', required=True)
    failure.add_argument('--source', required=True)
    failure.add_argument('--phase', choices=('PRE_MEASUREMENT',), required=True)
    decode = actions.add_parser('restore')
    decode.add_argument('--log', type=Path, required=True)
    decode.add_argument('--output', type=Path, required=True)
    decode.add_argument('--profile', choices=('legacy', 'write-performance-v1'), default='legacy')
    args = parser.parse_args()
    if args.action == 'emit':
        limits = PERFORMANCE_LIMITS if args.profile == 'write-performance-v1' else DEFAULT
        if args.purpose == WRITE_PERFORMANCE and args.profile != 'write-performance-v1':
            raise ValueError('write-performance export requires its explicit bounded profile')
        summary = emit(args.root, args.session, receipt=args.receipt, purpose=args.purpose, limits=limits)
        print(json.dumps(dict(status='EMITTED', **summary)), file=sys.stderr)
    elif args.action == 'mark-failure':
        value = mark_gate_failure(args.root, dict(runId=args.run_id, attempt=args.attempt,
                                 source=args.source, phase=args.phase))
        print(json.dumps(dict(status='GATE_FAILURE', benchmarkStatus=value['benchmarkStatus'],
                              **value['identity'])))
    else:
        limits = PERFORMANCE_LIMITS if args.profile == 'write-performance-v1' else DEFAULT
        value = restore(args.log, args.output, limits)
        print(json.dumps(dict(status=value['status'], **value['transport'])))
