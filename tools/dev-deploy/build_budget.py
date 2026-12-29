"""A temporary cgroup-v2 budget shared by the Maven scope and its testcontainers."""

import json
import os
from pathlib import Path
import subprocess
import sys
import uuid

CPU_QUOTA = "150%"
MEMORY_HIGH = 2304 * 1024 * 1024
MEMORY_MAX = 3 * 1024 * 1024 * 1024
TASKS_MAX = 1024


class BudgetError(Exception):
    pass


def require(condition, message):
    if not condition:
        raise BudgetError(message)


class BuildBudget:
    def __init__(self):
        self.token = uuid.uuid4().hex
        self.unit = "homemonitorbuild" + self.token + ".slice"
        self.path = None
        self.unit_file = None

    def run(self, args):
        result = subprocess.run(args, capture_output=True, timeout=60)
        require(result.returncode == 0, "Build budget command failed; no unbounded fallback is permitted.")
        return result.stdout

    def start(self):
        require(Path("/sys/fs/cgroup/cgroup.controllers").is_file(), "Build requires cgroup v2.")
        runtime = Path(os.environ["XDG_RUNTIME_DIR"]) / "systemd/user"
        runtime.mkdir(parents=True, exist_ok=True)
        self.unit_file = runtime / self.unit
        with self.unit_file.open("x") as stream:
            stream.write("[Unit]\nDescription=Temporary Home Monitor build budget\n[Slice]\n"
                         "CPUAccounting=yes\nMemoryAccounting=yes\nCPUQuota=" + CPU_QUOTA + "\n"
                         "MemoryHigh=" + str(MEMORY_HIGH) + "\nMemoryMax=" + str(MEMORY_MAX) + "\n"
                         "MemorySwapMax=0\nTasksMax=" + str(TASKS_MAX) + "\n")
        self.run(["systemctl", "--user", "daemon-reload"])
        self.run(["systemctl", "--user", "start", self.unit])
        group = self.run(["systemctl", "--user", "show", self.unit, "--property=ControlGroup", "--value"]).decode().strip()
        require(group.startswith("/") and self.unit in group.split("/"), "Build slice cgroup was not created.")
        self.path = Path("/sys/fs/cgroup") / group.lstrip("/")
        self.verify()
        return self

    def verify(self):
        require(int((self.path / "memory.max").read_text()) == MEMORY_MAX, "Build memory hard limit is not effective.")
        require(int((self.path / "memory.high").read_text()) == MEMORY_HIGH, "Build memory high watermark is not effective.")
        require(int((self.path / "memory.swap.max").read_text()) == 0, "Build swap limit is not effective.")
        require(int((self.path / "pids.max").read_text()) == TASKS_MAX, "Build process/thread limit is not effective.")
        quota, period = (self.path / "cpu.max").read_text().split()
        require(quota != "max" and int(quota) * 2 == int(period) * 3, "Build CPU quota is not effective.")

    def scope_command(self, command):
        return ["systemd-run", "--user", "--scope", "--quiet", "--slice=" + self.unit,
                "--unit=hmverify" + uuid.uuid4().hex] + command

    def environment(self):
        env = os.environ.copy()
        env["HOME_MONITOR_TEST_CGROUP_PARENT"] = self.unit
        env["JAVA_TOOL_OPTIONS"] = (env.get("JAVA_TOOL_OPTIONS", "")
                                   + " -Xmx768m -XX:ActiveProcessorCount=2").strip()
        env["MAVEN_OPTS"] = (env.get("MAVEN_OPTS", "") + " -Xmx384m -XX:ActiveProcessorCount=2").strip()
        return env

    def metadata(self):
        data = {"slice": self.unit, "cpu_quota": CPU_QUOTA, "memory_high_bytes": MEMORY_HIGH,
                "memory_max_bytes": MEMORY_MAX, "swap_max_bytes": 0, "tasks_max": TASKS_MAX}
        if self.path:
            for name in ("memory.peak", "memory.events", "cpu.stat"):
                file = self.path / name
                if file.exists():
                    data[name] = file.read_text().strip()
        return data

    def probe(self):
        """Check effective containment with tiny processes, never by creating resource pressure."""
        self.run(self.scope_command([
            sys.executable, "-c",
            "from pathlib import Path; import sys; "
            "assert sys.argv[1] in Path('/proc/self/cgroup').read_text().split('/')",
            self.unit]))
        name = "hm-budget-probe-" + self.token
        container = None
        try:
            container = self.run([
                "podman", "run", "-d", "--pull=never", "--name", name, "--network=none",
                "--cgroup-parent=" + self.unit, "--memory=64m", "--cpus=0.25", "--pids-limit=64",
                "--entrypoint=/bin/sh", "docker.io/library/mariadb:11.8", "-c", "sleep 30"]).decode().strip()
            inspected = json.loads(self.run(["podman", "inspect", container]))[0]
            pid = inspected["State"]["Pid"]
            require(self.unit in Path("/proc/" + str(pid) + "/cgroup").read_text().split("/"),
                    "Test container escaped the shared build budget.")
            require(inspected["HostConfig"]["Memory"] == 64 * 1024 * 1024,
                    "Test container memory limit is not effective.")
            self.verify()
        finally:
            if container:
                # Only the immutable ID returned by this invocation's networkless probe.
                self.run(["podman", "stop", "--time", "2", container])
                self.run(["podman", "rm", "--volumes", container])

    def close(self):
        if self.unit_file is not None:
            try:
                self.run(["systemctl", "--user", "stop", self.unit])
            finally:
                self.unit_file.unlink(missing_ok=True)
                self.run(["systemctl", "--user", "daemon-reload"])
