import copy
import hashlib
import io
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

import evidence_log_archive as archive
import normal_write_retirement_qualification as qualification
import normal_write_source_qualification as source
from normal_delivery_barriers import analyze as barriers
from write_performance_archive_preflight import run as archive_preflight


class RetirementQualificationTest(unittest.TestCase):
    def signature(self, kind):
        raw = ('class PendingWrites { private '+kind+' finish(WriteReceipt receipt, '
               'WriteResponse response, long now, List<Runnable> deliveries) { } }').encode()
        with patch.object(source, 'git', return_value=raw):
            return source.retirement_signature(Path('/unused'), 'a'*40)

    def test_real_source_signature_distinguishes_void_boolean_and_unknown_arguments(self):
        self.assertTrue(self.signature('void')['descriptor'].endswith(')V'))
        self.assertTrue(self.signature('boolean')['descriptor'].endswith(')Z'))
        for raw in (b'private int finish(WriteReceipt receipt) {}',
                    b'private boolean finish(WriteReceipt receipt, WriteResponse response, int now, List<Runnable> deliveries) {}'):
            with patch.object(source, 'git', return_value=raw):
                with self.assertRaises(ValueError):source.retirement_signature(Path('/unused'), 'a'*40)

    def test_native_event_must_match_exact_pinned_return_type_once_and_not_fail(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            (root/'single.json').write_text(json.dumps(dict(engine='HYPERRAFT', diagnostic=True, atomicProbeProfile=True)))
            for kind in ('void', 'boolean'):
                signature = self.signature(kind)
                event = dict(type='io.hyperraft.AtomicWriteProbe', method=signature['method'],
                    descriptor=signature['descriptor'], failed=False, startNanos=10, endNanos=20)
                def write(events):(root/'stages.jfr.jsonl').write_text(''.join(json.dumps(e)+'\n' for e in events))
                with patch.object(qualification, 'retirement_signature', return_value=signature):
                    write([event]);self.assertEqual(1, qualification.atomic_finish(root,'a'*40)['calls'])
                    for events in ([], [event,event], [dict(event, failed=True)],
                                   [dict(event,descriptor=signature['descriptor'][:-1]+('Z' if kind=='void' else 'V'))],
                                   [dict(event,startNanos=21)]):
                        write(events)
                        with self.assertRaisesRegex(ValueError,'native finish signature'):
                            qualification.atomic_finish(root,'a'*40)

    def test_parent_milestones_alone_cannot_hide_a_missing_retirement_operation(self):
        with tempfile.TemporaryDirectory() as temporary:
            folder = Path(temporary)
            (folder/'stage-summary.json').write_text(json.dumps(dict(engine='HYPERRAFT',leader='n1',correlated=1)))
            (folder/'request-stages.jsonl').write_text(json.dumps(dict(requestId=7,index=2,stages=dict(delivery=21)))+'\n')
            events=[dict(type='io.hyperraft.AccountStage',stage='INSTALL',node='n1',requestId=7,threadId=1,startNanos=9,endNanos=10)]
            points=[('WRITE_APPLY_ENTRY_VISIBLE',0,2,12,13,1),('WRITE_RESULT_PUBLISHED',0,2,14,20,1),
                    ('SERVER_RESPONSE',7,2,18,19,2),('WRITE_RESULT_DELIVER',7,2,29,33,2)]
            for i,operation in enumerate(('DEADLINE','CLOSE','CREDIT','QUEUE_METRIC','CLIENT_METRIC','DELIVERY_CREATE','DELIVERY_ENQUEUE')):
                points.append(('WRITE_RETIRE_'+operation,7,0,20+i,21+i,2))
            for stage,rid,index,start,end,thread in points:
                events.append(dict(type='io.hyperraft.DiagnosticSpan',stage=stage,node='',group='g',requestId=rid,
                    firstIndex=index,threadId=thread,startNanos=start,endNanos=end))
            path=folder/'stages.jfr.jsonl'
            path.write_text(''.join(json.dumps(e)+'\n' for e in events))
            parent=barriers(folder)
            self.assertEqual(dict(status='PASS',requests=1,operationsPerRequest=7),qualification.wait_detail(folder,parent,1))
            path.write_text(''.join(json.dumps(e)+'\n' for e in events if e['stage']!='WRITE_RETIRE_CLOSE'))
            self.assertEqual('PASS',barriers(folder)['status'])
            with self.assertRaisesRegex(ValueError,'retirement operation coverage'):
                qualification.wait_detail(folder,parent,1)

    def test_native_archive_keeps_original_bytes_and_rejects_identity_or_tampering(self):
        with tempfile.TemporaryDirectory() as temporary:
            root=Path(temporary);original=root/'original';original.mkdir()
            harness=root/'common.jar';harness.write_bytes(b'final common agent')
            digest=hashlib.sha256(harness.read_bytes()).hexdigest()
            identity=dict(commit='b'*40,dirty=False)
            for name in qualification.FILES:(original/name).write_bytes((name+' original\r\n').encode())
            (original/'environment.json').write_text(json.dumps(dict(gitCommit=identity['commit'],gitDirty=False,
                jvmArguments=['-javaagent:'+str(harness),'-Dbenchmark.atomicWriteProbes=true'])))
            details=dict(firstWrite='PASS',atomicRetirement=dict(status='PASS'))
            with patch.object(qualification,'fixture_details',return_value=details):
                proof=qualification.preserve(original,root/'saved',identity,'a'*40,digest)
                qualification.require(root/'saved',identity,'a'*40,digest)
                for name in qualification.FILES:self.assertEqual((original/name).read_bytes(),(root/'saved'/name).read_bytes())
                with self.assertRaisesRegex(ValueError,'identity or original digest'):
                    qualification.require(root/'saved',identity,'c'*40,digest)
                (root/'saved/stages.jfr').write_bytes(b'tampered')
                with self.assertRaisesRegex(ValueError,'identity or original digest'):
                    qualification.require(root/'saved',identity,'a'*40,digest)
            self.assertEqual(0,proof['timedCases'])
            self.assertEqual(1,proof['businessRequests'])

    def test_native_retirement_allowlist_is_finite_and_transport_roundtrips_originals(self):
        with tempfile.TemporaryDirectory() as temporary:
            root=Path(temporary)
            archive_preflight(root/'work',root/'preflight.json',1024)
            tree=root/'work/synthetic';originals={}
            for name in archive.ATOMIC_RETIREMENT_FILES:
                relative='provenance/atomic-retirement-fixture/'+name
                raw=(name+' original\r\n').encode();originals[relative]=raw
                path=tree/relative;path.parent.mkdir(parents=True,exist_ok=True);path.write_bytes(raw)
                self.assertTrue(archive.allowed(relative,archive.WRITE_PERFORMANCE))
                self.assertTrue(archive.allowed(relative,archive.GATE_FAILURE))
                self.assertFalse(archive.allowed(relative,archive.MEASURED))
            self.assertFalse(archive.allowed('provenance/atomic-retirement-fixture/anything.json',archive.WRITE_PERFORMANCE))
            stream=io.StringIO()
            archive.emit(tree,'atomic-retirement',stream,limits=archive.PERFORMANCE_LIMITS,purpose=archive.WRITE_PERFORMANCE)
            log=root/'archive.log';log.write_text(stream.getvalue())
            archive.restore(log,root/'restored',archive.PERFORMANCE_LIMITS)
            for name,raw in originals.items():self.assertEqual(raw,(root/'restored'/name).read_bytes())


if __name__ == '__main__':unittest.main()
