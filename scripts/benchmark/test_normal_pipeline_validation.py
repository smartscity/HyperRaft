import json
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
from normal_pipeline_validation import BASELINE, EXPERIMENT, roots, validate
from normal_five_changes import schedule
from normal_pipeline_review import complete_path_mean


class PipelineValidationTest(unittest.TestCase):
    def test_partial_ack_population_is_not_reported_as_full_population(self):
        paths={'H_AFTER':{'coverage':{'totalRequests':4},
            'phase8.followerQueue':{'count':3,'meanMs':1}}}
        self.assertIsNone(complete_path_mean(paths,'H_AFTER','phase8.followerQueue'))
        paths['H_AFTER']['phase8.followerQueue']['count']=4
        self.assertEqual(1,complete_path_mean(paths,'H_AFTER','phase8.followerQueue'))

    def test_each_variant_occupies_each_execution_position(self):
        plan = schedule(EXPERIMENT)
        for kind in EXPERIMENT.kinds:
            for variant, *_ in EXPERIMENT.variants:
                self.assertEqual({1, 2, 3}, {s['position'] for s in plan
                    if s['kind'] == kind and s['variant'] == variant})

    def test_rejects_wrong_production_baseline_before_building_cases(self):
        with patch('normal_pipeline_validation.source_snapshot', return_value={'commit': 'wrong'}):
            with self.assertRaisesRegex(ValueError, 'pinned'):
                roots(Path('/tmp/baseline'))

    def test_rejects_budget_exhaustion_even_if_children_were_successful(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            (root / 'receipt.json').write_text(json.dumps({'wallSeconds': EXPERIMENT.budget_seconds + 1}))
            with self.assertRaisesRegex(ValueError, 'budget'):
                validate(root, root / 'report')

    def test_rejects_unaligned_effective_jraft_sync(self):
        with tempfile.TemporaryDirectory() as temporary:
            root = Path(temporary)
            (root / 'receipt.json').write_text(json.dumps({'wallSeconds': 1}))
            case = root / 'case'
            case.mkdir()
            (case / 'account.json').write_text(json.dumps({'nativeSettings': {'sync': False}}))
            summary = dict(sources={'before': {'commit': BASELINE}}, samples=[
                dict(kind='diagnostic', engine='JRAFT', folder='case')])
            with patch('normal_pipeline_validation.reduce_output', return_value=summary):
                with self.assertRaisesRegex(ValueError, 'native configuration'):
                    validate(root, root / 'report')
