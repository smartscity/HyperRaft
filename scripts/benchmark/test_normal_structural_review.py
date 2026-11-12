import copy
import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ElementTree
from normal_structural_stages import validation_stamp

from normal_structural_review import (VARIANTS, KINDS, admission_values, check_matrix,
                                      commit_queue_io_distribution, durable_batch_sizes,
                                      fixed_population, flow, report, trial_increment_summary,
                                      check_local_links, cold_region_label, cold_lines,
                                      resource_lines, resource_overview)
from normal_commit_observation import observe as commit_observation
from normal_stage_analysis import STAGES


class StructuralReviewTest(unittest.TestCase):
    def test_fixed_population_recomputes_quantiles_and_normalizes_process_totals(self):
        def case(durations, cpu, allocation):
            return dict(driver=dict(elapsedNanos=1_000_000_000, rows=[
                dict(outcome='SUCCESS', issuedNanos=0, completedNanos=nanos)
                for nanos in durations]), resourcesDelta=dict(processCpuNanos=cpu,
                    allocatedBytes=allocation, gcCount=1, gcMillis=2))
        cases = [case([1_000_000] * 100, 1_000_000, 1024),
                 case([2_000_000] * 100, 2_000_000, 2048),
                 case([100_000_000], 3_000_000, 3072)]
        value = fixed_population(cases)
        self.assertEqual(201, value['requests'])
        self.assertEqual(2, value['latency']['p99Ms'])
        self.assertAlmostEqual(6 / 201, value['cpuMsPerRequest'])
        self.assertAlmostEqual(6 / 201, value['allocatedKiBPerRequest'])
        self.assertEqual(3, value['gcCount'])
        self.assertEqual(6, value['gcMillis'])
        self.assertEqual(67, value['tps'])
        cases[0]['resourcesDelta']['allocatedBytes'] = -1
        self.assertIsNone(fixed_population(cases)['allocatedKiBPerRequest'])
        cases[0]['driver']['rows'][0]['outcome'] = 'FAILED'
        with self.assertRaises(ValueError):
            fixed_population(cases)

    def test_full_matrix_rejects_duplicate_missing_and_legacy_cases(self):
        summary = dict(status='COMPLETE', sources={key: {} for key in ('before','s1','s2','s3','s4','r5')},
            samples=[dict(kind=kind, variant=variant, repetition=trial)
                     for kind in KINDS for variant in VARIANTS for trial in (1,2,3)])
        check_matrix(summary)
        for sample in [summary['samples'][:-1], summary['samples'][1:]+[summary['samples'][1]],
                       summary['samples'][:27]]:
            with self.assertRaises(ValueError):
                check_matrix(dict(summary, samples=sample))

    def test_commit_combined_distribution_preserves_per_request_closure_not_percentile_sum(self):
        rows = [dict(stages=dict(commit_queue=1,commit_io=100)),
                dict(stages=dict(commit_queue=100,commit_io=1))]
        dist = commit_queue_io_distribution(rows,'H_S3')
        self.assertAlmostEqual(.000101,dist['p99Ms'])
        self.assertAlmostEqual(.000101,dist['meanMs'])
        self.assertIsNone(commit_queue_io_distribution(rows,'JRAFT'))

    def test_increment_directions_keep_mixed_trials_and_do_not_declare_significance(self):
        samples=[]
        for variant,means,p99s in [('H_BEFORE',[10,10,10],[20,20,20]),
                                   ('H_S1',[9,11,8],[21,19,20])]:
            samples += [dict(variant=variant,kind='fixed-default',repetition=i,
                             issueLatency=dict(meanMs=m,p99Ms=p))
                        for i,(m,p) in enumerate(zip(means,p99s),1)]
        result=trial_increment_summary(dict(samples=samples),'H_BEFORE','H_S1','fixed-default')
        self.assertEqual(dict(lower=2,higher=1,equal=0),result['directions']['meanDeltaMs'])
        self.assertEqual(dict(lower=1,higher=1,equal=1),result['directions']['p99DeltaMs'])
        self.assertEqual([1,-1,0],[r['p99DeltaMs'] for r in result['repetitions']])
        with self.assertRaises(ValueError):
            trial_increment_summary(dict(samples=samples[:-1]),'H_BEFORE','H_S1','fixed-default')

    def test_batch_counts_keep_physical_batch_identity_and_require_complete_coverage(self):
        rows = [dict(index=i) for i in range(2,6)]
        def batch(first,last,node='leader'):
            return dict(type='io.hyperraft.WriteStage',stage='DURABLE',firstIndex=first,
                        lastIndex=last,requests=last-first+1,node=node)
        events = [batch(1,1),batch(2,4),batch(5,5),batch(2,5,'follower')]
        self.assertEqual([3,1],durable_batch_sizes(events,rows,'leader'))
        for bad in [events+[batch(5,5)], [batch(2,4)], [batch(1,5)]]:
            with self.assertRaises(ValueError):
                durable_batch_sizes(bad,rows,'leader')

    def test_admission_raw_values_preserve_both_partitions_and_observer_lag(self):
        rows = [dict(requestId=1, index=2, startNanos=10, stages=dict(admission=90)),
                dict(requestId=2, index=3, startNanos=12, stages=dict(admission=88))]
        events = []
        for rid, times in [(1, [20,30,90]), (2, [22,32,95])]:
            for name, time in zip(('SERVER_SUBMIT','MAILBOX_OFFER','MAILBOX_DRAIN'), times):
                events.append(dict(stage=name, requestId=rid, startNanos=time, admissionSchema=2,
                    threadId=7, batchDrainedNanos=80 if name == 'MAILBOX_DRAIN' else 0))
        events.append(dict(type='io.hyperraft.WriteStage', stage='RESERVED', firstIndex=2,
                           lastIndex=3, threadId=7))
        values = admission_values(events, rows)
        self.assertEqual([10,15], values['drainMarkerLag'])
        self.assertEqual([50,48], values['offerToBatchDrain'])
        self.assertEqual([20,20], values['batchDrainToReserved'])
        for i, row in enumerate(rows):
            for pair in [('mailboxResidence','extractedToReserved'),
                         ('offerToBatchDrain','batchDrainToReserved')]:
                self.assertEqual(row['stages']['admission'], sum(values[k][i] for k in
                                 ('driverToRuntime','serverToOffer',*pair)))
        legacy = copy.deepcopy(events)
        for event in legacy:
            event.pop('admissionSchema', None)
            event.pop('batchDrainedNanos', None)
        with self.assertRaises(ValueError):
            admission_values(legacy, rows)

    def test_flow_keeps_positions_nine_twelve_and_fused_overlap_in_both_languages(self):
        stages = {v: {key: dict(meanMs=1,p99Ms=2) for key,_,_ in STAGES} for v in VARIANTS}
        for key in ('commit_queue','commit_io'):
            stages['JRAFT'][key] = None
        for zh in (True, False):
            text = flow(stages, zh)
            for prefix in ('H','J'):
                self.assertIn(prefix+'9[', text)
                self.assertIn(prefix+'12[', text)
            self.assertIn('N/A', text)
            self.assertIn('H7 -.', text)
            self.assertIn('.-> H11', text)
            self.assertIn('1.000 ms Mean / 2.000 ms P99', text)

    def test_late_durable_marker_preserves_full_io_and_sequential_request_closure(self):
        # Apply can observe published metadata before its post-publication marker.
        start,accepted,dispatch,begin,apply,durable,callback,computed,installed,done=(
            v*1_000_000 for v in (0,5,10,20,50,60,90,55,60,70))
        observation=commit_observation([dispatch,begin,durable,callback],apply)
        values=dict(admission=accepted-start,commit_ready=dispatch-accepted,
                    apply_dispatch=apply-dispatch,compute=computed-apply,
                    install=installed-computed,delivery=done-installed,
                    commit_queue=begin-dispatch,commit_io=durable-begin)
        self.assertEqual(done-start,sum(values[k] for k in
            ('admission','commit_ready','apply_dispatch','compute','install','delivery')))
        self.assertEqual(values['apply_dispatch'],sum(observation['partsNanos'].values()))
        self.assertGreater(values['commit_queue']+values['commit_io'],values['apply_dispatch'])
        self.assertEqual(10_000_000,observation['signedDurableMarkerMinusApplyNanos'])
        stages={v:{key:dict(meanMs=values.get(key,1_000_000)/1e6,
                            p99Ms=values.get(key,1_000_000)/1e6) for key,_,_ in STAGES}
                for v in VARIANTS}
        for key in ('commit_queue','commit_io'):stages['JRAFT'][key]=None
        with tempfile.TemporaryDirectory() as directory:
            output=Path(directory)
            for language,zh in [('zh-CN',True),('en',False)]:
                diagram=flow(stages,zh)
                self.assertIn('H1 --> H9 --> H12 --> H3 --> H4 --> H5',diagram)
                self.assertIn('40.000 ms Mean / 40.000 ms P99',
                              next(line for line in diagram.splitlines() if 'H11[' in line))
                self.assertNotIn('H12 -. "'+('包含' if zh else 'includes')+'"',diagram)
                self.assertIn('晚标记' if zh else 'late marker',diagram)
                prose='\n'.join(resource_lines(stages,language,zh))
                self.assertIn('1→9→12→3→4→5',prose)
                self.assertIn('12 只计' if zh else 'request-wait portions',prose)
                resource_overview(output,language,stages)
                svg=output/f'overview.{language}.svg'
                ElementTree.parse(svg)
                self.assertNotIn('12 包含 10、11' if zh else '12 includes 10/11',svg.read_text())
                self.assertIn('晚标记尾部另列' if zh else 'late markers stay separate',svg.read_text())

    def test_relative_links_fail_closed_and_cold_interval_labels_keep_engine_semantics(self):
        with tempfile.TemporaryDirectory() as directory:
            root=Path(directory)
            (root/'README.md').write_text('[missing](not-generated.svg)')
            with self.assertRaises(ValueError):check_local_links(root)
            (root/'not-generated.svg').write_text('<svg/>')
            check_local_links(root)
        self.assertIn('完整8',cold_region_label('8.1','JRAFT',True))
        self.assertIn('对端处理入口',cold_region_label('8.1','HYPERRAFT',True))
        self.assertIn('不相加',cold_region_label('8.F1','HYPERRAFT',True))
        self.assertIn('UNKNOWN',cold_region_label('12.2','HYPERRAFT',True))

    def test_twelve_cold_rows_cannot_hide_duplicate_trials_or_probe_profile_mismatch(self):
        rows=[dict(profile=profile,engine=engine,trial=trial,diagnostic=profile=='diagnostic')
              for profile in ('probe-free','diagnostic') for engine in ('HYPERRAFT','JRAFT')
              for trial in (1,2,3)]
        for bad in [rows[1:]+[rows[1]],rows[:-1],
                    [dict(s,diagnostic=False) if s['profile']=='diagnostic' else s for s in rows]]:
            with self.assertRaises(ValueError):cold_lines(dict(samples=bad),True)

    def test_bilingual_report_emits_complete_current_contract_without_legacy_run_claims(self):
        # Synthetic rendering fixture only; population arithmetic is tested separately.
        dist = dict(count=6144, meanMs=1, p99Ms=2, p999Ms=3)
        stages = {v: {key: dict(dist) for key,_,_ in STAGES} for v in VARIANTS}
        for v in VARIANTS:
            stages[v]['e2e'] = dict(dist)
            stages[v]['commit_queue_io'] = dict(dist) if v != 'JRAFT' else None
        for key in ('commit_queue','commit_io'):
            stages['JRAFT'][key] = None
        fixed = {kind: {v: dict(requests=12288, latency=dict(dist), tps=100,
            cpuMsPerRequest=1, allocatedKiBPerRequest=2, gcCount=0, gcMillis=0)
            for v in VARIANTS} for kind in KINDS[:2]}
        children = {v: {} for v in VARIANTS}
        summary = dict(status='COMPLETE', workflow=dict(runId='SYNTHETIC_NOT_MEASURED'),
            sources={k: dict(commit='0'*40) for k in ('before','s1','s2','s3','s4','r5')},
            samples=[dict(kind=kind,variant=v,repetition=t,tps=100,issueLatency=dict(dist))
                     for kind in KINDS for v in VARIANTS for t in (1,2,3)])
        paths = {v: dict(coverage=dict(totalRequests=6144, unknownFirstAckAttemptRequests=[]))
                 for v in VARIANTS}
        deep = {v: dict(count=6144,sentBeforeDurable=0,postDurable=dict(dist),parts={}) for v in VARIANTS}
        atomic = dict(regions=[dict(id='1.1',begin=0,end=100,durationNanos=100,selfByMethod={'observed':100})],
            admissionBoundaries=dict(schemaVersion=2,correctedSpans={'driverToRuntime':dict(dist)},
                                     drainMarkerLag=dict(dist)))
        cold = dict(status='COMPLETE',source=summary['sources']['r5'],workflow=summary['workflow'],samples=[dict(profile=profile, engine=engine, trial=trial,
                                 diagnostic=profile=='diagnostic', e2eNanos=1_000_000,atomic=atomic)
                             for profile in ('probe-free','diagnostic')
                             for engine in ('HYPERRAFT','JRAFT') for trial in (1,2,3)])
        with tempfile.TemporaryDirectory() as directory:
            root = Path(directory)
            (root/'manifest.json').write_text('{}\n')
            (root/'receipt.json').write_text(json.dumps(dict(status='COMPLETE',sources=summary['sources'],workflow=summary['workflow'])))
            summary['structuralQualification']=validation_stamp(root)
            for filename, value in [('summary.json', summary), ('single-summary.json', cold),
                                    ('pipeline-paths.json',paths), ('pipeline-deep-summary.json',deep)]:
                (root/filename).write_text(json.dumps(value))
            with patch('normal_structural_review.populations', return_value=(stages,fixed,children)):
                report(root,root/'single-summary.json',root/'report')
                # A stale successful summary cannot qualify a changed manifest.
                (root/'manifest.json').write_text('{"changed":true}\n')
                with self.assertRaises(ValueError):
                    report(root,root/'single-summary.json',root/'stale-report')
            for language in ('zh-CN','en'):
                document = (root/'report'/f'README.{language}.md').read_text()
                ElementTree.parse(root/'report'/f'overview.{language}.svg')
                self.assertTrue((root/'report'/f'flow.{language}.mmd').exists())
                self.assertEqual(12, sum(f'### {i}. ' in document for i in range(1,13)))
                self.assertIn('H_S4', document)
                self.assertIn('CPU ms/request', document)
                self.assertIn('1.3v2', document)
                self.assertIn('9A', document)
                self.assertIn('8.3.1',document)
                self.assertNotIn('27 sustained', document)
                self.assertNotIn('last Actions step failed', document)
                self.assertNotIn('没有单项消融', document)
                self.assertNotIn(f'](flow.{language}.svg)',document)
            for filename in ('evidence.md','pipeline-paths.json','pipeline-deep-summary.json',
                             'single-summary.json','measurement-receipt.json','report-inputs.json'):
                self.assertTrue((root/'report'/filename).is_file(),filename)


if __name__ == '__main__':
    unittest.main()
