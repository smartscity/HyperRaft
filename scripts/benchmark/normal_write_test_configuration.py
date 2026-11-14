"""Explicit test-only Gradle configuration for the effective-W2 experiment."""
import hashlib
import subprocess
from pathlib import Path

from plan import read_json, write_json

INIT_NAME = 'effective-window-test.init.gradle'
RECEIPT_NAME = 'test-runtime-configuration.json'
INIT = '''// Test-only effective-window qualification; production compilation is unchanged.
gradle.projectsEvaluated {
    def benchmark = gradle.rootProject.findProject(':hyperraft-benchmark')
    if (benchmark == null) {
        throw new GradleException('The effective-window gate requires includeBenchmark=true')
    }
    ['normalStageTest', 'singleWriteTest'].each { name ->
        benchmark.tasks.named(name, org.gradle.api.tasks.testing.Test).configure {
            systemProperty('benchmark.alignJraft', 'true')
            systemProperty('benchmark.replication.requests', '2')
            systemProperty('benchmark.replication.windowAlignment', 'EFFECTIVE_V1')
        }
    }
}
'''
GRADLE_ARGS = ('-PincludeBenchmark=true', 'clean', 'build', ':hyperraft-benchmark:normalStageTest',
               ':hyperraft-benchmark:singleWriteTest', ':hyperraft-benchmark:installDist',
               '--continue', '--no-daemon', '--console=plain')


def identity(path):
    return dict(schema=1, purpose='EXPLICIT_TEST_CONFIGURATION_ONLY',
                initSha256=hashlib.sha256(INIT.encode()).hexdigest(),
                tasks=[':hyperraft-benchmark:normalStageTest', ':hyperraft-benchmark:singleWriteTest'],
                properties={'benchmark.alignJraft':'true', 'benchmark.replication.requests':'2',
                            'benchmark.replication.windowAlignment':'EFFECTIVE_V1'},
                productionBuildFilesChanged=False,
                command=['./gradlew', '-I', str(path.resolve()), *GRADLE_ARGS])


def run(repository, output):
    output.mkdir(parents=True, exist_ok=True)
    script, receipt = output / INIT_NAME, output / RECEIPT_NAME
    if script.exists() or receipt.exists():
        raise ValueError('refuse to overwrite test configuration evidence')
    script.write_text(INIT)
    proof = dict(identity(script), status='RUNNING')
    write_json(receipt, proof)
    result = subprocess.run(proof['command'], cwd=repository, check=False)
    proof.update(status='PASS' if result.returncode == 0 else 'FAIL', exitCode=result.returncode)
    write_json(receipt, proof)
    if result.returncode != 0:
        raise ValueError('full correctness build failed; timed work is not qualified')
    return proof


def require(output):
    script, receipt = output / INIT_NAME, output / RECEIPT_NAME
    if script.is_symlink() or receipt.is_symlink() or script.read_bytes() != INIT.encode():
        raise ValueError('test init script is missing, linked or differs from the frozen configuration')
    proof = read_json(receipt)
    command = proof.get('command', [])
    if len(command) != len(GRADLE_ARGS) + 3 or Path(command[2]).name != INIT_NAME:
        raise ValueError('unqualified test build command')
    expected = identity(Path(command[2]))
    if any(proof.get(key) != value for key, value in expected.items()) or proof.get('status') != 'PASS' or proof.get('exitCode') != 0:
        raise ValueError('test configuration or actual build result mismatch')
    return proof
