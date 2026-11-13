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


if __name__=='__main__':unittest.main()
