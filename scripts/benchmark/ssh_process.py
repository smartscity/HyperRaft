"""SSH transport for the same owned-process protocol; host keys are always checked."""
from __future__ import annotations

import base64
import hashlib
import json
import os
import select
import shlex
import shutil
import signal
import subprocess
import time
from pathlib import Path

from deployment import BOOTSTRAP, extract
from plan import write_json


def ssh_command(host, command):
    return ["ssh", "-T", "-o", "BatchMode=yes", "-o", "StrictHostKeyChecking=yes",
            "-o", "ForwardAgent=no", "-o", "ClearAllForwardings=yes",
            "-o", "ConnectTimeout=10", "-o", "ServerAliveInterval=10",
            "-o", "ServerAliveCountMax=3", "--", host["ssh"], shlex.join(command)]


class SshProcess:
    """A live SSH worker owns the remote child; local code never guesses remote PIDs."""

    def __init__(self, root, host, deployment, bundle, provenance, case=None):
        self.root, self.host = Path(root), host
        self.root.mkdir(mode=0o700, parents=True, exist_ok=False)
        self.deployment, self.bundle, self.provenance, self.case = deployment, bundle, provenance, case
        self.remote_root = Path(host["root"]) / (deployment["runId"] + "-" + self.root.name)
        self.session = None
        self.log = None
        self.cleanup = None
        self.buffer = b""

    def start(self):
        data, sha = self.bundle
        self.log = (self.root / "ssh.log").open("w")
        subprocess.run(ssh_command(self.host, ["python3", "-c", BOOTSTRAP, str(self.remote_root), sha]),
                       input=data, stdout=self.log, stderr=subprocess.STDOUT, timeout=120, check=True)
        self.session = subprocess.Popen(ssh_command(self.host, ["python3", "-u",
                        str(self.remote_root / "scripts/benchmark/host_worker.py")]),
                        stdin=subprocess.PIPE, stdout=subprocess.PIPE, stderr=self.log, start_new_session=True)
        self.request("start", deployment=self.deployment, host=self.host, bundleSha256=sha,
                     build=self.provenance["build"], source=self.provenance["source"], case=self.case)

    def request(self, operation, response_timeout=60, **values):
        if self.session is None or self.session.poll() is not None:
            raise OSError("SSH worker is not connected")
        data = json.dumps(dict(operation=operation, **values), separators=(",", ":")).encode() + b"\n"
        if len(data) > 1_048_576:
            raise ValueError("control request exceeds byte budget")
        self.session.stdin.write(data)
        self.session.stdin.flush()
        deadline = time.monotonic() + response_timeout
        while b"\n" not in self.buffer:
            remaining = deadline - time.monotonic()
            if remaining <= 0 or not select.select([self.session.stdout], [], [], remaining)[0]:
                raise TimeoutError("SSH control response timed out")
            chunk = os.read(self.session.stdout.fileno(), 65536)
            if not chunk:
                raise OSError("SSH worker disconnected")
            self.buffer += chunk
            if len(self.buffer) > 65 * 1024 * 1024:
                raise ValueError("SSH response exceeds byte budget")
        line, self.buffer = self.buffer.split(b"\n", 1)
        response = json.loads(line)
        if response.get("ok") is not True:
            raise ValueError("remote worker: " + str(response.get("error")))
        return response.get("result")

    def poll(self):
        return self.request("poll", response_timeout=5)

    def ready(self):
        return self.request("ready", response_timeout=10)

    def close(self):
        if self.cleanup is None:
            try:
                self.cleanup = self.request("close")
            except (OSError, ValueError, TimeoutError) as failure:
                self.cleanup = {"processReaped": False, "error": str(failure),
                                "remoteState": "UNKNOWN", "recoveryDirectory": str(self.remote_root)}
                self.disconnect()
        return self.cleanup

    def collect(self, destination):
        destination.mkdir(parents=True, exist_ok=False)
        try:
            result = self.request("collect")
            data = base64.b64decode(result["archive"], validate=True)
            if hashlib.sha256(data).hexdigest() != result["sha256"]:
                raise ValueError("collected archive digest mismatch")
            extract(data, destination)
        finally:
            if self.log:
                self.log.flush()
            if (self.root / "ssh.log").exists():
                shutil.copy2(self.root / "ssh.log", destination / "ssh.log")
            write_json(destination / "cleanup.json", self.cleanup)

    def remove(self):
        try:
            removed = self.request("remove")
            self.session.wait(timeout=10)
            if not removed or self.session.returncode != 0:
                raise ValueError("remote cleanup did not finish")
            shutil.rmtree(self.root)
            return True
        finally:
            self.disconnect()

    def disconnect(self):
        if self.session is not None:
            if not self.session.stdin.closed:
                self.session.stdin.close()
            try:
                self.session.wait(timeout=40)
            except subprocess.TimeoutExpired:
                os.killpg(self.session.pid, signal.SIGTERM)
                try:
                    self.session.wait(timeout=5)
                except subprocess.TimeoutExpired:
                    os.killpg(self.session.pid, signal.SIGKILL)
                    self.session.wait(timeout=5)
            self.session.stdout.close()
        if self.log:
            self.log.close()
