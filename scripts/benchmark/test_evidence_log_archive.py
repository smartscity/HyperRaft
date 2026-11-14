import base64
from dataclasses import replace
import hashlib
import io
import json
import lzma
from pathlib import Path
import tarfile
import tempfile
import unittest

import evidence_log_archive as archive


class EvidenceLogArchiveTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.root = Path(self.temporary.name)
        self.source = self.root/'source'
        self.source.mkdir()
        self.limits = replace(archive.DEFAULT, total=8*1024*1024, file=2*1024*1024,
                              compressed=4*1024*1024, log=8*1024*1024)
        self.files = {'receipt.json': b'{"status":"FIXTURE_NOT_BENCHMARK"}\n',
            'diagnostic-1-1-H_AFTER.log': b'controlled synthetic case stdout\n',
            'diagnostic-1-1-H_AFTER-lifecycle.txt': b'controlled worker lifecycle\n',
            'diagnostic-1-1-H_AFTER/case/stages.jfr': b'FLR\0binary fixture\xff',
            'diagnostic-1-1-H_AFTER/case/stages.jfr.jsonl': b'{"event":"fixture"}\n',
            'diagnostic-1-1-H_AFTER/case/environment.json': b'{"jdkVersion":"21"}\n'}
        for relative, data in self.files.items():
            p=self.source/'measurement'/relative; p.parent.mkdir(parents=True,exist_ok=True); p.write_bytes(data)
        self.manifest()
        (self.source/'provenance').mkdir()
        (self.source/'provenance/request.json').write_text('{"purpose":"FIXTURE_NOT_BENCHMARK"}')
        (self.source/'analysis').mkdir()
        (self.source/'analysis/summary.json').write_text('{"value":7}')

    def tearDown(self):
        self.temporary.cleanup()

    def manifest(self):
        (self.source/'measurement/manifest.json').write_text(json.dumps({name: hashlib.sha256(data).hexdigest()
            for name,data in self.files.items()}))

    def encoded(self):
        stream=io.StringIO()
        header=archive.emit(self.source,'test-session',stream,limits=self.limits)
        return stream.getvalue(), header

    def decode(self, text):
        log=self.root/'job.log'; log.write_text(text)
        return archive.restore(log,self.root/'restored',self.limits)

    def test_round_trip_preserves_original_manifest_binary_logs_and_timestamped_lines(self):
        original=(self.source/'measurement/manifest.json').read_bytes()
        text,header=self.encoded()
        timestamped='unrelated build output\n'+''.join('2026-11-14T01:02:03.1234567Z '+line+'\n'
            for line in text.splitlines())+'unrelated upload status\n'
        receipt=self.decode(timestamped)
        self.assertEqual(header,receipt['transport'])
        self.assertEqual(original,(self.root/'restored/measurement/manifest.json').read_bytes())
        for name,data in self.files.items(): self.assertEqual(data,(self.root/'restored/measurement'/name).read_bytes())
        self.assertEqual(archive.select(self.source,self.limits),archive.select(self.root/'restored',self.limits))

    def test_exact_legacy_header_without_purpose_remains_measured(self):
        text, header = self.encoded()
        header.pop('purpose')
        lines = text.splitlines()
        lines[0] = archive.PREFIX + 'BEGIN ' + archive.canonical(header).decode()
        receipt = self.decode('\n'.join(lines) + '\n')
        self.assertEqual('RESTORED_AND_HASH_VERIFIED', receipt['status'])
        self.assertEqual(header, receipt['transport'])

    def test_sensitive_unselected_files_are_not_printed_but_manifest_cannot_include_them(self):
        (self.source/'analysis/credentials.json').write_text('DO_NOT_EXPORT')
        (self.source/'provenance/private.key').write_text('DO_NOT_EXPORT')
        rows=archive.select(self.source,self.limits)
        self.assertFalse(any('credentials' in r['path'] or 'private.key' in r['path'] for r in rows))
        self.files['credentials.json']=b'DO_NOT_EXPORT'; (self.source/'measurement/credentials.json').write_bytes(b'DO_NOT_EXPORT');self.manifest()
        with self.assertRaises(ValueError): self.encoded()

    def test_github_block_bom_before_timestamp_preserves_the_complete_archive(self):
        text, header = self.encoded()
        timestamped = ''.join(
            ('\ufeff' if index % 3 == 0 else '')
            + '2026-11-13T17:43:28.1079630Z ' + line + '\n'
            for index, line in enumerate(text.splitlines()))
        receipt = self.decode(timestamped)
        self.assertEqual(header, receipt['transport'])
        self.assertEqual(archive.select(self.source, self.limits),
                         archive.select(self.root/'restored', self.limits))

    def test_bom_without_a_valid_timestamp_or_inside_the_frame_is_rejected(self):
        text, _ = self.encoded()
        for prefix in ('\ufeff', '\ufeffnot-a-timestamp ',
                       '\ufeff\ufeff2026-11-13T17:43:28Z ',
                       '2026-11-13T17:43:28Z \ufeff'):
            with self.assertRaises(ValueError):
                self.decode(prefix + text)
            self.assertFalse((self.root/'restored').exists())

    def test_source_digest_missing_file_or_extra_file_fails_before_begin(self):
        for mode in ('digest','missing','extra'):
            path=self.source/'measurement/receipt.json'
            if mode=='digest': path.write_text('changed')
            elif mode=='missing': path.unlink()
            else: path.write_bytes(self.files['receipt.json']); (path.parent/'other.txt').write_text('extra')
            stream=io.StringIO()
            with self.assertRaises((ValueError,FileNotFoundError)):
                archive.emit(self.source,'s',stream,limits=self.limits)
            self.assertEqual('',stream.getvalue())
            path.write_bytes(self.files['receipt.json'])

    def test_symlink_source_and_linked_population_are_rejected(self):
        path=self.source/'measurement/receipt.json'; path.unlink(); path.symlink_to(self.source/'analysis/summary.json')
        with self.assertRaises(ValueError): self.encoded()

    def test_truncated_duplicate_reordered_and_corrupt_chunks_are_rejected_atomically(self):
        # A noncompressible payload ensures multiple frames without a large fixture.
        import random
        data=random.Random(7).randbytes(80_000)
        name='diagnostic-1-1-H_AFTER/case/stages.jfr'
        self.files[name]=data; (self.source/'measurement'/name).write_bytes(data);self.manifest()
        text,_=self.encoded(); lines=text.splitlines(); chunks=[i for i,s in enumerate(lines) if ' CHUNK ' in s]
        self.assertGreater(len(chunks),2)
        cases=[]
        cases.append(lines[:-1])
        cases.append(lines[:chunks[0]]+lines[chunks[0]+1:])
        cases.append(lines[:chunks[0]]+[lines[chunks[0]]]+lines[chunks[0]:])
        reordered=lines.copy();reordered[chunks[0]],reordered[chunks[1]]=reordered[chunks[1]],reordered[chunks[0]];cases.append(reordered)
        corrupted=lines.copy();p=corrupted[chunks[0]].split(' ');p[-1]='A'+p[-1][1:];corrupted[chunks[0]]=' '.join(p);cases.append(corrupted)
        cases.append(lines+lines)
        for bad in cases:
            with self.assertRaises(ValueError): self.decode('\n'.join(bad)+'\n')
            self.assertFalse((self.root/'restored').exists())

    def test_mixed_session_unknown_frame_and_malformed_prefix_fail(self):
        text,_=self.encoded()
        for bad in (text.replace('CHUNK test-session','CHUNK other-session'),
                    text.replace('CHUNK','UNKNOWN',1),text.replace(archive.PREFIX,'prefix '+archive.PREFIX,1)):
            with self.assertRaises(ValueError): self.decode(bad)

    def test_emit_and_restore_limits_fail_without_publishing(self):
        for limits in (replace(self.limits,file=2),replace(self.limits,total=10),
                       replace(self.limits,files=1),replace(self.limits,compressed=10)):
            stream=io.StringIO()
            with self.assertRaises(ValueError): archive.emit(self.source,'s',stream,limits=limits)
            self.assertEqual('',stream.getvalue())
        text,_=self.encoded(); log=self.root/'job.log';log.write_text(text)
        with self.assertRaises(ValueError): archive.restore(log,self.root/'restored',replace(self.limits,log=20))
        self.assertFalse((self.root/'restored').exists())

    def test_manifest_paths_types_duplicates_and_file_bounds_are_rejected(self):
        text,header=self.encoded()
        rows=[json.loads(s.split(' ',3)[3]) for s in text.splitlines() if ' FILE ' in s]
        for mutation in ('escape','absolute','duplicate','oversize','digest'):
            altered=[dict(row) for row in rows]
            if mutation=='escape': altered[0]['path']='measurement/../../escape.json'
            elif mutation=='absolute': altered[0]['path']='/tmp/escape.json'
            elif mutation=='duplicate': altered[1]=altered[0]
            elif mutation=='oversize': altered[0]['size']=self.limits.file+1
            else: altered[0]['sha256']='bad'
            h=dict(header,manifestSha256=hashlib.sha256(archive.canonical(altered)).hexdigest(),rawBytes=sum(r['size'] for r in altered))
            with self.assertRaises(ValueError): archive.validate_rows(altered,h,self.limits)

    def test_archive_member_link_escape_duplicate_and_size_mismatch_are_rejected(self):
        rows=archive.select(self.source,self.limits);first=rows[0]
        for mode in ('symlink','hardlink','escape','duplicate','size','pax'):
            file=self.root/('malformed-'+mode+'.xz')
            with lzma.open(file,'wb') as compressed:
                with tarfile.open(fileobj=compressed,mode='w|',format=tarfile.PAX_FORMAT if mode=='pax' else tarfile.USTAR_FORMAT) as tar:
                    info=tarfile.TarInfo('../escape' if mode=='escape' else first['path'])
                    if mode in ('symlink','hardlink'):
                        info.type=tarfile.SYMTYPE if mode=='symlink' else tarfile.LNKTYPE;info.linkname='../escape'
                    elif mode=='pax': info.pax_headers={'comment':'unapproved extension'}
                    else:info.size=first['size']+(1 if mode=='size' else 0)
                    data=(self.source/first['path']).read_bytes()
                    tar.addfile(info,io.BytesIO(data+b'!'))
                    if mode=='duplicate':tar.addfile(info,io.BytesIO(data))
            target=self.root/('unpack-'+mode);target.mkdir()
            with self.assertRaises(ValueError):archive.unpack(file,target,rows,self.limits)
        self.assertFalse((self.root/'escape').exists())

    def test_existing_restore_target_and_invalid_session_are_rejected(self):
        text,_=self.encoded();(self.root/'restored').mkdir()
        with self.assertRaises(ValueError):self.decode(text)
        with self.assertRaises(ValueError):archive.emit(self.source,'bad\nsession',io.StringIO(),limits=self.limits)

    def test_extra_xz_stream_and_truncation_are_rejected(self):
        file=self.root/'archive.xz'; rows=archive.pack(self.source,file,self.limits)
        original=file.read_bytes()
        for suffix in (lzma.compress(b'evil'),b'garbage'):
            file.write_bytes(original+suffix)
            target=self.root/('tail-'+str(len(suffix)));target.mkdir()
            with self.assertRaises(ValueError):archive.unpack(file,target,rows,self.limits)
        file.write_bytes(original[:-5]);target=self.root/'truncated';target.mkdir()
        with self.assertRaises(ValueError):archive.unpack(file,target,rows,self.limits)

    def test_recompressed_tar_without_two_end_markers_is_rejected(self):
        file=self.root/'archive.xz'; rows=archive.pack(self.source,file,self.limits)
        raw=lzma.decompress(file.read_bytes())
        content=sum(512+((row['size']+511)//512)*512 for row in rows)
        for padding in (0,512):
            file.write_bytes(lzma.compress(raw[:content+padding]))
            target=self.root/('missing-end-'+str(padding));target.mkdir()
            with self.assertRaises(ValueError):archive.unpack(file,target,rows,self.limits)


class GateFailureEvidenceTest(unittest.TestCase):
    def setUp(self):
        self.temporary = tempfile.TemporaryDirectory()
        self.root = Path(self.temporary.name)
        self.source = self.root/'source'
        self.source.mkdir()
        self.limits = replace(archive.DEFAULT, total=8*1024*1024, file=2*1024*1024,
                              compressed=4*1024*1024, log=8*1024*1024)
        self.identity = dict(runId='43547256270', attempt='1', source='a'*40,
                             phase='PRE_MEASUREMENT')
        self.run = dict(runId=self.identity['runId'], attempt='1', source='a'*40,
                        event='workflow_dispatch', jobStatus='failure')
        case = '20261114-023229-normal-single-6f7e406b-91c6-4418-8d3f-73309dc07a6a'
        fixed = '20261114-023116-normal-stages-7cb7f8c4-6a79-4808-9426-d757f1405930'
        # Native fixture directory/file shapes, with synthetic binary bytes. This
        # test validates transport preservation, not the validity of a JFR recording.
        import random
        jfr = b'FLR\0' + random.Random(12).randbytes(80_000)
        self.files = {
            'provenance/run.json': archive.canonical(self.run),
            'provenance/source.txt': b'a'*40 + b'\n',
            'provenance/gate-results.md': b'Gate failure; Benchmark NOT_RUN\n',
            'provenance/request.json': b'{"requested":true}\n',
            'provenance/tests/hyperraft-benchmark/build/test-results/singleWriteTest/TEST-io.hyperraft.benchmark.NormalSingleWriteTest.xml': b'<testsuite tests="1"/>\n',
            f'provenance/single-write-fixtures/HYPERRAFT-preload/{case}/single.json': b'{"status":"INVALID"}',
            f'provenance/single-write-fixtures/HYPERRAFT-preload/{case}/stages.jfr': jfr,
            f'provenance/single-write-fixtures/HYPERRAFT-preload/{case}/stages.jfr.jsonl': b'{"event":"fixture"}\n',
            f'provenance/single-write-fixtures/HYPERRAFT-preload/{case}/stages.jfr.metadata.json': b'{"export":"complete"}',
            'provenance/normal-stage-fixtures/JRAFT/stages.jfr': b'FLR\0fixture',
            'provenance/normal-stage-fixtures/JRAFT/fixture.json': b'{"fixture":true}',
            f'provenance/fixed-stage-case-fixtures/JRAFT/{fixed}/account.json': b'{"status":"INVALID"}',
            f'provenance/fixed-stage-case-fixtures/JRAFT/{fixed}/stages.jfr': b'FLR\0fixture',
            'provenance/single-write-native-logs/node_metrics.log.2026-11-14_02-53-18': b'controlled native metrics\n',
            'provenance/normal-stage-native-logs/node_describe.log': b'controlled native description\n',
            'provenance/fixed-stage-case-native-logs/thread_pool_metrics.log': b'controlled native pool metrics\n',
        }
        for engine in ('HYPERRAFT', 'JRAFT', 'HYPERRAFT-preload', 'JRAFT-preload'):
            self.files[f'provenance/single-write-fixtures/{engine}/fixture-process.log'] = (
                f'controlled fresh-child stdout: {engine}\n'.encode())
        for name, data in self.files.items():
            path = self.source/name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(data)

    def tearDown(self):
        self.temporary.cleanup()

    def mark(self):
        return archive.mark_gate_failure(self.source, self.identity, self.limits)

    def encoded(self, **kwargs):
        stream = io.StringIO()
        header = archive.emit(self.source, 'gate-session', stream, limits=self.limits,
                              purpose=archive.GATE_FAILURE, **kwargs)
        return stream.getvalue(), header

    def decode(self, text):
        log = self.root/'job.log'
        log.write_text(text)
        return archive.restore(log, self.root/'restored', self.limits)

    def test_default_mode_still_requires_original_population_manifests(self):
        self.mark()
        stream = io.StringIO()
        with self.assertRaisesRegex(ValueError, 'measured population manifest'):
            archive.emit(self.source, 'default', stream, limits=self.limits)
        self.assertEqual('', stream.getvalue())
        self.assertFalse((self.source/'measurement').exists())
        self.assertFalse((self.source/'cold').exists())

    def test_explicit_failure_round_trip_preserves_fixture_shapes_and_binary_bytes(self):
        self.mark()
        marker = (self.source/archive.FAILURE_MANIFEST).read_bytes()
        text, header = self.encoded()
        self.assertEqual(archive.GATE_FAILURE, header['purpose'])
        self.assertEqual('NOT_RUN', header['benchmarkStatus'])
        self.assertEqual(self.identity, header['failure'])
        self.assertGreater(header['chunks'], 2)
        receipt = self.decode(text)
        restored = self.root/'restored'
        self.assertEqual('RESTORED_GATE_FAILURE_NOT_RUN', receipt['status'])
        self.assertIn('Benchmark NOT_RUN', receipt['scope'])
        self.assertEqual(marker, (restored/archive.FAILURE_MANIFEST).read_bytes())
        for name, data in self.files.items():
            self.assertEqual(data, (restored/name).read_bytes())
        self.assertFalse((restored/'measurement').exists())
        self.assertFalse((restored/'cold').exists())
        with self.assertRaises(ValueError):
            archive.select(restored, self.limits)

    def test_failure_requires_its_own_marker_and_failed_run_identity(self):
        with self.assertRaises(FileNotFoundError):
            self.encoded()
        for change in ({'jobStatus': 'success'}, {'runId': '2'}, {'attempt': '2'}, {'source': 'b'*40}):
            (self.source/'provenance/run.json').write_bytes(archive.canonical(dict(self.run, **change)))
            with self.assertRaises(ValueError):
                self.mark()
            self.assertFalse((self.source/'gate-failure').exists())
        (self.source/'provenance/run.json').write_bytes(archive.canonical(self.run))
        (self.source/'provenance/source.txt').write_text('b'*40)
        with self.assertRaises(ValueError):
            self.mark()
        for change in ({'phase': 'MEASUREMENT'}, {'source': 'invalid'}, {'runId': '0'}, {'attempt': 1}):
            with self.assertRaises(ValueError):
                archive.mark_gate_failure(self.source, dict(self.identity, **change), self.limits)

    def test_measurement_or_cold_root_including_broken_link_always_rejects_failure(self):
        for population in ('measurement', 'cold'):
            path = self.source/population
            for mode in ('directory', 'file', 'broken-link'):
                if mode == 'directory':
                    path.mkdir()
                elif mode == 'file':
                    path.write_text('unexpected population')
                else:
                    path.symlink_to(self.root/'absent')
                with self.assertRaisesRegex(ValueError, 'forbids any measurement/cold'):
                    self.mark()
                path.rmdir() if mode == 'directory' else path.unlink()
        self.mark()
        for population in ('measurement', 'cold'):
            path = self.source/population
            path.mkdir()
            with self.assertRaises(ValueError):
                self.encoded()
            path.rmdir()

    def test_failure_whitelist_excludes_arbitrary_or_sensitive_payloads(self):
        excluded = (
            'analysis/summary.json', 'provenance/credentials.json',
            'provenance/single-write-native-logs/arbitrary.log',
            'provenance/normal-stage-fixtures/JRAFT/private.json',
            'provenance/normal-stage-fixtures/OTHER/stages.jfr',
            'provenance/tests/arbitrary/TEST-secret.xml',
            'provenance/single-write-fixtures/JRAFT/arbitrary/stages.jfr',
            'provenance/single-write-fixtures/JRAFT/arbitrary.log',
            'provenance/single-write-fixtures/OTHER/fixture-process.log',
            'provenance/fixed-stage-case-fixtures/JRAFT/fixture-process.log',
        )
        for name in excluded:
            path = self.source/name
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text('DO_NOT_EXPORT')
        marker = self.mark()
        paths = {row['path'] for row in marker['files']}
        self.assertEqual(set(self.files), paths)
        text, _ = self.encoded()
        receipt = self.decode(text)
        self.assertFalse(paths.intersection(excluded))
        self.assertEqual(set(self.files) | {archive.FAILURE_MANIFEST},
                         {row['path'] for row in receipt['files']})

    def test_failure_limits_preserve_no_frame_and_no_publication_guarantees(self):
        for limits in (replace(self.limits, files=2), replace(self.limits, total=20)):
            with self.assertRaises(ValueError):
                archive.mark_gate_failure(self.source, self.identity, limits)
            self.assertFalse((self.source/'gate-failure').exists())
        self.mark()
        for limits in (replace(self.limits, file=20), replace(self.limits, files=2),
                       replace(self.limits, compressed=20), replace(self.limits, manifest=20)):
            stream = io.StringIO()
            with self.assertRaises(ValueError):
                archive.emit(self.source, 'failure', stream, limits=limits, purpose=archive.GATE_FAILURE)
            self.assertEqual('', stream.getvalue())
        text, _ = self.encoded()
        log = self.root/'job.log'
        log.write_text(text)
        with self.assertRaises(ValueError):
            archive.restore(log, self.root/'restored', replace(self.limits, total=20))
        self.assertFalse((self.root/'restored').exists())

    def test_source_tampering_missing_files_and_failure_status_reject_before_begin(self):
        self.mark()
        path = self.source/'provenance/gate-results.md'
        path.write_text('changed')
        with self.assertRaises(ValueError):
            self.encoded()
        path.unlink()
        with self.assertRaises(ValueError):
            self.encoded()
        path.write_bytes(self.files['provenance/gate-results.md'])
        marker_path = self.source/archive.FAILURE_MANIFEST
        marker = json.loads(marker_path.read_text())
        marker['benchmarkStatus'] = 'PASS'
        marker_path.write_bytes(archive.canonical(marker))
        with self.assertRaises(ValueError):
            self.encoded()

    def test_failure_source_symlinks_and_marker_overwrite_are_rejected(self):
        path = self.source/'provenance/normal-stage-fixtures/JRAFT/stages.jfr'
        data = path.read_bytes()
        path.unlink()
        path.symlink_to(self.root/'absent')
        with self.assertRaises(ValueError):
            self.mark()
        path.unlink()
        path.write_bytes(data)
        self.mark()
        marker = (self.source/archive.FAILURE_MANIFEST).read_bytes()
        with self.assertRaises(FileExistsError):
            self.mark()
        self.assertEqual(marker, (self.source/archive.FAILURE_MANIFEST).read_bytes())
        path.unlink()
        path.symlink_to(self.source/'provenance/run.json')
        with self.assertRaises(ValueError):
            self.encoded()

    def test_unknown_retyped_or_inconsistent_failure_headers_cannot_publish(self):
        self.mark()
        text, header = self.encoded()
        variants = [dict(header, purpose=value) for value in ('UNKNOWN', None, [], archive.MEASURED)]
        variants += [dict(header, benchmarkStatus='PASS'),
                     dict(header, failure=dict(self.identity, source='b'*40))]
        legacy = dict(header)
        for key in ('purpose', 'benchmarkStatus', 'failure'):
            legacy.pop(key)
        variants.append(legacy)
        measured = dict(legacy, purpose=archive.MEASURED)
        variants.append(measured)
        for altered in variants:
            lines = text.splitlines()
            lines[0] = archive.PREFIX + 'BEGIN ' + archive.canonical(altered).decode()
            with self.assertRaises(ValueError):
                self.decode('\n'.join(lines) + '\n')
            self.assertFalse((self.root/'restored').exists())
        duplicate = text.replace('"purpose":"GATE_FAILURE"',
                                 '"purpose":"MEASURED","purpose":"GATE_FAILURE"', 1)
        with self.assertRaisesRegex(ValueError, 'duplicate JSON key'):
            self.decode(duplicate)

    def test_failure_malicious_paths_or_measured_rows_are_rejected_with_valid_manifest_digest(self):
        self.mark()
        text, header = self.encoded()
        rows = [json.loads(line.split(' ', 3)[3]) for line in text.splitlines() if ' FILE ' in line]
        for name in ('gate-failure/../../escape.json', '/tmp/escape.json', 'provenance',
                     'measurement/manifest.json', 'cold/manifest.json',
                     'provenance/normal-stage-fixtures/JRAFT/credentials.json'):
            altered = [dict(row) for row in rows]
            altered[0]['path'] = name
            changed = dict(header, manifestSha256=hashlib.sha256(archive.canonical(altered)).hexdigest())
            with self.assertRaises(ValueError):
                archive.validate_rows(altered, changed, self.limits)

    def test_failure_missing_frames_corrupted_chunks_and_existing_target_fail_atomically(self):
        self.mark()
        text, _ = self.encoded()
        lines = text.splitlines()
        first_chunk = next(i for i, line in enumerate(lines) if ' CHUNK ' in line)
        first_file = next(i for i, line in enumerate(lines) if ' FILE ' in line)
        corrupted = lines.copy()
        parts = corrupted[first_chunk].split(' ')
        parts[-1] = ('A' if parts[-1][0] != 'A' else 'B') + parts[-1][1:]
        corrupted[first_chunk] = ' '.join(parts)
        for bad in (lines[:-1], lines[:first_chunk]+lines[first_chunk+1:],
                    lines[:first_file]+lines[first_file+1:], corrupted):
            with self.assertRaises(ValueError):
                self.decode('\n'.join(bad) + '\n')
            self.assertFalse((self.root/'restored').exists())
        (self.root/'restored').mkdir()
        sentinel = self.root/'restored/keep.txt'
        sentinel.write_text('unchanged')
        with self.assertRaises(ValueError):
            self.decode(text)
        self.assertEqual('unchanged', sentinel.read_text())


if __name__=='__main__':unittest.main()
