from pathlib import Path
import hashlib
import json
import tempfile
import unittest
from unittest.mock import patch
import xml.etree.ElementTree as ElementTree

import normal_write_performance_stages_report as report
import normal_structural_review as shared


def metric(mean,tail=None):return dict(meanMs=mean,p99Ms=mean if tail is None else tail,p999Ms=mean*2)
def populations(h=5,j=10,h99=20,j99=20):
    return {kind:{v:dict(latency=metric(j if v=='JRAFT' else h,j99 if v=='JRAFT' else h99),
        requests=12288,tps=100,cpuMsPerRequest=None,allocatedKiBPerRequest=4,gcCount=0,gcMillis=0)
        for v in report.VARIANTS} for kind in shared.KINDS[:2]}


class WritePerformanceReportTest(unittest.TestCase):
    def test_two_times_requires_both_metrics_in_each_separate_workload(self):
        fixed=populations()
        self.assertEqual('PASS',report.acceptance(fixed)['status'])
        fixed['fixed-history']['H_AFTER']['latency']['p99Ms']=20.001
        outcome=report.acceptance(fixed)
        self.assertEqual('NOT_MET',outcome['status'])
        self.assertEqual('PASS',outcome['populations']['fixed-default']['status'])
        self.assertEqual('NOT_MET',report.acceptance(populations(h=5.001))['status'])

    def test_sbe_acceptance_uses_only_sbe_denominators_and_primary_stays_separate(self):
        primary=populations(h=12,j=10,h99=30,j99=20)
        codec={kind:{'H_SBE':dict(latency=metric(2,8)), 'J_SBE':dict(latency=metric(6,9))}
               for kind in shared.KINDS[:2]}
        self.assertEqual('NOT_MET',report.acceptance(primary)['status'])
        self.assertEqual('NOT_MET',report.parity(primary)['status'])
        result=report.codec_acceptance(codec)
        self.assertEqual('PASS',result['parity']['status'])
        self.assertEqual('PASS',result['twoTimes']['status'])
        codec['fixed-history']['H_SBE']['latency']['p99Ms']=10
        self.assertEqual('NOT_MET',report.codec_acceptance(codec)['twoTimes']['status'])

    def test_rejected_primary_never_publishes_an_apparently_valid_report(self):
        with tempfile.TemporaryDirectory() as temporary:
            root=Path(temporary)
            with patch.object(report.experiment,'require_steady_terminal',side_effect=ValueError('pin drift')):
                with self.assertRaisesRegex(ValueError,'pin drift'):
                    report.report(root/'measurement',root/'cold-summary.json',root/'report')
            self.assertFalse((root/'report').exists())

    def test_staged_input_bundle_preserves_original_bytes_and_binds_every_new_sidecar(self):
        with tempfile.TemporaryDirectory() as temporary:
            root=Path(temporary);measurement=root/'measurement';analysis=root/'analysis';output=root/'report'
            measurement.mkdir();analysis.mkdir();output.mkdir()
            (output/'report-inputs.json').write_text(json.dumps(dict(status='PASS',files={'old-input':'e'*64})))
            (output/'evidence.md').write_text('# Evidence\n')
            sources=[(analysis/name,name) for name in report.experiment.ANALYSIS_FILES]
            sources += [(root/'repository/docs/benchmark/analysis/2026-11-14-write-performance-five/publication/fairness'/('README.'+language+'.md'),'fairness-correction.'+language+'.md') for language in ('zh-CN','en')]
            sources += [(root/'codec'/name,'codec-'+name) for name in ('receipt.json','manifest.json','summary.json')]
            sources += [(root/'provenance/test-runtime-configuration.json','test-runtime-configuration.json'),
                        (root/'provenance/effective-window-test.init.gradle','effective-window-test.init.gradle'),
                        (root/'provenance/atomic-retirement-fixture/qualification.json','atomic-retirement-fixture.json'),
                        (root/'provenance/checkpoint-qualification.json','checkpoint-source.json'),
                        (root/'provenance/normal-publication-fixtures/publication.json','native-publication.json'),
                        (root/'provenance/archive-preflight.json','archive-preflight.json')]
            sources += [(root/'provenance/checkpoint-fixtures'/name,'checkpoint-'+name)
                        for name in ('qualification.json','manifest.json')]
            sources += [(root/'provenance/native-window-qualification'/name,
                         name if name == 'jraft-source-review.json' else 'window-'+name)
                        for name in ('hyperraft.json','jraft.json','jraft-source-review.json','binding.json')]
            for i,(source,name) in enumerate(sources):
                source.parent.mkdir(parents=True,exist_ok=True)
                source.write_bytes(f'{{ "byteOrder": {i} }}\r\n'.encode())
            with patch.object(report.experiment,'REPOSITORY',root/'repository'):
                report.bind_extra_inputs(measurement,analysis,output)
            manifest=json.loads((output/'report-inputs.json').read_text())
            self.assertEqual('e'*64,manifest['files']['old-input'])
            for source,name in sources:
                self.assertEqual(source.read_bytes(),(output/name).read_bytes())
                self.assertEqual(hashlib.sha256(source.read_bytes()).hexdigest(),manifest['files'][name])

    def test_all_twelve_positions_keep_gaps_unknown_and_absent_jraft_persistence(self):
        stages={v:{key:metric(10 if v!='JRAFT' else 1) for key,*_ in shared.STAGES} for v in report.VARIANTS}
        for key in ('commit_queue','commit_io'):stages['JRAFT'][key]=None
        for zh in (True,False):
            text='\n'.join(report.position_lines(dict(sources={'r5':dict(commit='a'*40)}),stages,zh))
            for n in range(1,13):self.assertIn(f'### {n}. ',text)
            for token in ('N/A','UNKNOWN','900.00%','NOT RUN'):self.assertIn(token,text)
            self.assertNotIn('S3→S4',text)
        with tempfile.TemporaryDirectory() as temporary:
            for lang in ('zh-CN','en'):
                shared.resource_overview(Path(temporary),lang,stages)
                path=Path(temporary)/f'overview.{lang}.svg'
                ElementTree.parse(path)
                self.assertIn('12',path.read_text())

    def test_overview_failed_goal_retains_all_checkpoints_and_memory_limits(self):
        fixed=populations(h=12,j=10,h99=25,j99=20)
        for zh in (True,False):
            text='\n'.join(report.overview({},fixed,report.acceptance(fixed),zh))
            for token in (*report.VARIANTS,'NOT_MET','1.200×','5.000 ms','UNKNOWN','72'):
                self.assertIn(token,text)
            self.assertIn('LEGACY',text)
            self.assertIn('SBE',text)
            self.assertIn('benchmark.observe=false',text)
            self.assertIn('observe=true',text)

    def test_shared_owner_labels_do_not_call_unobserved_time_idle(self):
        for zh in (True,False):
            label=report.partition_label('OUTSIDE_OWNER_QUEUED',zh)
            self.assertIn('未观察' if zh else 'unobserved',label)
            self.assertNotIn('idle',label)
            for key in ('NETWORK_INPUT','NETWORK_OUTPUT','READY_SCHEDULE'):
                self.assertNotIn(key,report.partition_label(key,zh))
                self.assertNotIn(key,report.partition_label('PREVIOUS_ACK_INBOX_WAIT_'+key,zh))
            for key in ('MULTIPLE_EARLIER_FLIGHTS','UNKNOWN_CUMULATIVE_ACK','UNKNOWN_PARTIAL_ACK_RESET',
                        'UNKNOWN_REWOUND','UNKNOWN_EPOCH_RESET','UNKNOWN_UNOBSERVED_WINDOW_RESET',
                        'UNKNOWN_UNOBSERVED_RETIREMENT','UNKNOWN_REUSED_LOG_RANGE'):
                self.assertNotIn(key,report.partition_label(key,zh))
                self.assertIn('UNKNOWN',report.partition_label(key,zh))

    def test_sbe_is_separate_and_does_not_claim_primary_stage_or_two_times_acceptance(self):
        codec={kind:{v:populations()[kind]['H_AFTER'] for v in ('H_SBE','J_SBE')} for kind in shared.KINDS[:2]}
        for zh in (True,False):
            text='\n'.join(report.codec_lines(populations(),codec,dict(schemaSha256='c'*64),zh))
            for token in ('32B','29B','NOT RUN','H LEGACY','H SBE','J LEGACY','J SBE','c'*64):self.assertIn(token,text)
            self.assertIn('先后' if zh else 'ordered blocks',text)

    def test_each_increment_table_names_both_d_changes_and_preserves_regression(self):
        fixed=populations()
        summary=dict(samples=[dict(kind=kind,variant=v,repetition=n,issueLatency=metric(i+1,2*i+2))
            for kind in shared.KINDS[:2] for i,v in enumerate(report.VARIANTS) for n in (1,2,3)])
        increments=[shared.trial_increment_summary(summary,a,b,kind)
            for a,b in zip(report.VARIANTS[:6],report.VARIANTS[1:7]) for kind in shared.KINDS[:2]]
        self.assertEqual(12,len(increments))
        for zh in (True,False):
            text='\n'.join(report.increments_lines(increments,fixed,zh))
            self.assertIn('D1',text);self.assertIn('D2',text)
            self.assertEqual(6,text.count('### '))
            self.assertIn('+1.000',text);self.assertIn('+2.000',text)
            self.assertIn('UNKNOWN',text)


if __name__=='__main__':unittest.main()
