#!/usr/bin/env python3
"""Read immutable Git objects to qualify stage ancestry and storage mechanisms.

This is source evidence, never a physical I/O count or a durability experiment.
Offline qualification recomputes it from the exact pinned Git objects; a saved
PASS field alone is insufficient. Unrecognized storage code fails closed.
"""
import hashlib
import re
import subprocess

KEYS = ('before', 'a1', 'buffers', 'c1', 'a2', 'notice', 'r5')
DURABILITY = 'Durable log and recovery metadata before committed Apply success'
OBSERVATION = dict(fixed=False, diagnostic=True, codec=False, coldProbeFree=False,
                   coldDiagnostic=True, primaryResources='same Benchmark JVM counters')
WINDOW_POLICY = dict(schema=1, mode='EFFECTIVE_V1', effectiveDataWindow=2,
    hyperraftNativeConfiguredWindow=2, jraftNativeConfiguredWindow=1,
    jraftVersion='1.4.1', pipeline=True, maxEntries=32,
    jraftAppendBodyThreshold=49152, bodyThresholdIsHardWireLimit=False,
    accountPayloadBytes=[29,32], holdAckQualificationRequired=True,
    sourceEvidenceKind='SOURCE_REVIEWED',
    sourceReviewReceiptSha256='0cf86a643ab09b74ace01e6be0b3c910863434afbd00a983bf0a47abd51f9e40',
    jraftSourceArtifactSha256='0aa1a58047ae16befbb2ac545d48f41a3f2028d08f7de9f06cddf555160a1ef3',
    jraftReplicatorSourceSha256='7c082718b8b270b21f20fcb958bfd1eb851cdd6646cd726813abf2cd5fa1a210')
STORAGE = 'hyperraft-storage/src/main/java/io/hyperraft/storage/'


def git(repository, *arguments):
    return subprocess.check_output(['git', *arguments], cwd=repository, stderr=subprocess.PIPE)


def distinct_pins(pins):
    if set(pins) != set(KEYS) or any(not isinstance(sha, str) or not re.fullmatch(
            r'[a-f0-9]{40}', sha) or sha == '0' * 40 for sha in pins.values()):
        raise ValueError('seven exact non-placeholder stage commits required')
    if len(set(pins.values())) != len(KEYS):
        raise ValueError('each stage must pin a distinct production commit')


def stage_chain(repository, pins):
    distinct_pins(pins)
    chain = []
    for before, after in zip(KEYS, KEYS[1:]):
        a, b = pins[before], pins[after]
        try:
            git(repository, 'merge-base', '--is-ancestor', a, b)
        except subprocess.CalledProcessError as failure:
            raise ValueError('stage is not a descendant: ' + before + ' -> ' + after) from failure
        paths = git(repository, 'diff', '--name-only', '--no-renames', a, b).decode().splitlines()
        production = sorted(path for path in paths if path.startswith('hyperraft-')
            and not path.startswith('hyperraft-benchmark/') and '/src/main/' in path)
        if not production:
            raise ValueError('stage has no production source change: ' + before + ' -> ' + after)
        patch = git(repository, 'diff', '--no-ext-diff', '--binary', '--no-renames', a, b, '--', *production)
        chain.append(dict(before=before, after=after, beforeCommit=a, afterCommit=b,
            ancestor=True, productionPaths=production, productionDiffSha256=hashlib.sha256(patch).hexdigest()))
    return chain


def final_changes(repository, checkpoint, measured):
    """Recheck final production identity against the measured commit, not HEAD."""
    if any(not isinstance(value, str) or not re.fullmatch(r'[a-f0-9]{40}', value)
           for value in (checkpoint, measured)):
        raise ValueError('exact final and measured commits required')
    try:
        git(repository, 'merge-base', '--is-ancestor', checkpoint, measured)
    except subprocess.CalledProcessError as failure:
        raise ValueError('measured source is not descended from final checkpoint') from failure
    changed = git(repository, 'diff', '--name-only', checkpoint, measured).decode().splitlines()
    allowed = ('docs/', 'scripts/benchmark/', '.github/workflows/', 'hyperraft-benchmark/')
    if any(not path.startswith(allowed) or path.endswith(('.gradle', '.gradle.kts')) for path in changed):
        raise ValueError('measured final production/build source drift')
    return changed


def persistence(repository, commit):
    """Recognize the two reviewed append implementations and unchanged formats."""
    files = {}
    evidence = []

    def source(relative):
        path = STORAGE + relative
        raw = git(repository, 'show', commit + ':' + path)
        files[path] = hashlib.sha256(raw).hexdigest()
        return path, raw.decode()

    def anchor(item, pattern, fact):
        path, text = item
        match = re.search(pattern, text, re.DOTALL)
        if not match:
            raise ValueError('unrecognized persistence source: ' + path + ' / ' + fact)
        evidence.append(dict(fact=fact, path=path, line=text[:match.start()].count('\n') + 1,
            snippet=match.group(), fileSha256=files[path]))

    writer = source('log/ActiveSegmentWriter.java')
    anchor(writer, r'LogSegment\.force\(channel, false, observer, io\);', 'dataForceFalse')
    anchor(writer, r'channel = FileChannel\.open\(target, StandardOpenOption\.WRITE\);', 'retainedDataChannel')
    if 'private void writeChunk(' in writer[1]:
        anchor(writer, r'try \(var lease = writeBuffers\.acquire\([^\n]*', 'boundedWriteBufferLease')
        anchor(writer, r'while \(bytes\.hasRemaining\(\)\).*?io\.write\(channel, bytes\);', 'completeChunkWrites')
        append = 'bounded contiguous chunks; each chunk completes its remaining bytes'
    else:
        anchor(writer, r'for \(ByteBuffer record : records\) \{\s*io\.write\(channel, record\);', 'perRecordWrites')
        append = 'one DurableFileIo.write invocation per encoded record'

    record = source('log/LogRecordCodec.java')
    for pattern, fact in ((r'HEADER_BYTES = 20;', 'segmentHeader20'),
            (r'RECORD_HEADER_BYTES = 29;', 'recordHeader29'),
            (r'RECORD_OVERHEAD = RECORD_HEADER_BYTES \+ Integer.BYTES;', 'recordOverhead33'),
            (r'VERSION = 1;', 'segmentRecordVersion1'),
            (r'ByteOrder.BIG_ENDIAN', 'recordBigEndian'), (r'CRC32C', 'recordCRC32C')):
        anchor(record, pattern, fact)

    journal = source('log/LogMetadataJournal.java')
    for pattern, fact in ((r'MAX_RECORDS = 4096;', 'checkpointEvery4096Updates'),
            (r'FILE_NAME = "log.meta.journal";', 'journalFile'),
            (r'if \(cursor.records\(\) == MAX_RECORDS\) \{\s*checkpoint\(\);', 'boundedCheckpointTrigger'),
            (r'force\(\);\s*cursor = new Cursor\(', 'publishAfterMetadataForce'),
            (r'io.force\(channel, true\);', 'metadataForceTrue'),
            (r'checkpointFile\(\).replace\(codec.encodeCheckpoint', 'checkpointAtomicReplacement'),
            (r'FileChannel.open\(path, StandardOpenOption.READ, StandardOpenOption.WRITE\)', 'retainedJournalChannel')):
        anchor(journal, pattern, fact)
    scratch = 'encodeUpdateInto(' in journal[1]
    anchor(journal, r'codec.encodeUpdateInto\(nextSequence, metadata, updateScratch\)' if scratch else
           r'byte\[\] record = codec.encodeUpdate\(nextSequence, metadata\)', 'metadataEncoding')

    codec = source('log/LogMetadataJournalCodec.java')
    for pattern, fact in ((r'GUARD_BYTES = 60;', 'guard60'), (r'HEADER_BYTES = 68;', 'checkpoint68'),
            (r'RECORD_BYTES = 52;', 'update52'), (r'allocate\(GUARD_BYTES, GUARD_MAGIC, 2\)', 'guardVersion2'),
            (r'allocate\(HEADER_BYTES, HEADER_MAGIC, 1\)', 'checkpointVersion1'),
            (r'validate\(raw, RECORD_BYTES, RECORD_MAGIC, 1\)', 'updateVersion1'),
            (r'ByteOrder.BIG_ENDIAN', 'journalBigEndian'), (r'CRC32C', 'journalCRC32C')):
        anchor(codec, pattern, fact)
    atomic = source('file/AtomicStorageFile.java')
    anchor(atomic, r'io.force\(channel, true\);.*?Files.move\(.*?StandardCopyOption.ATOMIC_MOVE,.*?'
           r'StandardCopyOption.REPLACE_EXISTING.*?FileChannel.open\(directory, StandardOpenOption.READ\).*?'
           r'io.force\(channel, true\);', 'replacementFileForceRenameDirectoryForce')
    segment = source('log/LogSegment.java')
    anchor(segment, r'force\(channel, true, observer, io\);\s*}\s*forceDirectory\(path.getParent\(\), observer, io\);',
           'newSegmentFileAndDirectoryForce')
    storage = source('log/FileLogStorage.java')
    anchor(storage, r'segments.append\(entries\);\s*publish\(new DurableLogMetadata', 'appendDataBeforeMetadata')
    anchor(storage, r'metadataJournal.publish\(after\);', 'metadataUsesJournal')
    return dict(commit=commit, status='SOURCE_QUALIFIED', files=files, evidence=evidence,
        scope='normal-write segment and recovery-boundary metadata; not term/vote or snapshot files',
        data=dict(format='v1 big-endian CRC32C; 20-byte segment header; 33-byte record overhead',
                  append=append, ordinaryForce='force(false) after segment batch writes'),
        metadata=dict(format='v2 60-byte guard; v1 68-byte checkpoint and 52-byte updates; big-endian CRC32C',
                      ordinaryUpdate='append to retained log.meta.journal, force(true), then publish metadata',
                      encoding='reused journal scratch' if scratch else 'new encoded update byte array',
                      checkpoint='at 4096 prior updates: file force(true), atomic replace, directory force(true)'),
        segmentCreation='new segment header force(true), then directory force(true)',
        physicalWriteCalls='UNKNOWN', physicalForceCounts='UNKNOWN')


def retirement_signature(repository, commit):
    path = 'hyperraft-server/src/main/java/io/hyperraft/server/write/PendingWrites.java'
    raw = git(repository, 'show', commit + ':' + path)
    text = raw.decode()
    declarations = list(re.finditer(r'private\s+(void|boolean)\s+finish\s*\((.*?)\)\s*\{', text, re.DOTALL))
    if len(declarations) != 1:
        raise ValueError('unknown PendingWrites.finish declaration')
    declaration = declarations[0]
    types = [argument.strip().split()[0] for argument in declaration.group(2).split(',')]
    if types != ['WriteReceipt', 'WriteResponse', 'long', 'List<Runnable>']:
        raise ValueError('unknown PendingWrites.finish parameters')
    descriptor = ('(Lio/hyperraft/server/write/WriteReceipt;Lio/hyperraft/transport/rpc/WriteResponse;'
                  'JLjava/util/List;)' + ('V' if declaration.group(1) == 'void' else 'Z'))
    return dict(commit=commit, path=path, fileSha256=hashlib.sha256(raw).hexdigest(),
                line=text[:declaration.start()].count('\n') + 1, declaration=declaration.group(),
                method='io.hyperraft.server.write.PendingWrites.finish', descriptor=descriptor)


def qualify(repository, pins):
    return dict(schema=1, status='SOURCE_QUALIFIED', checkpoints=pins, order=list(KEYS),
        stageChain=stage_chain(repository, pins),
        persistence={key: persistence(repository, pins[key]) for key in KEYS},
        retirementMethods={key: retirement_signature(repository, pins[key]) for key in KEYS},
        observabilityPolicy=OBSERVATION, replicationPolicy=WINDOW_POLICY, durabilitySemantics=DURABILITY)


def require(repository, pins, saved):
    if saved != qualify(repository, pins):
        raise ValueError('stage ancestry, production diff or persistence evidence mismatch')
    return saved
