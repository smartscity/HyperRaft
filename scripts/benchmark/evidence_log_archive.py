#!/usr/bin/env python3
"""Bounded secondary evidence backup through ordered, checksummed Actions log frames.

Only existing controlled benchmark evidence is archived. Measurement/cold trees
must exactly match their original manifests, including their case logs and JFR.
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


def allowed(name):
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
    def unique(pairs):
        result = {}
        for key, value in pairs:
            if key in result:
                raise ValueError('duplicate JSON key: ' + key)
            result[key] = value
        return result
    return json.loads(path.read_text(), object_pairs_hook=unique)


def select(root, limits=DEFAULT):
    """Select exact manifest populations plus bounded analysis/provenance files."""
    selected = set()
    populations = 0
    measured_bytes = 0
    for population in ('measurement', 'cold'):
        folder = root/population
        if not folder.exists():
            continue
        populations += 1
        manifest_path = regular(root, population+'/manifest.json')
        manifest = read_json(manifest_path, limits.manifest)
        if not isinstance(manifest, dict) or len(manifest) > limits.files:
            raise ValueError('invalid benchmark manifest')
        expected = set()
        for relative, digest in manifest.items():
            name = population + '/' + relative
            if not allowed(name) or not isinstance(digest, str) or not DIGEST.fullmatch(digest):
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
            if path.is_file() and allowed(name):
                selected.add(name)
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


def pack(root, archive, limits=DEFAULT):
    rows = select(root, limits)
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


def emit(root, session, output=sys.stdout, receipt=None, limits=DEFAULT):
    if not SESSION.fullmatch(session):
        raise ValueError('invalid session identifier')
    root = root.resolve(strict=True)
    if receipt is not None and receipt.resolve().is_relative_to(root):
        raise ValueError('transport receipt must be outside archived source')
    with tempfile.TemporaryDirectory(prefix='hyperraft-evidence-emit-') as temporary:
        archive = Path(temporary)/'evidence.tar.xz'
        rows = pack(root, archive, limits)
        size = archive.stat().st_size
        header = dict(session=session, codec='ustar.xz', files=len(rows),
            rawBytes=sum(row['size'] for row in rows), archiveBytes=size,
            archiveSha256=sha_file(archive), manifestSha256=hashlib.sha256(canonical(rows)).hexdigest(),
            chunks=math.ceil(size/CHUNK), chunkBytes=CHUNK)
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
                scope='Exact measurement/cold manifests; selected analysis/provenance. Not benchmark acceptance.'), indent=2)+'\n')
        return header


def validate_rows(rows, header, limits):
    if len(rows) != header['files'] or len(canonical(rows)) > limits.manifest:
        raise ValueError('missing or oversized transport manifest')
    if hashlib.sha256(canonical(rows)).hexdigest() != header['manifestSha256']:
        raise ValueError('transport manifest checksum mismatch')
    names, total = [], 0
    for row in rows:
        if set(row) != {'path', 'size', 'sha256'} or not allowed(row['path']):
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
                header = json.loads(content)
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
                rows.append(json.loads(body))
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
        if select(staged, limits) != rows:
            raise ValueError('restored original manifests or selected population differ')
        receipt = dict(status='RESTORED_AND_HASH_VERIFIED', transport=header, files=rows,
            scope='Transport integrity only; original benchmark validators must still run.')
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
    decode = actions.add_parser('restore')
    decode.add_argument('--log', type=Path, required=True)
    decode.add_argument('--output', type=Path, required=True)
    args = parser.parse_args()
    if args.action == 'emit':
        summary = emit(args.root, args.session, receipt=args.receipt)
        print(json.dumps(dict(status='EMITTED', **summary)), file=sys.stderr)
    else:
        value = restore(args.log, args.output)
        print(json.dumps(dict(status=value['status'], **value['transport'])))
