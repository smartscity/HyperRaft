import copy
import io
import json
from pathlib import Path
import tempfile
import unittest

import evidence_log_archive as archive
import normal_write_window_qualification as window
from write_performance_archive_preflight import run as archive_preflight


class NativeWindowQualificationTest(unittest.TestCase):
    def setUp(self):
        self.source = dict(commit='a'*40, dirty=False, treeSha256='b'*64)
        self.harness = '/installed/hyperraft-benchmark-0.1.0.jar'
        self.files = {self.harness:'c'*64, '/installed/jraft-core-1.4.1.jar':'d'*64}
        self.binaries = window.binary_identity(self.files, self.harness)

    def proof(self, engine):
        peer = dict(ranges=[dict(term=1,first=3,last=34),dict(term=1,first=35,last=66)],
                    acknowledgements=2,retries=0,heartbeats=1,probes=0,maxEntries=32,maxBodyBytes=928)
        refusal = [dict(peer=name,nativeInflights=2,allowsNextData=False,
                        **({'getNextSendIndex':-1} if engine=='JRAFT' else {})) for name in ('p','q')]
        return dict(schemaVersion='native-window-qualification-v1',status='PASS',engine=engine,
            jraftVersion='1.4.1',codec='LEGACY',requestBytes=29,setupRequests=1,measuredPerformance=False,
            nativeConfiguredWindow=2 if engine=='HYPERRAFT' else 1,effectiveDataWindow=2,maxEntries=32,
            maxBodyBytes=49152,baseIndex=2,eligibleThrough=130,thirdFullBatchEligible=True,
            thirdDataRequestBlocked=True,releasedBusinessResults=128,replicaStatesAgree=True,
            qualification=dict(peers={'p':copy.deepcopy(peer),'q':copy.deepcopy(peer)},nativeRefusal=refusal,heldNanos=50_000_000),
            identity=dict(gitCommit=self.source['commit'],gitDirty=False,**self.binaries,
                hyperraftWindowClassSha256='e'*64,jraftReplicatorClassSha256='f'*64,
                jvmArguments=['-Dhyperraft.diagnostics=true','-javaagent:/build/hyperraft-benchmark-0.1.0.jar']))

    def test_native_gate_keeps_configuration_source_and_observation_separate(self):
        for engine in ('HYPERRAFT','JRAFT'):
            result=window.validate(self.proof(engine),engine,self.source,self.binaries)
            self.assertEqual(2,result['effectiveDataWindow'])
            self.assertEqual(0,result['timedCases'])
            self.assertFalse(result['bodyThresholdBoundaryTested'])
            self.assertFalse(result['sbeWindowSeparatelyTested'])
            self.assertEqual(['FINAL'],result['checkpointsTested'])
        reviewed=window.require_source_review(window.SOURCE_REVIEW)
        self.assertEqual('SOURCE_REVIEWED',reviewed['status'])
        self.assertFalse(reviewed['currentRunnerSourceDownload'])

    def test_status_alone_cannot_mask_window_range_ack_or_result_failure(self):
        mutations=[lambda p:p.update(effectiveDataWindow=3),lambda p:p.update(nativeConfiguredWindow=2),
            lambda p:p.update(thirdDataRequestBlocked=False),lambda p:p.update(releasedBusinessResults=127),
            lambda p:p.update(replicaStatesAgree=False),lambda p:p.update(codec='SBE'),
            lambda p:p.update(setupRequests=0),lambda p:p.update(measuredPerformance=True),
            lambda p:p.update(eligibleThrough=98),
            lambda p:p['qualification'].update(heldNanos=250_000_000),
            lambda p:p['qualification']['peers']['p'].update(acknowledgements=1),
            lambda p:p['qualification']['peers']['p'].update(retries=1),
            lambda p:p['qualification']['peers']['p'].update(maxBodyBytes=1024),
            lambda p:p['qualification']['peers']['p']['ranges'][1].update(first=36),
            lambda p:p['qualification']['nativeRefusal'][1].update(peer='p'),
            lambda p:p['qualification']['nativeRefusal'][0].update(getNextSendIndex=67)]
        for mutation in mutations:
            proof=self.proof('JRAFT');mutation(proof)
            with self.subTest(proof=proof),self.assertRaises(ValueError):
                window.validate(proof,'JRAFT',self.source,self.binaries)

    def test_dirty_sources_and_actual_loaded_binary_drift_fail_closed(self):
        for key,value in [('gitDirty',True),('gitCommit','b'*40),('agentJarSha256','b'*64),
                          ('jraftCoreJarSha256','b'*64),('jraftCoreJarName','jraft-core-1.4.2.jar')]:
            proof=self.proof('HYPERRAFT');proof['identity'][key]=value
            with self.subTest(key=key),self.assertRaises(ValueError):
                window.validate(proof,'HYPERRAFT',self.source,self.binaries)
        with self.assertRaises(ValueError):
            window.validate(self.proof('HYPERRAFT'),'HYPERRAFT',dict(self.source,dirty=True),self.binaries)
        with self.assertRaises(ValueError):window.binary_identity({self.harness:'c'*64},self.harness)

    def test_original_bytes_and_binding_revalidate_then_reject_tampering(self):
        with tempfile.TemporaryDirectory() as temporary:
            root=Path(temporary);original=root/'original';original.mkdir();output=root/'preserved'
            for name,engine in [('hyperraft.json','HYPERRAFT'),('jraft.json','JRAFT')]:
                (original/name).write_bytes((json.dumps(self.proof(engine))+'\r\n').encode())
            proof=window.preserve(original,output,self.source,self.files,self.harness)
            self.assertEqual(proof,window.require(output,self.source,self.files,self.harness))
            for name in window.FILES[:2]:self.assertEqual((original/name).read_bytes(),(output/name).read_bytes())
            (output/'jraft.json').write_text((output/'jraft.json').read_text()+' ')
            with self.assertRaisesRegex(ValueError,'binding drift'):
                window.require(output,self.source,self.files,self.harness)
            with self.assertRaises(FileExistsError):
                window.preserve(original,output,self.source,self.files,self.harness)

    def test_source_review_is_original_evidence_and_new_archive_policy_is_exact(self):
        with tempfile.TemporaryDirectory() as temporary:
            path=Path(temporary)/'review.json';path.write_bytes(window.SOURCE_REVIEW.read_bytes()+b' ')
            with self.assertRaisesRegex(ValueError,'receipt changed'):window.require_source_review(path)
        for name in (*window.FILES,'binding.json'):
            path='provenance/native-window-qualification/'+name
            self.assertTrue(archive.allowed_write_performance(path))
            self.assertTrue(archive.allowed_gate_failure(path))
            self.assertFalse(archive.allowed_measured(path))
        self.assertFalse(archive.allowed_write_performance('provenance/native-window-qualification/anything.json'))

    def test_original_native_receipts_survive_the_complete_archive_transport(self):
        with tempfile.TemporaryDirectory() as temporary:
            root=Path(temporary);original=root/'native';original.mkdir()
            for name,engine in [('hyperraft.json','HYPERRAFT'),('jraft.json','JRAFT')]:
                (original/name).write_bytes((json.dumps(self.proof(engine))+'\r\n').encode())
            archive_preflight(root/'preflight',root/'preflight.json',1024)
            tree=root/'preflight/synthetic'
            proof=window.preserve(original,tree/'provenance/native-window-qualification',
                self.source,self.files,self.harness)
            stream=io.StringIO()
            archive.emit(tree,'native-window',stream,limits=archive.PERFORMANCE_LIMITS,purpose=archive.WRITE_PERFORMANCE)
            log=root/'archive.log';log.write_text(stream.getvalue())
            archive.restore(log,root/'restored',archive.PERFORMANCE_LIMITS)
            self.assertEqual(proof,window.require(root/'restored/provenance/native-window-qualification',
                self.source,self.files,self.harness))
            for name in window.FILES[:2]:
                self.assertEqual((original/name).read_bytes(),
                    (root/'restored/provenance/native-window-qualification'/name).read_bytes())


if __name__=='__main__':unittest.main()
