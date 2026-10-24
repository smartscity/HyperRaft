"""Owned local JVM lifecycle; host transports implement the same small contract."""
from __future__ import annotations

import os
import shutil
import signal
import subprocess
import time
import urllib.error
import urllib.request
from contextlib import contextmanager
from pathlib import Path

from execution import ROOT, now
from plan import read_json, write_json

JAVA_OPTIONS = ("-Xms128m -Xmx512m -XX:ActiveProcessorCount=2 "
                "-Djdk.httpserver.maxConnections=16 -Dsun.net.httpserver.maxIdleConnections=4 "
                "-Dsun.net.httpserver.maxReqHeaders=16 -Dsun.net.httpserver.maxReqHeaderSize=8192 "
                "-Dsun.net.httpserver.maxReqTime=5 -Dsun.net.httpserver.maxRspTime=5")


@contextmanager
def interruption_guard():
    """Translate runner cancellation into the ordinary owned-child cleanup path."""
    def interrupted(signum, frame):
        signal.signal(signal.SIGTERM, signal.SIG_IGN)
        raise KeyboardInterrupt("runner cancellation")
    previous = signal.signal(signal.SIGTERM, interrupted)
    try:
        yield
    finally:
        signal.signal(signal.SIGTERM, previous)


def write_properties(path, values):
    # Java Properties escaping, without shell interpolation or token disclosure.
    def escape(value):
        return str(value).replace("\\", "\\\\").replace("\n", "\\n").replace("\r", "\\r").replace("=", "\\=").replace(":", "\\:")
    path.write_text("".join(f"{key}={escape(value)}\n" for key, value in values.items()))
    path.chmod(0o600)


class LocalProcess:
    """Retains the actual Popen handle; never signals a PID read from an artifact."""

    def __init__(self, root, executable, deployment, case=None):
        self.root = Path(root)
        self.root.mkdir(mode=0o700, parents=True, exist_ok=False)
        self.deployment = dict(deployment, root=str(self.root))
        self.executable, self.case = Path(executable), case
        self.process = None
        self.log = None
        self.cleanup = None

    def start(self):
        config = self.root / "deployment.properties"
        write_properties(config, self.deployment)
        command = [str(self.executable), "server", str(config)]
        if self.case:
            case_file = self.root / "case.properties"
            write_properties(case_file, self.case)
            command = [str(self.executable), "client", str(config), str(case_file), str(self.root / "report")]
        self.log = (self.root / "process.log").open("w")
        environment = dict(os.environ, JAVA_OPTS=JAVA_OPTIONS)
        # Ambient JVM injection is not part of a reproducible deployment contract.
        for key in ("JDK_JAVA_OPTIONS", "JAVA_TOOL_OPTIONS", "_JAVA_OPTIONS"):
            environment.pop(key, None)
        self.process = subprocess.Popen(command, cwd=ROOT, env=environment, stdout=self.log,
                                        stderr=subprocess.STDOUT, start_new_session=True)
        write_json(self.root / "launch.json", {"pid": self.process.pid, "startedAt": now(),
                   "runId": self.deployment["runId"], "javaOptions": JAVA_OPTIONS,
                   "role": "client" if self.case else "server", "transport": "local"})

    def poll(self):
        return self.process.poll() if self.process else None

    def ready(self):
        path = self.root / "ready.json"
        if not path.exists():
            return False
        data = read_json(path)
        if data["runId"] != self.deployment["runId"] or data["pid"] != self.process.pid:
            raise ValueError("ready evidence does not match owned process")
        if self.poll() is not None:
            return False
        index = self.deployment["nodeIndex"]
        url = f'http://{self.deployment[f"node.{index}.host"]}:{self.deployment[f"node.{index}.controlPort"]}/status'
        opener = urllib.request.build_opener(urllib.request.ProxyHandler({}))
        try:
            with opener.open(url, timeout=3):
                raise ValueError("diagnostics allowed an unauthenticated request")
        except urllib.error.HTTPError as failure:
            if failure.code != 403:
                raise ValueError("unexpected unauthenticated diagnostics status") from failure
            failure.close()
        request = urllib.request.Request(url, headers={"X-Benchmark-Token": self.deployment["token"]})
        with opener.open(request, timeout=3) as response:
            if response.status != 200 or len(response.read(1_048_577)) > 1_048_576:
                raise ValueError("invalid authenticated diagnostics response")
        write_json(self.root / "readiness.json", {"runId": data["runId"], "pid": data["pid"],
                   "unauthenticatedStatus": 403, "authenticatedStatus": 200})
        return self.poll() is None

    def close(self):
        if self.cleanup is not None:
            return self.cleanup
        forced = False
        if self.process and self.process.poll() is None:
            (self.root / "stop").touch()
            try:
                self.process.wait(timeout=30 if not self.case else 2)
            except subprocess.TimeoutExpired:
                forced = True
                os.killpg(self.process.pid, signal.SIGTERM)
                try:
                    self.process.wait(timeout=5)
                except subprocess.TimeoutExpired:
                    os.killpg(self.process.pid, signal.SIGKILL)
                    self.process.wait(timeout=5)
        if self.log:
            self.log.close()
        self.cleanup = {"exitCode": self.poll(), "forced": forced,
                        "processReaped": self.process is None or self.process.poll() is not None,
                        "closedAt": now()}
        return self.cleanup

    def collect(self, destination):
        destination.mkdir(parents=True, exist_ok=False)
        for name in ("process.log", "launch.json", "ready.json", "readiness.json", "stopped.json", "final-replicas.json"):
            source = self.root / name
            if source.is_file():
                shutil.copy2(source, destination / name)
        if (self.root / "environment.json").is_file():
            # Only the Client's primary environment has the legacy environment.json name.
            shutil.copy2(self.root / "environment.json", destination / "metadata.json")
        if (self.root / "report").is_dir():
            shutil.copytree(self.root / "report", destination / "report")
        write_json(destination / "cleanup.json", self.cleanup)

    def remove(self):
        if self.cleanup is None or not self.cleanup["processReaped"]:
            raise ValueError("cannot remove data of an unreaped process")
        shutil.rmtree(self.root)
        return not self.root.exists()
