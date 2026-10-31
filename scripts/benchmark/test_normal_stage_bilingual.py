import copy
from pathlib import Path
import re
import tempfile
import unittest
import xml.etree.ElementTree as ET
from normal_stage_analysis import correlate
from normal_stage_bilingual import publish
from normal_stage_locale import translate_text
from normal_stage_report import pooled
from test_normal_stages import events


def fixture():
    cases = []
    for order, engine in enumerate(('HYPERRAFT', 'JRAFT', 'JRAFT', 'HYPERRAFT'), 1):
        stages, requests = correlate(events(engine), engine, 1)
        cases.append(dict(order=order, engine=engine, stages=stages, requests=requests,
            result=dict(successful=1, requestsPerSecond=1),
            environment=dict(measurementVersion='normal-account-stages-v2',
                recordingProfile='explicit-stage-events-no-async-sampling')))
    return dict(status='COMPLETE', problems=[], cases=cases, source=dict(commit='fixture'),
                pooled=pooled(cases))


class BilingualReportTest(unittest.TestCase):
    def test_locales_preserve_numbers_geometry_and_existing_output(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp) / 'report'
            publish(fixture(), root, 1, 'evidence.json', 'old.md')
            for name in ('resource-flow', 'stage-comparison'):
                en, zh = [ET.parse(root / f'{name}.{lang}.svg').getroot()
                          for lang in ('en', 'zh-CN')]
                self.assertEqual([(e.tag, e.attrib) for e in en.iter()],
                                 [(e.tag, e.attrib) for e in zh.iter()])
                texts = [' '.join(e.text or '' for e in tree.iter()
                                 if e.tag.endswith('}text')) for tree in (en, zh)]
                self.assertEqual(re.findall(r'\d+\.\d{3}', texts[0]),
                                 re.findall(r'\d+\.\d{3}', texts[1]))
                self.assertIn('平均', texts[1])
                self.assertNotIn('mean ', texts[1])
            reports = [(root / f'report.{lang}.md').read_text() for lang in ('en', 'zh-CN')]
            self.assertEqual(re.findall(r'\d+\.\d{3}', reports[0]),
                             re.findall(r'\d+\.\d{3}', reports[1]))
            before = {p.name: p.read_bytes() for p in root.iterdir()}
            with self.assertRaises(FileExistsError):
                publish(fixture(), root, 1, 'evidence.json', 'old.md')
            self.assertEqual(before, {p.name: p.read_bytes() for p in root.iterdir()})

    def test_untranslated_labels_and_old_or_incomplete_evidence_fail_closed(self):
        with self.assertRaises(ValueError):
            translate_text('new untranslated label')
        for kind in ('old', 'incomplete', 'problems'):
            summary = copy.deepcopy(fixture())
            if kind == 'old':
                summary['cases'][0]['environment']['measurementVersion'] = 'normal-account-stages-v1'
            elif kind == 'incomplete':
                summary['status'] = 'INCOMPLETE'
            else:
                summary['problems'] = ['signal interference']
            with tempfile.TemporaryDirectory() as temp:
                root = Path(temp) / 'report'
                with self.assertRaises(ValueError):
                    publish(summary, root, 1, 'evidence.json', 'old.md')
                self.assertFalse(root.exists())
