import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import normal_write_test_configuration as configuration
import evidence_log_archive as archive


class ExplicitTestConfigurationTest(unittest.TestCase):
    def test_only_two_native_tasks_get_the_three_explicit_properties_and_actual_command_is_bound(self):
        with tempfile.TemporaryDirectory() as temporary:
            root=Path(temporary)
            with patch.object(configuration.subprocess,'run',return_value=subprocess.CompletedProcess([],0)) as run:
                proof=configuration.run(root,root/'provenance')
                run.assert_called_once_with(proof['command'],cwd=root,check=False)
            self.assertEqual(proof,configuration.require(root/'provenance'))
            self.assertEqual(3,configuration.INIT.count('systemProperty('))
            self.assertEqual([':hyperraft-benchmark:normalStageTest',':hyperraft-benchmark:singleWriteTest'],proof['tasks'])
            self.assertFalse(proof['productionBuildFilesChanged'])
            with self.assertRaisesRegex(ValueError,'overwrite'):
                configuration.run(root,root/'provenance')
            (root/'provenance'/configuration.INIT_NAME).write_text(configuration.INIT+'// changed\n')
            with self.assertRaisesRegex(ValueError,'frozen configuration'):
                configuration.require(root/'provenance')

    def test_failed_correctness_command_never_becomes_a_measurement_prerequisite(self):
        with tempfile.TemporaryDirectory() as temporary:
            root=Path(temporary)
            with patch.object(configuration.subprocess,'run',return_value=subprocess.CompletedProcess([],1)):
                with self.assertRaisesRegex(ValueError,'correctness build failed'):
                    configuration.run(root,root/'proof')
            proof=json.loads((root/'proof'/configuration.RECEIPT_NAME).read_text())
            self.assertEqual(('FAIL',1),(proof['status'],proof['exitCode']))
            with self.assertRaisesRegex(ValueError,'actual build result'):
                configuration.require(root/'proof')

    def test_extra_build_flags_or_tasks_and_unbounded_archive_paths_are_rejected(self):
        with tempfile.TemporaryDirectory() as temporary:
            root=Path(temporary)
            with patch.object(configuration.subprocess,'run',return_value=subprocess.CompletedProcess([],0)):
                configuration.run(root,root/'proof')
            path=root/'proof'/configuration.RECEIPT_NAME;proof=json.loads(path.read_text())
            proof['command'].append('-x');path.write_text(json.dumps(proof))
            with self.assertRaisesRegex(ValueError,'build command'):configuration.require(root/'proof')
        for name in (configuration.INIT_NAME,configuration.RECEIPT_NAME):
            self.assertTrue(archive.allowed('provenance/'+name,archive.WRITE_PERFORMANCE))
            self.assertTrue(archive.allowed('provenance/'+name,archive.GATE_FAILURE))
            self.assertFalse(archive.allowed('provenance/'+name,archive.MEASURED))
        self.assertFalse(archive.allowed('provenance/arbitrary.init.gradle',archive.WRITE_PERFORMANCE))


if __name__=='__main__':unittest.main()
