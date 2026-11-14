import copy
import hashlib
import io
import json
from pathlib import Path
import tempfile
import subprocess
import unittest
from unittest.mock import patch

import normal_write_performance_stages as experiment
from normal_five_changes import Experiment, schedule, scenario, validate_case
import evidence_log_archive as archive
import normal_write_source_qualification as sources
from write_performance_archive_preflight import run as archive_preflight
from normal_send_path_analysis import Timeline, activity, partition


class WritePerformanceStagesTest(unittest.TestCase):
    def request(self):
        return dict(experiment='normal-write-performance-stages', cases=96, primaryCases=84,
                    steadyCases=72,coldCases=12,codecCases=12,budgetSeconds=9060,
                    budgets=dict(steadySeconds=7200,codecSeconds=1260,coldSeconds=600),stageOrder=list(experiment.STAGE_ORDER),incrementalOrder=list(experiment.INCREMENTAL_ORDER),
                    primaryCodec='ACCOUNT_V1',codecComparison='ACCOUNT_SBE_V1',automaticRetry=False,
                    revision=3,acceptance=dict(experiment.ACCEPTANCE),codecSchemaSha256='c'*64,
                    replicationPolicy=dict(sources.WINDOW_POLICY),
                    observabilityPolicy=dict(sources.OBSERVATION),
                    checkpoints=dict(before=experiment.BASELINE, a1='a'*40,buffers='b'*40,
                                     c1='c'*40,a2='d'*40,notice='f'*40,r5='e'*40))

    def h_policy(self):
        return [dict(mode='EFFECTIVE_V1',requestedEffectiveWindow=2,nativeConfiguredWindow=2,
                     sourceDerivedDataWindow=2,nativeInflightByteBudget=98304,
                     observedDataWindow='NOT_MEASURED_IN_CASE')]*3

    def j_policy(self):
        return dict(mode='EFFECTIVE_V1',requestedEffectiveWindow=2,nativeConfiguredWindow=1,
                    sourceDerivedDataWindow=2,appendBodyThreshold=49152,snapshotCopyByteLimit=49152,
                    appendBodyThresholdScope='data bytes checked before adding the next entry; not a hard wire-byte limit',
                    observedDataWindow='NOT_MEASURED_IN_CASE')

    def window_flags(self):
        return ['-Dbenchmark.replication.requests=2','-Dbenchmark.replication.windowAlignment=EFFECTIVE_V1']

    def test_effective_window_must_match_actual_native_and_append_body_options(self):
        h=dict(replicationPolicy=self.h_policy())
        j=dict(replicationPolicy=self.j_policy(),maxBodySize=49152)
        experiment.require_replication_policy('HYPERRAFT',h)
        experiment.require_replication_policy('JRAFT',j)
        for bad in (dict(j,maxBodySize=524288),dict(j,replicationPolicy=dict(self.j_policy(),nativeConfiguredWindow=2)),
                    dict(j,replicationPolicy=dict(self.j_policy(),observedDataWindow=2))):
            with self.assertRaises(ValueError):experiment.require_replication_policy('JRAFT',bad)
        with self.assertRaises(ValueError):
            experiment.require_replication_policy('HYPERRAFT',dict(replicationPolicy=[dict(self.h_policy()[0],nativeConfiguredWindow=1)]*3))

    def test_requested_matrix_is_bounded_and_each_phase_gets_equal_work(self):
        plan=schedule(experiment.EXPERIMENT)
        self.assertEqual(72,len(plan))
        self.assertEqual(72,len({case['name'] for case in plan}))
        for kind in experiment.EXPERIMENT.kinds:
            for variant,*_ in experiment.VARIANTS:
                cells=[c for c in plan if c['kind']==kind and c['variant']==variant]
                self.assertEqual([1,2,3],[c['repetition'] for c in cells])
                self.assertIn(sum(c['position'] for c in cells),(13,14))
                self.assertTrue(all(c['window']==2 and c['history']=='SHARED' for c in cells))
        codecs=schedule(experiment.CODEC_EXPERIMENT)
        self.assertEqual(12,len(codecs))
        self.assertEqual({'fixed-default','fixed-history'},{c['kind'] for c in codecs})
        self.assertEqual({'HYPERRAFT','JRAFT'},{c['engine'] for c in codecs})
        self.assertTrue(all(c['runtime']=='r5' for c in codecs))
        self.assertEqual(9060,experiment.EXPERIMENT.budget_seconds+experiment.CODEC_EXPERIMENT.budget_seconds+600)

    def test_request_rejects_expansion_changed_baseline_missing_stage_or_schema(self):
        value=self.request()
        with patch.object(experiment,'read_json',return_value=value):
            self.assertEqual(value,experiment.request())
        mutations=[dict(revision=2),dict(replicationPolicy=dict(sources.WINDOW_POLICY,effectiveDataWindow=1)),dict(cases=97),dict(budgetSeconds=9061),dict(automaticRetry=True),
                   dict(stageOrder=['B','A1','C1','A2','D']),dict(primaryCodec='SBE'),
                   dict(observabilityPolicy=dict(sources.OBSERVATION,fixed=True)),
                   dict(checkpoints=dict(value['checkpoints'],a1=value['checkpoints']['buffers'])),
                   dict(codecSchemaSha256='0'*64),dict(codecSchemaSha256=None),
                   dict(checkpoints=dict(value['checkpoints'],before='a'*40)),
                   dict(checkpoints=dict(value['checkpoints'],a1='0'*40)),
                   dict(checkpoints={'before':experiment.BASELINE}),
                   dict(acceptance=dict(experiment.ACCEPTANCE,p99RatioAtMost=1.1))]
        for mutation in mutations:
            with self.subTest(mutation=mutation),patch.object(experiment,'read_json',return_value=dict(value,**mutation)):
                with self.assertRaises(ValueError):experiment.request()

    def test_shared_execution_defaults_keep_historical_payload_and_jvm_behavior(self):
        old=Experiment((('H','r5','HYPERRAFT','SHARED',1),))
        self.assertTrue(old.observe_fixed)
        self.assertFalse(experiment.EXPERIMENT.observe_fixed)
        self.assertFalse(experiment.CODEC_EXPERIMENT.observe_fixed)
        self.assertEqual((),old.jvm_options)
        self.assertEqual(29,old.payload_bytes)
        self.assertEqual(29,scenario('fixed-default')['payload'])
        self.assertEqual(32,scenario('fixed-default',32)['payload'])
        self.assertEqual(('-Dbenchmark.accountCodec=LEGACY','-Dbenchmark.replication.windowAlignment=EFFECTIVE_V1'),experiment.EXPERIMENT.jvm_options)
        self.assertIsNone(old.fixture_window)
        self.assertEqual(2,experiment.EXPERIMENT.fixture_window)

    def test_case_environment_must_match_new_profile_without_changing_legacy_default(self):
        with tempfile.TemporaryDirectory() as temporary:
            folder=Path(temporary)
            env=dict(gitCommit='a'*40,gitDirty=False,engine='hyperraft',diagnosticRecording=False,
                     physicalObservation=False,jdkVersion='21',cpuModel='fixture',cpuCores=2,
                     filesystem='fixture',isolation='fixture')
            (folder/'environment.json').write_text(json.dumps(env))
            (folder/'matrix.json').write_text(json.dumps(dict(accountHistory='SHARED',
                nativeSettings=dict(replicationWindowRequested=1))))
            cell=dict(kind='fixed-default',engine='HYPERRAFT',history='SHARED',window=1)
            with patch('normal_five_changes.validate_result',return_value=dict(driverDrops=0)):
                validate_case(folder,cell,dict(commit='a'*40),observe_fixed=False)
                with self.assertRaisesRegex(ValueError,'observation mode'):
                    validate_case(folder,cell,dict(commit='a'*40))
                env['physicalObservation']=True
                (folder/'environment.json').write_text(json.dumps(env))
                validate_case(folder,cell,dict(commit='a'*40))
                with self.assertRaisesRegex(ValueError,'observation mode'):
                    validate_case(folder,cell,dict(commit='a'*40),observe_fixed=False)

    def test_effective_observability_and_stable_durability_are_required(self):
        native=dict(replicationWindowRequested=2,appendEntries=32,appendBytes=49152,
                    batchWaitNanos=0,nodes=3,groups=1,durability=sources.DURABILITY,
                    observability=[dict(enabled=False,jvmMetrics=False,listenerBound=False)]*3,
                    replicationPolicy=self.h_policy())
        experiment.require_native_settings('HYPERRAFT','fixed-default',native)
        # Historical runners accept the new common-harness semantic label too.
        experiment.historical_native_settings('HYPERRAFT','fixed-default',dict(native,replicationWindowRequested=1))
        for changed in (dict(durability='WAL force; metadata replace and directory force; committed Apply success'),
                        dict(observability=[]),dict(observability=[dict(enabled=False,jvmMetrics=False,listenerBound=True)]*3),
                        dict(observability=[dict(enabled=True,jvmMetrics=False,listenerBound=True)]*3)):
            with self.assertRaises(ValueError):
                experiment.require_native_settings('HYPERRAFT','fixed-default',dict(native,**changed))
        diagnostic=dict(observability=[dict(enabled=True,jvmMetrics=False,listenerBound=True)]*3,replicationPolicy=self.h_policy())
        experiment.require_native_settings('HYPERRAFT','diagnostic',diagnostic)
        with self.assertRaises(ValueError):experiment.require_cold_observability('HYPERRAFT',diagnostic)
        j=dict(maxReplicatorInflightMsgs=1,maxEntriesSize=32,maxByteCountPerRpc=49152,applyBatch=32,
               pipeline=True,sync=True,syncMeta=True,disruptorBufferSize=4096,
               observability=[dict(enableMetrics=False)]*3,maxBodySize=49152,replicationPolicy=self.j_policy())
        experiment.require_native_settings('JRAFT','fixed-default',j)
        with self.assertRaises(ValueError):
            experiment.require_native_settings('JRAFT','fixed-default',dict(j,observability=[dict(enableMetrics=True)]*3))

    def test_observer_commands_cannot_enable_asymmetric_cost_in_acceptance_population(self):
        def receipt(kind,command):return dict(plan=[dict(kind=kind)],cases=[dict(command=command)])
        command=['java','-Dbenchmark.observe=false',*self.window_flags(),'Main']
        experiment.require_observer_commands(receipt('fixed-default',command))
        experiment.require_observer_commands(receipt('diagnostic',['java','-Dbenchmark.observe=true',*self.window_flags()]))
        for bad in (['java'],command+['-Dbenchmark.observe=true'],['java','-Dbenchmark.observe=true'],
                    command+['-javaagent:observer.jar'],command+['-Dbenchmark.atomicWriteProbes=true']):
            with self.assertRaises(ValueError):experiment.require_observer_commands(receipt('fixed-history',bad))
        experiment.require_observer_commands(dict(plan=[dict(profile='probe-free')],
            cases=[dict(command=command)]),cold=True)
        with self.assertRaises(ValueError):experiment.require_observer_commands(dict(plan=[],cases=[]))

    def test_seven_distinct_ordered_production_commits_are_rechecked_offline(self):
        with tempfile.TemporaryDirectory() as temporary:
            root=Path(temporary)
            def git(*args):return subprocess.check_output(['git',*args],cwd=root,stderr=subprocess.PIPE).decode().strip()
            git('init','-q');git('config','user.name','Fixture');git('config','user.email','fixture@example.invalid')
            code=root/'hyperraft-runtime/src/main/java/Owner.java';code.parent.mkdir(parents=True)
            pins={}
            for i,key in enumerate(sources.KEYS):
                code.write_text('version '+str(i));git('add','.');git('commit','-qm','fixture '+key)
                pins[key]=git('rev-parse','HEAD')
            proof=sources.stage_chain(root,pins)
            self.assertEqual(6,len(proof))
            self.assertTrue(all(p['productionPaths']==['hyperraft-runtime/src/main/java/Owner.java'] for p in proof))
            duplicate=dict(pins,a1=pins['before'])
            with self.assertRaisesRegex(ValueError,'distinct'):sources.stage_chain(root,duplicate)
            reversed=dict(pins,a1=pins['buffers'],buffers=pins['a1'])
            with self.assertRaisesRegex(ValueError,'descendant'):sources.stage_chain(root,reversed)
            docs=root/'docs/review.md';docs.parent.mkdir();docs.write_text('review')
            git('add','.');git('commit','-qm','report only');measured=git('rev-parse','HEAD')
            self.assertEqual(['docs/review.md'],sources.final_changes(root,pins['r5'],measured))
            code.write_text('unqualified production change');git('add','.');git('commit','-qm','production drift')
            # A newer HEAD must not change qualification of the explicit measured commit.
            self.assertEqual(['docs/review.md'],sources.final_changes(root,pins['r5'],measured))
            with self.assertRaisesRegex(ValueError,'production/build'):
                sources.final_changes(root,pins['r5'],git('rev-parse','HEAD'))
            git('reset','--hard',measured)
            (root/'README.md').write_text('docs only');git('add','.');git('commit','-qm','docs only')
            with self.assertRaisesRegex(ValueError,'no production'):
                sources.stage_chain(root,dict(pins,notice=pins['r5'],r5=git('rev-parse','HEAD')))
            saved=dict(schema=1,stageChain=proof)
            with patch.object(sources,'qualify',return_value=copy.deepcopy(saved)):
                sources.require(root,pins,saved)
                saved['stageChain'][0]['productionDiffSha256']='0'*64
                with self.assertRaisesRegex(ValueError,'evidence mismatch'):sources.require(root,pins,saved)

    def test_persistence_source_recognition_rejects_force_drift_without_claiming_counts(self):
        repository=Path(__file__).resolve().parents[2]
        def source(_root,_show,identity):return (repository/identity.split(':',1)[1]).read_bytes()
        with patch.object(sources,'git',side_effect=source):
            value=sources.persistence(repository,'a'*40)
            self.assertEqual('SOURCE_QUALIFIED',value['status'])
            self.assertEqual('UNKNOWN',value['physicalForceCounts'])
            self.assertEqual('UNKNOWN',value['physicalWriteCalls'])
            self.assertEqual(7,len(value['files']))
            self.assertIn('52-byte',value['metadata']['format'])
            self.assertTrue(all(row['line']>0 and row['fileSha256']==value['files'][row['path']] for row in value['evidence']))
        def drift(*args):
            raw=source(*args)
            return raw.replace(b'io.force(channel, true);',b'io.force(channel, false);') if 'LogMetadataJournal.java' in args[-1] else raw
        with patch.object(sources,'git',side_effect=drift):
            with self.assertRaisesRegex(ValueError,'metadataForceTrue'):sources.persistence(repository,'a'*40)

    def test_shared_owner_network_and_ready_work_are_clipped_not_counted_as_idle(self):
        events=[dict(stage=stage,startNanos=start,endNanos=end,peer='peer',firstIndex=1,lastIndex=1)
            for stage,start,end in [('io.hyperraft.transport.aeron.peer.AeronPeerDuty.poll',0,10),
                                   ('io.hyperraft.runtime.replica.ReplicaSchedule.claim',10,12),
                                   ('io.hyperraft.transport.aeron.peer.AeronPeerDuty.drain',12,20),
                                   ('H_PUBLICATION',14,16)]]
        totals,_=partition(5,18,1,'peer',Timeline([(0,(True,1,False))]),
                           Timeline([(0,True)]),activity(events))
        self.assertEqual(dict(NETWORK_INPUT=5,READY_SCHEDULE=2,NETWORK_OUTPUT=4,CURRENT_PUBLICATION=2),totals)
        self.assertEqual(13,sum(totals.values()))

    def test_codec_identity_rejects_unequal_schema_and_byte_lengths(self):
        legacy=dict(codec='LEGACY',schemaId=0,schemaVersion=1,schemaSha256='N/A',requestBytes=29,resultBytes=41)
        sbe=dict(codec='SBE',schemaId=4201,schemaVersion=1,schemaSha256='c'*64,requestBytes=32,resultBytes=41)
        with patch.object(experiment,'request',return_value=self.request()):
            for codec,meta in [('LEGACY',legacy),('SBE',sbe)]:
                self.assertEqual(meta,experiment.require_codec_metadata({'accountCodec':meta},codec))
                for change in (dict(requestBytes=30),dict(resultBytes=40),dict(schemaVersion=2),dict(codec='OTHER')):
                    with self.assertRaises(ValueError):
                        experiment.require_codec_metadata({'accountCodec':dict(meta,**change)},codec)
            with self.assertRaises(ValueError):
                experiment.require_codec_metadata({'accountCodec':dict(sbe,schemaSha256='d'*64)},'SBE')

    def test_command_selection_is_explicit_and_sbe_cannot_have_a_stage_agent(self):
        def receipt(command):return dict(cases=[dict(command=command)])
        command=['java','-Dbenchmark.accountCodec=SBE','Main']
        experiment.require_codec_commands(receipt(command),'SBE')
        for bad in (["java"],command+['-Dbenchmark.accountCodec=LEGACY'],
                    command+['-javaagent:observer.jar'],command+['-Dbenchmark.sendPathProbes=true']):
            with self.assertRaises(ValueError):experiment.require_codec_commands(receipt(bad),'SBE')

    def test_cold_and_codec_cannot_be_qualified_after_primary_correlation_failure(self):
        with patch.object(experiment,'require_steady_terminal',side_effect=ValueError('primary failed')), \
                patch.object(experiment,'reduce_output') as reducer:
            with self.assertRaisesRegex(ValueError,'primary failed'):
                experiment.validate_codec(Path('/tmp/codec'),Path('/tmp/report'))
            reducer.assert_not_called()

    def test_checkpoint_proof_rejects_dirty_or_different_complete_runtime(self):
        pins=self.request()['checkpoints']
        sources={key:dict(commit=sha,dirty=False) for key,sha in pins.items()}
        receipt=dict(sources=sources,runtimeQualification=dict(checkpoints=pins,
            finalProductionUnchanged=True,sources=copy.deepcopy(sources),allowedFinalChanges=['scripts/benchmark/new.py']))
        with patch.object(experiment,'request',return_value=self.request()), \
                patch.object(experiment,'require_source_qualification'), \
                patch.object(experiment.source_evidence,'final_changes',return_value=['scripts/benchmark/new.py']):
            experiment.require_qualification(receipt)
            for change in (dict(dirty=True),dict(commit='f'*40)):
                bad=copy.deepcopy(receipt);bad['sources']['a1'].update(change)
                with self.assertRaises(ValueError):experiment.require_qualification(bad)

    def test_all_four_sidecars_are_bound_to_the_actual_qualified_summary(self):
        with tempfile.TemporaryDirectory() as temporary:
            root=Path(temporary)
            for name in experiment.ANALYSIS_FILES:(root/name).write_text('{"sameRun":true}\n')
            summary=dict(analysisDigests=experiment.analysis_digests(root))
            experiment.require_analysis_digests(root,summary)
            (root/'outbound-publication.json').write_text('{"wrongRun":true}\n')
            with self.assertRaisesRegex(ValueError,'sidecar digests'):
                experiment.require_analysis_digests(root,summary)

    def test_actual_native_fixture_requires_current_harness_and_original_recording(self):
        with tempfile.TemporaryDirectory() as temporary:
            root=Path(temporary);recording=root/'stages.jfr';recording.write_bytes(b'synthetic-unit-fixture')
            proof=dict(status='PASS',purpose='NATIVE_AGENT_CORRECTNESS_ONLY',timedCases=0,messages=4,
                claimCommits=2,positiveOffers=2,bothEncodingRepresentations=True,
                receiverBytesMatched=True,crossThreadIdentityVerified=True,harnessSha256='a'*64,
                recordingSha256=hashlib.sha256(recording.read_bytes()).hexdigest())
            (root/'publication.json').write_text(json.dumps(proof))
            experiment.require_native_publication_proof(root,'a'*64)
            with self.assertRaises(ValueError):experiment.require_native_publication_proof(root,'b'*64)
            recording.write_bytes(b'changed')
            with self.assertRaises(ValueError):experiment.require_native_publication_proof(root,'a'*64)

    def test_archive_prerequisite_rejects_small_missing_or_failed_transport_proofs(self):
        proof=dict(status='PASS',purpose='SYNTHETIC_TRANSPORT_ONLY',timedCases=0,
            profile='write-performance-v1',matrixPaths=dict(measurement=72,codec=12,cold=12),
            fullCapacityPreflight=True,payloadBytes=257*1024**2,payloadSha256='a'*64,
            logBytes=360*1024**2,logSha256='b'*64,restoredFilesVerified=True,completeEndVerified=True,
            archive=dict(purpose=archive.WRITE_PERFORMANCE,codec='ustar.xz',archiveBytes=258*1024**2,
                rawBytes=258*1024**2,archiveSha256='c'*64,manifestSha256='d'*64))
        with tempfile.TemporaryDirectory() as temporary:
            path=Path(temporary)/'preflight.json'
            path.write_text(json.dumps(proof))
            self.assertEqual(proof,experiment.require_archive_preflight(path))
            for change in (dict(fullCapacityPreflight=False),dict(completeEndVerified=False),
                           dict(timedCases=96),dict(matrixPaths=dict(measurement=63,cold=12,codec=12)),
                           dict(archive=dict(proof['archive'],archiveBytes=256*1024**2)),
                           dict(payloadSha256='0'*64),dict(logBytes=769*1024**2)):
                path.write_text(json.dumps(dict(proof,**change)))
                with self.assertRaises(ValueError):experiment.require_archive_preflight(path)

    def test_archive_policy_preserves_old_limits_and_rejects_extra_cases(self):
        path='measurement/diagnostic-3-7-H_A2/synthetic/stages.jfr'
        self.assertFalse(archive.allowed(path))
        self.assertTrue(archive.allowed(path,archive.WRITE_PERFORMANCE))
        self.assertEqual(256*1024**2,archive.DEFAULT.compressed)
        self.assertEqual(512*1024**2,archive.PERFORMANCE_LIMITS.compressed)
        for bad in (path.replace('-7-','-9-'),path.replace('H_A2','H_UNKNOWN'),
                    'codec/diagnostic-1-1-H_SBE/case/stages.jfr',
                    'codec/fixed-default-1-3-H_SBE/case/matrix.json'):
            self.assertFalse(archive.allowed(bad,archive.WRITE_PERFORMANCE))

    def test_checkpoint_fixture_policy_is_finite_and_original_bytes_survive(self):
        run='20261114-120000-normal-stages-aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee'
        with tempfile.TemporaryDirectory() as temporary:
            root=Path(temporary)
            archive_preflight(root/'work',root/'preflight.json',1024)
            source=root/'work/synthetic'; originals={}
            for key in experiment.CHECKPOINT_KEYS:
                for name in archive.CHECKPOINT_FILES:
                    relative=f'provenance/checkpoint-fixtures/{key}/{run}/{name}'
                    data=(key+' '+name+' original\r\n').encode();originals[relative]=data
                    path=source/relative;path.parent.mkdir(parents=True,exist_ok=True);path.write_bytes(data)
                    self.assertTrue(archive.allowed(relative,archive.WRITE_PERFORMANCE))
                    self.assertTrue(archive.allowed(relative,archive.GATE_FAILURE))
                    self.assertFalse(archive.allowed(relative,archive.MEASURED))
            for bad in (f'other/{run}/stages.jfr',f'before/{run}/matrix.json',
                        'before/stages.jfr','anything.log'):
                self.assertFalse(archive.allowed('provenance/checkpoint-fixtures/'+bad,archive.WRITE_PERFORMANCE))
            stream=io.StringIO()
            archive.emit(source,'checkpoint-fixtures',stream,limits=archive.PERFORMANCE_LIMITS,purpose=archive.WRITE_PERFORMANCE)
            log=root/'fixture.log';log.write_text(stream.getvalue())
            archive.restore(log,root/'restored',archive.PERFORMANCE_LIMITS)
            for relative,data in originals.items():self.assertEqual(data,(root/'restored'/relative).read_bytes())

    def test_checkpoint_manifest_and_common_run_identity_are_required_before_revalidation(self):
        results={key:dict(status='PASS',requests=128) for key in experiment.CHECKPOINT_KEYS}
        receipt=dict(sources={'r5':dict(commit='a'*40)},binaries={'r5':{'harness.jar':'b'*64}},
                     harness='harness.jar',workflow=dict(runId='123',attempt='1'))
        proof=dict(receipt,status='PASS',purpose='COMMON_HARNESS_CORRECTNESS_ONLY',timedCases=0,
                   fixtureCases=8,requestsPerEngine=128,results=results)
        with tempfile.TemporaryDirectory() as temporary:
            root=Path(temporary);(root/'qualification.json').write_text(json.dumps(proof)+'\n')
            (root/'before.log').write_bytes(b'original native process output\r\n')
            (root/'manifest.json').write_text(json.dumps(experiment.checkpoint_manifest(root)))
            with patch.object(experiment,'checkpoint_fixture_results',return_value=results) as revalidate:
                self.assertEqual(proof,experiment.require_checkpoint_fixtures(root,receipt))
                revalidate.assert_called_once_with(root,receipt['sources'])
                for change in (dict(harness='different.jar'),dict(workflow=dict(runId='124',attempt='1')),
                               dict(binaries={'r5':{'harness.jar':'c'*64}})):
                    with self.assertRaisesRegex(ValueError,'identity mismatch'):
                        experiment.require_checkpoint_fixtures(root,dict(receipt,**change))
                (root/'before.log').write_bytes(b'tampered')
                with self.assertRaisesRegex(ValueError,'manifest mismatch'):
                    experiment.require_checkpoint_fixtures(root,receipt)

    def test_failed_offline_checkpoint_correlation_cannot_overwrite_original_sidecars(self):
        run='20261114-120000-normal-stages-aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee'
        with tempfile.TemporaryDirectory() as temporary:
            root=Path(temporary);folder=root/'before'/run;folder.mkdir(parents=True)
            (folder/'account.json').write_text('{}')
            (folder/'stage-summary.json').write_bytes(b'original summary\r\n')
            (folder/'request-stages.jsonl').write_bytes(b'original rows\r\n')
            def changed(copy,*args,**kwargs):(copy/'stage-summary.json').write_text('different result')
            with patch.object(experiment,'validate_case',side_effect=changed):
                with self.assertRaisesRegex(ValueError,'correlation sidecar differs'):
                    experiment.checkpoint_fixture_results(root,{'before':dict(commit='a'*40)})
            self.assertEqual(b'original summary\r\n',(folder/'stage-summary.json').read_bytes())
            self.assertEqual(b'original rows\r\n',(folder/'request-stages.jsonl').read_bytes())

    def test_native_agent_receipt_and_original_jfr_survive_new_archive_policy(self):
        with tempfile.TemporaryDirectory() as temporary:
            root=Path(temporary)
            archive_preflight(root/'work',root/'preflight.json',1024)
            source=root/'work/synthetic'
            native=source/'provenance/normal-publication-fixtures';native.mkdir(parents=True)
            originals={'publication.json':b'{"purpose":"SYNTHETIC_UNIT_ONLY"}\n','stages.jfr':b'FLR synthetic native fixture'}
            for name,data in originals.items():(native/name).write_bytes(data)
            stream=io.StringIO()
            archive.emit(source,'native-proof',stream,limits=archive.PERFORMANCE_LIMITS,purpose=archive.WRITE_PERFORMANCE)
            log=root/'native.log';log.write_text(stream.getvalue())
            archive.restore(log,root/'restored-native',archive.PERFORMANCE_LIMITS)
            for name,data in originals.items():
                path='provenance/normal-publication-fixtures/'+name
                self.assertEqual(data,(root/'restored-native'/path).read_bytes())
                self.assertTrue(archive.allowed(path,archive.GATE_FAILURE))
                self.assertFalse(archive.allowed(path,archive.MEASURED))

    def test_synthetic_archive_round_trip_covers_every_case_without_claiming_measurement(self):
        with tempfile.TemporaryDirectory() as temporary:
            root=Path(temporary)
            result=archive_preflight(root/'work',root/'receipt.json',64*1024)
            self.assertEqual('PASS',result['status'])
            self.assertEqual(0,result['timedCases'])
            self.assertEqual({'measurement':72,'cold':12,'codec':12},result['matrixPaths'])
            self.assertFalse(result['fullCapacityPreflight'])
            self.assertTrue(result['completeEndVerified'])
            with self.assertRaisesRegex(ValueError,'must be new'):
                archive_preflight(root/'work',root/'receipt.json',64*1024)
            lines=(root/'work/synthetic.log').read_text().splitlines()
            (root/'truncated.log').write_text('\n'.join(lines[:-1])+'\n')
            with self.assertRaises(ValueError):
                archive.restore(root/'truncated.log',root/'bad-restore',archive.PERFORMANCE_LIMITS)
            self.assertFalse((root/'bad-restore').exists())


if __name__=='__main__':unittest.main()
