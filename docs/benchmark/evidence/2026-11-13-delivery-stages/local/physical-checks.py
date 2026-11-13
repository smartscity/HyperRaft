import copy
import importlib.util
import json
from pathlib import Path
import tempfile
import sys

script = Path(__file__).resolve().parents[5] / 'scripts/benchmark/normal_delivery_physical.py'
spec = importlib.util.spec_from_file_location('physical', script)
m = importlib.util.module_from_spec(spec)
spec.loader.exec_module(m)
root = Path(sys.argv[1])
source = next(root.glob('fixed-default-*-H_AFTER/*/matrix.json'))
original = json.loads(source.read_text())


def omit(value, metric, operation=None):
    return '\n'.join(line for line in value.splitlines()
                     if not (line.startswith(metric + '{')
                             and (operation is None or 'operation="' + operation + '"' in line))) + '\n'


def increase(value, metric, amount, operation=None):
    result = []
    changed = 0
    for line in value.splitlines():
        if line.startswith(metric + '{') and (operation is None or 'operation="' + operation + '"' in line):
            key, number = line.rsplit(' ', 1)
            line = key + ' ' + str(float(number) + amount)
            changed += 1
        result.append(line)
    assert changed == 1
    return '\n'.join(result) + '\n'


def extract_case(value):
    with tempfile.TemporaryDirectory(prefix='hyperraft-physical-missing-') as temporary:
        output = Path(temporary) / source.parent.parent.name / source.parent.name
        output.mkdir(parents=True)
        (output / 'matrix.json').write_text(json.dumps(value))
        return m.extract(Path(temporary))

checks = []
for name, operation, metric_key, note in [
        ('hyperraft_storage_force_by_target_total', 'DATA', 'dataForces', 'force-count'),
        ('hyperraft_storage_force_total', None, 'allLogForces', 'force-count'),
        ('hyperraft_storage_append_batch_size_sum', None, 'appendBatchEntries', 'append-count'),
        ('hyperraft_storage_append_entries_total', None, 'appendEntries', 'append-count')]:
    value = copy.deepcopy(original)
    value['physicalAfter']['node-1'] = omit(value['physicalAfter']['node-1'], name, operation)
    result = extract_case(value)
    row = result['cases'][0]
    assert row['perNode']['node-1'][metric_key] is None
    assert row['threeNodes'][metric_key] is None
    assert any('UNKNOWN ' + note in text for text in row['qualificationNotes'])
    if metric_key == 'appendEntries':
        assert row['allMeasuredAppendsInScrapes'] is None
    checks.append('PASS missing ' + metric_key + ' retains UNKNOWN and closure qualification note')

for name, operation, expected in [
        ('hyperraft_storage_force_by_target_total', 'DATA', 'target-force aggregate'),
        ('hyperraft_storage_append_entries_total', None, 'append counter')]:
    value = copy.deepcopy(original)
    value['physicalAfter']['node-1'] = increase(value['physicalAfter']['node-1'], name, 1, operation)
    try:
        extract_case(value)
    except ValueError as failure:
        assert expected in str(failure), str(failure)
    else:
        raise AssertionError('known closure mismatch accepted')
    checks.append('PASS known mismatch fails: ' + expected)

before = m.parse('x_total{kind="one"} 2\nx_total{kind="two"} 3\n')
after = m.parse('x_total{kind="one"} 1\n')
try:
    m.metric_delta(before, after, 'x_total', {})
except ValueError as failure:
    assert 'counter decreased' in str(failure)
else:
    raise AssertionError('known regression hidden by another missing series')
checks.append('PASS known rollback fails even with another series absent')

actual = m.extract(root)
assert len(actual['cases']) == 24
extra = [r for r in actual['cases'] if r['engine'] != 'JRAFT' and r['allMeasuredAppendsInScrapes'] is not True]
assert len(extra) == 1 and extra[0]['variant'] == 'H_AFTER' and extra[0]['kind'] == 'fixed-default'
checks.append('PASS actual 24-case extraction; one extra follower entry remains disclosed, not silently normalized')
print('\n'.join(checks))
