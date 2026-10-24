"""Synthetic policy fixtures and real child-lifecycle tests, not performance data."""
from __future__ import annotations

import copy
import io
import json
import subprocess
import sys
import tarfile
import tempfile
import unittest
from pathlib import Path

from deployment import BOOTSTRAP, extract, inventory
from distributed import deployment_for, wait_until
from plan import write_json
from process_evidence import validate_process_evidence
from process_lifecycle import LocalProcess
from reporting import environment_differences
from ssh_process import ssh_command


def fixture_inventory():
    def host(index):
        return {"ssh": f"lab-{index}", "host": f"10.20.0.{index}", "root": "/srv/benchmark",
                "javaHome": "/opt/jdk-21", "cpuSet": [0, 1], "hardwareId": f"machine-{index}",
                "environmentId": "lab-v1", "storageId": f"disk-{index}"}
    return {"schemaVersion": 1, "client": host(1) | {"replyPort": 31000},
            "servers": [host(i) | {"port": 30000, "controlPort": 32000} for i in (2, 3, 4)]}


def fixture_evidence(root):
    """Small invented counters exercise validation only; never emitted as Smoke evidence."""
    case = {"properties": {"nodes": 3, "groups": 1}}
    result = {"groupSuccesses": {"group-1": 4}}
    deployment = {"runId": "a" * 32}
    snapshots = []
    for index in range(1, 4):
        node = f"node-{index}"
        deployment |= {f"node.{index}.host": "127.0.0.1", f"node.{index}.port": 20000 + index}
        directory = root / f"processes/server-{index}"
        directory.mkdir(parents=True)
        identity = {"runId": deployment["runId"], "pid": index}
        write_json(directory / "launch.json", identity)
        write_json(directory / "stopped.json", identity)
        write_json(directory / "readiness.json", identity | {"unauthenticatedStatus": 403, "authenticatedStatus": 200})
        write_json(directory / "ready.json", identity | {"node": node, "udpEndpoint": {"host": "127.0.0.1", "port": 20000 + index}})
        write_json(directory / "metadata.json", {"processId": index, "resourceMetricsScope": "server-jvm"})
        write_json(directory / "final-replicas.json", [{"node": {"value": node}, "group": {"value": "group-1"},
                   "counter": 6, "running": True, "failure": None}])
        snapshots.append({"runId": deployment["runId"], "pid": str(index), "node": node, "group-1.counter": "2",
                          "group-1.role": "LEADER" if index == 1 else "FOLLOWER", "group-1.term": "1",
                          "group-1.electionRound": "1", "group-1.running": "true", "group-1.failure": "",
                          "process.monotonicNanos": "1000000000", "process.cpuNanos": "100", "process.gcCount": "0",
                          "process.gcMillis": "0", "process.allocatedBytes": "100", "process.heapBytes": "1024",
                          "process.threads": "2", "process.openFiles": "10"})
    write_json(root / "deployment.json", deployment)
    client = root / "processes/client"
    client.mkdir(parents=True)
    write_json(client / "launch.json", {"runId": deployment["runId"], "pid": 4})
    for directory in (root / "processes").iterdir():
        write_json(directory / "cleanup.json", {"exitCode": 0, "forced": False, "processReaped": True, "dataRemoved": True})
    phases = [{"phase": name, "servers": copy.deepcopy(snapshots)}
              for name in ("verified", "before-measure", "after-measure", "verified")]
    for phase in phases[2:]:
        for sample in phase["servers"]:
            sample.update({"group-1.counter": "6", "process.monotonicNanos": "2000000000", "process.cpuNanos": "200"})
    journal = client / "report/run/observations.jsonl"
    journal.parent.mkdir(parents=True)
    journal.write_text("".join(json.dumps(phase) + "\n" for phase in phases))
    return case, result, journal


class ProcessPlatformTest(unittest.TestCase):
    def test_inventory_rejects_overlapping_cpu_and_malformed_hosts(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "inventory.json"
            value = fixture_inventory()
            write_json(path, value)
            self.assertEqual(3, len(inventory(path)["servers"]))
            value["servers"][0]["hardwareId"] = value["client"]["hardwareId"]
            write_json(path, value)
            with self.assertRaisesRegex(ValueError, "disjoint"):
                inventory(path)
            value = fixture_inventory()
            value["client"]["ssh"] = "-oProxyCommand=evil"
            write_json(path, value)
            with self.assertRaises(ValueError):
                inventory(path)

    def test_inventory_rejects_durability_override_and_excess_servers(self):
        with tempfile.TemporaryDirectory() as temp:
            path = Path(temp) / "inventory.json"
            value = fixture_inventory()
            value["client"]["disableForce"] = True
            write_json(path, value)
            with self.assertRaises(ValueError):
                inventory(path)
        case = {"properties": {"nodes": 5, "groups": 1, "stripes": 2}, "timeoutSeconds": 100}
        with self.assertRaisesRegex(ValueError, "fewer servers"):
            deployment_for(case, "a" * 32, fixture_inventory())

    def test_ssh_quotes_paths_and_never_bypasses_host_keys(self):
        command = ssh_command({"ssh": "lab"}, ["python3", "-c", "print('safe')", "/srv/a b/$(touch bad)"])
        self.assertIn("StrictHostKeyChecking=yes", command)
        self.assertIn("ForwardAgent=no", command)
        self.assertEqual(["python3", "-c", "print('safe')", "/srv/a b/$(touch bad)"], __import__("shlex").split(command[-1]))

    def test_archive_rejects_traversal_and_links_before_writing(self):
        for name, kind in (("../escape", tarfile.REGTYPE), ("link", tarfile.SYMTYPE)):
            data = io.BytesIO()
            with tarfile.open(fileobj=data, mode="w:gz") as archive:
                item = tarfile.TarInfo(name)
                item.type, item.linkname = kind, "/tmp/escape"
                archive.addfile(item)
            with tempfile.TemporaryDirectory() as temp:
                with self.assertRaises(ValueError):
                    extract(data.getvalue(), Path(temp))
                self.assertEqual([], list(Path(temp).iterdir()))

    def test_remote_bootstrap_checks_digest_and_preserves_existing_directory(self):
        data = io.BytesIO()
        with tarfile.open(fileobj=data, mode="w:gz") as archive:
            item = tarfile.TarInfo("distribution/bin/hyperraft-benchmark")
            item.size = 4
            archive.addfile(item, io.BytesIO(b"test"))
        raw = data.getvalue()
        digest = __import__("hashlib").sha256(raw).hexdigest()
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp).resolve() / "owned"
            command = [sys.executable, "-c", BOOTSTRAP, str(root)]
            bad = subprocess.run(command + ["0" * 64], input=raw, capture_output=True, timeout=5)
            self.assertNotEqual(0, bad.returncode)
            self.assertFalse(root.exists())
            good = subprocess.run(command + [digest], input=raw, capture_output=True, timeout=5)
            self.assertEqual(0, good.returncode, good.stderr)
            self.assertEqual(digest, json.loads((root / "benchmark-owner.json").read_text())["bundleSha256"])
            marker = root / "keep"
            marker.write_text("preserve")
            duplicate = subprocess.run(command + [digest], input=raw, capture_output=True, timeout=5)
            self.assertNotEqual(0, duplicate.returncode)
            self.assertEqual("preserve", marker.read_text())

    def test_independent_reconciliation_rejects_count_and_pid_tampering(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            case, result, _ = fixture_evidence(root)
            self.assertEqual(3, len(validate_process_evidence(root, case, result)["servers"]))
            with self.assertRaisesRegex(ValueError, "counter reconciliation"):
                validate_process_evidence(root, case, {"groupSuccesses": {"group-1": 5}})
            write_json(root / "processes/client/launch.json", {"runId": "a" * 32, "pid": 1})
            with self.assertRaisesRegex(ValueError, "process identity"):
                validate_process_evidence(root, case, result)

    def test_incomplete_checkpoint_or_cleanup_never_passes(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            case, result, journal = fixture_evidence(root)
            write_json(root / "processes/client/cleanup.json", {"processReaped": False})
            with self.assertRaisesRegex(ValueError, "cleanup"):
                validate_process_evidence(root, case, result)
            journal.write_text("\n".join(journal.read_text().splitlines()[:-1]) + "\n")
            with self.assertRaisesRegex(ValueError, "checkpoints"):
                validate_process_evidence(root, case, result)

    def test_unknown_isolation_and_scope_difference_prevent_comparison(self):
        value = {"topology": "independent-process-aeron-udp", "isolation": "UNKNOWN",
                 "resourceMetricsScope": "client-jvm", "observationPolicy": "v1"}
        self.assertIn("isolation", environment_differences(value, value))
        self.assertIn("resourceMetricsScope", environment_differences(value, value | {"resourceMetricsScope": "all-jvms"}))

    def test_timeout_reaps_exact_owned_child_and_preserves_unrelated_files(self):
        with tempfile.TemporaryDirectory() as temp:
            root = Path(temp)
            unrelated = root / "unrelated"
            unrelated.write_text("keep")
            process = LocalProcess(root / "owned", Path(sys.executable), {"runId": "test"}, {"test": True})
            process.process = subprocess.Popen([sys.executable, "-c", "import time; time.sleep(60)"], start_new_session=True)
            state = process.close()
            self.assertTrue(state["forced"])
            self.assertTrue(state["processReaped"])
            self.assertTrue(process.remove())
            self.assertEqual("keep", unrelated.read_text())

    def test_dead_server_fails_before_measurement(self):
        class DeadServer:
            def poll(self):
                return 3
        with self.assertRaisesRegex(ValueError, "server exited"):
            wait_until(lambda: True, [DeadServer()], __import__("time").monotonic() + 1, "readiness")


if __name__ == "__main__":
    unittest.main()
