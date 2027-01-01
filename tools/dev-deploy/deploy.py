#!/usr/bin/env python3
"""Private dev deployment only. Invoked through the locking shell entrypoint."""

import argparse
import datetime
import hashlib
import json
import os
from pathlib import Path
import shutil
import signal
import stat
import subprocess
import sys
import tempfile
import time
import zipfile

from build_budget import BuildBudget, BudgetError

ROOT = Path(__file__).resolve().parents[2]
LIVE = "home-monitor-dev"
URL = "https://pai01.home:8443/login"
RESOLVE = "pai01.home:8443:192.168.1.92"
CONFIG_FIELDS = ("User", "WorkingDir", "Cmd", "Entrypoint", "Hostname", "StopSignal", "StopTimeout")
HOST_FIELDS = ("NetworkMode", "UsernsMode", "IDMappings", "Memory", "MemorySwap", "MemoryReservation",
               "NanoCpus", "CpuQuota", "CpuPeriod", "CpuShares", "PidsLimit", "RestartPolicy",
               "SecurityOpt", "CapAdd", "CapDrop", "GroupAdd", "Ulimits", "ReadonlyRootfs",
               "ShmSize", "IpcMode", "PidMode", "UTSMode", "CgroupnsMode", "Cgroups", "LogConfig")


class DeploymentError(Exception):
    """Only fixed, non-sensitive operator messages belong in this exception."""


def require(condition, message):
    if not condition:
        raise DeploymentError(message)


def digest(path):
    return hashlib.sha256(Path(path).read_bytes()).hexdigest()


def source_hashes():
    paths = [ROOT / "pom.xml"]
    for folder in ("src", "config", "tools", ".mvn", ".github/scripts", ".github/workflows"):
        base = ROOT / folder
        if base.exists():
            paths.extend(p for p in base.rglob("*") if p.is_file() and "__pycache__" not in p.parts)
    return {str(p.relative_to(ROOT)): digest(p) for p in sorted(paths)}


def copy_build_sources(destination, expected):
    """No IDE metadata, existing target, git checkout or live secret files enter the build."""
    for relative, expected_hash in expected.items():
        target = destination / relative
        target.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(ROOT / relative, target)
        target.chmod((ROOT / relative).stat().st_mode & 0o777)
        require(digest(target) == expected_hash, "Source changed while taking the build snapshot.")


def verify_migrations(old_jar, new_jar):
    with zipfile.ZipFile(old_jar) as old, zipfile.ZipFile(new_jar) as new:
        names = lambda archive: sorted(n for n in archive.namelist()
                                       if n.startswith("db/migration/") and n.endswith(".sql"))
        require(bool(names(old)) and names(old) == names(new),
                "Migration set changed: use a separately planned schema/rollback deployment.")
        require(all(old.read(n) == new.read(n) for n in names(old)),
                "Existing migration changed: deployment refused before stopping the app.")


def recreation_command(source, candidate, image, env_file):
    command = source["Config"].get("CreateCommand", [])[:]
    require(len(command) >= 3 and Path(command[0]).name == "podman" and command[1] in ("create", "run"),
            "Original explicit Podman creation command is unavailable.")
    require(command[-1] == source["ImageName"] and command.count("--name") == 1
            and command.count("--env-file") == 1,
            "Unsupported creation command; refusing to guess runtime settings.")
    require(not any(value.split("=")[0] in ("--rm", "--replace") for value in command),
            "Auto-removal/replacement is incompatible with a retained rollback container.")
    command[0:2] = ["podman", "create"]
    command = [value for value in command if value not in ("-d", "--detach")]
    command[command.index("--name") + 1] = candidate
    command[command.index("--env-file") + 1] = str(env_file)
    command[-1] = image
    return command


def ordered_mounts(mounts):
    destinations = [mount.get("Destination") for mount in mounts]
    require(all(isinstance(destination, str) and destination.startswith("/") for destination in destinations)
            and len(destinations) == len(set(destinations)),
            "Mount destinations must be unique absolute paths.")
    # Inspect may reorder disjoint mounts after container creation/restart.
    # Preserve the complete mount dictionaries: only array ordering is irrelevant.
    return sorted(mounts, key=lambda mount: mount["Destination"])


def verify_configuration(source, candidate):
    differences = ["Config." + f for f in CONFIG_FIELDS if source["Config"].get(f) != candidate["Config"].get(f)]
    differences += ["HostConfig." + f for f in HOST_FIELDS
                    if source["HostConfig"].get(f) != candidate["HostConfig"].get(f)]
    if sorted(source["Config"]["Env"]) != sorted(candidate["Config"]["Env"]):
        differences.append("Env")
    if ordered_mounts(source["Mounts"]) != ordered_mounts(candidate["Mounts"]):
        differences.append("Mounts")
    require(not differences, "Candidate runtime differs: " + ", ".join(differences))


class Deployment:
    def __init__(self, args):
        self.args = args
        self.directory = None
        self.work = None
        self.record = {}
        self.outage_started = False

    def command(self, label, args, data=None, timeout=120, cwd=None):
        result = subprocess.run(args, input=data, capture_output=True, timeout=timeout, cwd=cwd)
        if self.directory is not None and label != "inspect":
            with (self.directory / "commands.log").open("ab") as log:
                # Arguments are deliberately not logged: env/SQL may contain secrets.
                log.write(("\n[" + label + "]\n").encode() + result.stdout + result.stderr)
        require(result.returncode == 0, label + " failed; see the protected deployment logs.")
        return result.stdout

    def run_verify(self, build):
        budget = BuildBudget()
        try:
            budget.start()
            budget.probe()
            self.record["build_budget"] = budget.metadata()
            self.save("building")
            # Stream to the protected log; the shared slice also contains disposable test databases.
            with (self.directory / "commands.log").open("ab") as log:
                log.write(b"\n[clean-verify; aggregate resource budget verified]\n")
                log.flush()
                command = ["mvn", "-B", "-DskipTests=false", "-Dmaven.test.skip=false",
                           "-DskipITs=false", "clean", "verify"]
                result = subprocess.run(budget.scope_command(command), cwd=build, stdout=log,
                                        stderr=subprocess.STDOUT, timeout=3600, env=budget.environment())
            require(result.returncode == 0, "clean-verify failed; see the protected deployment logs.")
        except BudgetError as error:
            raise DeploymentError(str(error)) from None
        finally:
            self.record["build_budget"] = budget.metadata()
            self.save("building")
            budget.close()

    def inspect(self, name):
        return json.loads(self.command("inspect", ["podman", "inspect", name]))[0]

    def save(self, status):
        self.record["status"] = status
        path = self.directory / "deployment.json"
        temporary = path.with_suffix(".tmp")
        temporary.write_text(json.dumps(self.record, indent=2))
        temporary.replace(path)

    def https_ready(self):
        result = subprocess.run(["curl", "--silent", "--show-error", "--cacert", str(self.args.ca_file),
                                 "--resolve", RESOLVE, "--noproxy", "pai01.home", "--max-time", "5",
                                 "--output", "/dev/null", "--write-out", "%{http_code}", URL],
                                capture_output=True, timeout=10)
        return result.returncode == 0 and result.stdout == b"200"

    def wait_ready(self, name):
        deadline = time.monotonic() + 120
        while time.monotonic() < deadline:
            require(self.inspect(name)["State"]["Running"], "Application stopped during startup.")
            if self.https_ready():
                return
            time.sleep(1)
        raise DeploymentError("Trusted HTTPS readiness deadline exceeded.")

    def sql(self, query):
        # Never write SQL result rows (which may contain secrets) into commands.log.
        result = subprocess.run(["mariadb", "--defaults-extra-file=" + str(self.work / "database.cnf"),
                                 "--connect-timeout=5", "--batch", "--skip-column-names", "homemonitor"],
                                input=query.encode(), capture_output=True, timeout=30)
        require(result.returncode == 0, "Read-only database verification failed.")
        return result.stdout

    def canonical(self, table, where=None):
        require(table.replace("_", "").isalnum(), "Invalid internal table name.")
        args = ["mariadb-dump", "--defaults-extra-file=" + str(self.work / "database.cnf"),
                "--single-transaction", "--no-create-info", "--skip-extended-insert", "--hex-blob",
                "--order-by-primary", "--compact", "--skip-comments", "--skip-add-locks", "--skip-disable-keys"]
        if where:
            args.append("--where=" + where)
        result = subprocess.run(args + ["homemonitor", table], capture_output=True, timeout=120)
        require(result.returncode == 0, "Read-only database fingerprint failed.")
        return hashlib.sha256(result.stdout).hexdigest()

    def preflight(self):
        for program in ("podman", "mvn", "java", "openssl", "certutil", "mariadb", "mariadb-dump", "gpg", "curl", "git",
                        "systemctl", "systemd-run"):
            require(shutil.which(program) is not None, "Missing prerequisite: " + program)
        require(os.geteuid() != 0, "Run as the existing rootless Podman owner, not root.")
        for key in ("TEST_DATABASE_URL", "TEST_MIGRATION_DATABASE_URL", "TEST_DATABASE_USERNAME",
                    "TEST_DATABASE_PASSWORD", "MAVEN_ARGS", "_JAVA_OPTIONS"):
            require(not os.environ.get(key), "Unset external test/build override: " + key)
        require(self.args.ca_file.is_file(), "Public CA file is missing.")
        memory = dict(line.split(":", 1) for line in Path("/proc/meminfo").read_text().splitlines())
        require(int(memory["MemAvailable"].split()[0]) >= 4 * 1024 * 1024,
                "Less than 4 GiB available memory; refusing to start a heavy build.")
        require(bool(os.environ.get("XDG_RUNTIME_DIR")), "An active user systemd session is required.")
        key = self.args.backup_key_file
        require(key.is_file() and not key.is_symlink() and key.stat().st_uid == os.getuid()
                and stat.S_IMODE(key.stat().st_mode) == 0o600, "Backup passphrase must be an owned regular file with mode 0600.")
        lines = key.read_bytes().splitlines()
        require(len(lines) == 1 and len(lines[0]) >= 32,
                "Use the existing strong, single-line backup passphrase, not the application keyring.")
        source = self.inspect(LIVE)
        require(source["State"]["Running"], "Current dev container must be running.")
        require(source["HostConfig"]["NetworkMode"] == "host", "Expected the existing private host-network deployment.")
        require(not source.get("Pod") and not source["HostConfig"].get("AutoRemove"),
                "Pods/auto-removal are not supported by this rollback workflow.")
        require(source["Config"]["WorkingDir"] == "/app" and source["Config"]["Entrypoint"] == ["java", "-jar", "app.jar"],
                "Unexpected application layout.")
        env = dict(item.split("=", 1) for item in source["Config"]["Env"] if "=" in item)
        require(env.get("DB_URL") == "jdbc:mariadb://127.0.0.1:3306/homemonitor",
                "This workflow only supports the existing local homemonitor database.")
        mounts = [m for m in source["Mounts"] if m["Destination"] == "/run/secrets/home-monitor"]
        require(len(mounts) == 1 and not mounts[0]["RW"], "Read-only application secret mount is missing.")
        secrets = Path(mounts[0]["Source"])
        require((secrets / "DB_PASSWORD").is_file(), "Mounted database password file is missing.")
        recreation_command(source, "preflight-only", "preflight-only", Path("preflight-only"))
        require(self.https_ready(), "Current app is not ready over trusted HTTPS.")
        return source, env, secrets

    def prepare(self, source, env, secrets):
        tag = datetime.datetime.now(datetime.timezone.utc).strftime("%Y%m%dT%H%M%S.%fZ")
        state = Path(os.environ.get("XDG_STATE_HOME", str(Path.home() / ".local/state"))) / "home-monitor/dev-deploy"
        self.directory = state / tag
        self.directory.mkdir(mode=0o700)
        self.work = Path(tempfile.mkdtemp(prefix=".runtime-", dir=self.directory))
        self.record = {"timestamp_utc": tag, "original_id": source["Id"], "original_image": source["Image"],
                       "previous": LIVE + "-before-" + tag.lower(), "candidate": "hm-dev-candidate-" + tag.lower(),
                       "failed": LIVE + "-failed-" + tag.lower(), "source_sha256": source_hashes(),
                       "base_commit": self.command("git-head", ["git", "-C", str(ROOT), "rev-parse", "HEAD"]).decode().strip(),
                       "git_dirty": bool(self.command("git-status", ["git", "-C", str(ROOT), "status", "--porcelain"])),
                       "commit_or_push_performed": False, "schema_changes_allowed": False,
                       "backup_key_file": str(self.args.backup_key_file), "ca_file": str(self.args.ca_file)}
        self.save("building")
        (self.directory / "original-container.json").write_text(json.dumps(source, indent=2))
        self.command("backup-old-jar", ["podman", "cp", LIVE + ":/app/app.jar", str(self.directory / "previous.jar")])
        self.record["previous_jar_sha256"] = digest(self.directory / "previous.jar")
        password = (secrets / "DB_PASSWORD").read_text().rstrip("\r\n")
        escaped = password.replace("\\", "\\\\").replace('"', '\\"').replace("\n", "\\n").replace("\r", "\\r")
        require(env["DB_USERNAME"].replace("_", "").isalnum(), "Unexpected database username.")
        (self.work / "database.cnf").write_text(
            '[client]\nhost=127.0.0.1\nport=3306\nprotocol=tcp\nuser=' + env["DB_USERNAME"] + '\npassword="' + escaped + '"\n')
        build = self.work / "source"
        copy_build_sources(build, self.record["source_sha256"])
        self.record["isolated_source_build"] = True
        self.save("building")
        print("Snapshot saved. Running full mvn clean verify in an isolated source copy; the current app stays online.", flush=True)
        self.run_verify(build)
        require(source_hashes() == self.record["source_sha256"], "Source changed during verification; refusing to deploy.")
        jar = build / "target/bme680-0.0.1-SNAPSHOT.jar"
        require(jar.is_file(), "Verified application JAR is missing.")
        for folder in ("surefire-reports", "failsafe-reports", "js-coverage"):
            reports = build / "target" / folder
            if reports.is_dir():
                shutil.copytree(reports, self.directory / "verification" / folder)
        shutil.copyfile(jar, self.directory / "verified.jar")
        verify_migrations(self.directory / "previous.jar", jar)
        self.record["jar_sha256"] = digest(jar)
        self.record["image"] = "localhost/home-monitor:dev-" + tag.lower() + "-" + self.record["jar_sha256"][:12]
        context = self.work / "image"
        context.mkdir()
        shutil.copyfile(jar, context / "app.jar")
        (context / "app.jar").chmod(0o644)
        require(digest(context / "app.jar") == self.record["jar_sha256"], "JAR changed while copying the verified artifact.")
        require(source["Config"]["User"] == "1000:1000", "Unexpected runtime identity; review before deploying.")
        (context / "Containerfile").write_text(
            "FROM " + source["Image"] + "\nCOPY app.jar /app/app.jar\nUSER 1000:1000\n"
            "LABEL nl.tufa.home-monitor.artifact-sha256=" + self.record["jar_sha256"] + "\n")
        self.command("image-build", ["podman", "build", "--pull=never", "--network=none",
                                    "-t", self.record["image"], str(context)], timeout=300)
        require(all("\n" not in item and "\r" not in item for item in source["Config"]["Env"]),
                "Multiline runtime environment is not supported.")
        env_file = self.work / "candidate.env"
        env_file.write_text("\n".join(source["Config"]["Env"]) + "\n")
        self.command("candidate-create", recreation_command(source, self.record["candidate"], self.record["image"], env_file))
        candidate = self.inspect(self.record["candidate"])
        self.record["candidate_id"] = candidate["Id"]
        self.save("candidate_created")
        require(not candidate["State"]["Running"], "Candidate unexpectedly started before cutover.")
        verify_configuration(source, candidate)
        self.save("prepared")

    def database_backup(self):
        output = self.directory / "database.sql.gpg"
        partial = output.with_suffix(".gpg.partial")
        dump = encrypted = None
        try:
            with (self.directory / "database-backup.log").open("ab") as errors:
                dump = subprocess.Popen(["mariadb-dump", "--defaults-extra-file=" + str(self.work / "database.cnf"),
                                         "--single-transaction", "--routines", "--triggers", "--hex-blob",
                                         "--order-by-primary", "--skip-comments", "homemonitor"],
                                        stdout=subprocess.PIPE, stderr=errors)
                encrypted = subprocess.Popen(["gpg", "--batch", "--pinentry-mode", "loopback", "--no-symkey-cache",
                                              "--passphrase-file", str(self.args.backup_key_file), "--symmetric",
                                              "--cipher-algo", "AES256", "--output", str(partial)],
                                             stdin=dump.stdout, stdout=subprocess.DEVNULL, stderr=errors)
                dump.stdout.close()
                encrypted.wait(timeout=180)
                dump.wait(timeout=180)
                require(encrypted.returncode == 0 and dump.returncode == 0, "Encrypted database backup failed.")
            verified = subprocess.run(["gpg", "--batch", "--pinentry-mode", "loopback", "--no-symkey-cache",
                                       "--passphrase-file", str(self.args.backup_key_file), "--decrypt", str(partial)],
                                      capture_output=True, timeout=180)
            require(verified.returncode == 0 and verified.stdout, "Backup decryption verification failed.")
            partial.rename(output)
            self.record["database_backup_sha256"] = digest(output)
            self.record["database_backup_decryption_verified"] = True
        finally:
            for process in (encrypted, dump):
                if process is not None and process.poll() is None:
                    process.kill()
                    process.wait()

    def cutover(self):
        original = self.inspect(LIVE)
        candidate = self.inspect(self.record["candidate_id"])
        require(original["Id"] == self.record["original_id"] and original["State"]["Running"],
                "Live container changed or stopped during build.")
        require(not candidate["State"]["Running"], "Candidate started outside this deployment.")
        verify_configuration(original, candidate)
        require(source_hashes() == self.record["source_sha256"], "Source changed after verification.")
        require(self.sql("SELECT lease_owner IS NULL OR lease_until_ms<UNIX_TIMESTAMP(CURRENT_TIMESTAMP(3))*1000 "
                         "FROM remeha_authentication WHERE id=1;").strip() == b"1",
                "Remeha validation is still in progress; wait before deploying.")
        self.outage_started = True
        self.save("stopping")
        since = datetime.datetime.now(datetime.timezone.utc).isoformat()
        self.command("graceful-stop", ["podman", "stop", "--time", "45", LIVE], timeout=75)
        logs = self.command("shutdown-log", ["podman", "logs", "--since", since, LIVE])
        require(b"drained=true pending=0" in logs, "Graceful measurement drain was not confirmed.")
        self.database_backup()
        tables = self.sql("SHOW TABLES;").decode().split()
        stable = {table: self.canonical(table) for table in tables
                  if table != "measurement" and not table.startswith("weather_")}
        maximum = int(self.sql("SELECT COALESCE(MAX(id),0) FROM measurement;").strip())
        measurements = self.canonical("measurement", "id<=" + str(maximum))
        self.record["measurement_max_before"] = maximum
        self.record["stable_table_sha256"] = stable
        self.save("backed_up")
        self.command("retain-old-container", ["podman", "rename", LIVE, self.record["previous"]])
        self.command("activate-candidate", ["podman", "rename", self.record["candidate"], LIVE])
        self.command("start-candidate", ["podman", "start", LIVE])
        self.wait_ready(LIVE)
        require(all(self.canonical(table) == value for table, value in stable.items()),
                "Stable database settings changed unexpectedly after startup.")
        require(self.canonical("measurement", "id<=" + str(maximum)) == measurements,
                "Existing measurements changed unexpectedly.")
        self.command("copy-installed-jar", ["podman", "cp", LIVE + ":/app/app.jar", str(self.work / "installed.jar")])
        require(digest(self.work / "installed.jar") == self.record["jar_sha256"], "Installed JAR checksum differs.")
        self.record["completed_at"] = datetime.datetime.now(datetime.timezone.utc).isoformat()
        self.save("verified")

    def rollback(self):
        # Find by immutable ID, not by the potentially half-renamed live name.
        original = self.inspect(self.record["original_id"])
        candidate_id = self.record.get("candidate_id")
        if candidate_id:
            candidate = self.inspect(candidate_id)
            if candidate["State"]["Running"]:
                self.command("rollback-stop-candidate", ["podman", "stop", "--time", "45", candidate_id], timeout=75)
            if candidate["Name"] == LIVE:
                self.command("retain-failed-candidate", ["podman", "rename", candidate_id, self.record["failed"]])
        if original["Name"] != LIVE:
            self.command("rollback-rename", ["podman", "rename", original["Id"], LIVE])
        if not original["State"]["Running"]:
            self.command("rollback-start", ["podman", "start", original["Id"]])
        self.wait_ready(LIVE)
        self.save("failed_rollback_verified")

    def execute(self):
        source, env, secrets = self.preflight()
        if self.args.check:
            print("Preflight OK. No build, backup, container change or deployment performed.")
            return 0
        try:
            self.prepare(source, env, secrets)
            print("Build and runtime checks passed. Stopping briefly for backup/cutover.", flush=True)
            self.cutover()
            print("Deployment verified. Rollback container: " + self.record["previous"])
            print("Backup, logs and deployment record: " + str(self.directory))
            return 0
        except (Exception, KeyboardInterrupt) as error:
            message = str(error) if isinstance(error, DeploymentError) else "Deployment failed/interrupted; raw details suppressed."
            print(message, file=sys.stderr)
            if self.directory:
                self.record["failure_type"] = type(error).__name__
                self.save("failed")
            if self.outage_started:
                # A second Ctrl-C must not interrupt recovery.
                signal.signal(signal.SIGINT, signal.SIG_IGN)
                signal.signal(signal.SIGTERM, signal.SIG_IGN)
                try:
                    self.rollback()
                    print("Previous container restored; trusted HTTPS is ready.", file=sys.stderr)
                except Exception:
                    self.save("failed_manual_recovery_required")
                    print("Automatic rollback failed. Use original-container.json for manual recovery.", file=sys.stderr)
            return 1
        finally:
            if self.work:
                # Only this invocation's private temporary credential/artifact directory.
                shutil.rmtree(self.work)


def main():
    os.umask(0o077)
    parser = argparse.ArgumentParser(description="Timestamped backup, full clean verify and safe private dev deployment.")
    mode = parser.add_mutually_exclusive_group(required=True)
    mode.add_argument("--check", action="store_true", help="Read-only prerequisite/runtime/HTTPS check; no deployment.")
    mode.add_argument("--deploy", action="store_true", help="Run clean verify, back up and replace home-monitor-dev.")
    parser.add_argument("--ca-file", required=True, type=Path, help="Trusted public CA PEM; TLS verification is mandatory.")
    parser.add_argument("--backup-key-file", required=True, type=Path, help="Existing backup passphrase file (0600); never the Remeha keyring.")
    args = parser.parse_args()
    args.ca_file = args.ca_file.expanduser().resolve()
    args.backup_key_file = args.backup_key_file.expanduser().absolute()
    if not os.environ.get("DOCKER_HOST") and os.environ.get("XDG_RUNTIME_DIR"):
        os.environ["DOCKER_HOST"] = "unix://" + os.environ["XDG_RUNTIME_DIR"] + "/podman/podman.sock"
    os.environ.setdefault("TESTCONTAINERS_RYUK_DISABLED", "true")
    os.chdir(ROOT)

    def interrupted(_signum, _frame):
        raise DeploymentError("Deployment interrupted by signal.")

    signal.signal(signal.SIGTERM, interrupted)
    try:
        return Deployment(args).execute()
    except DeploymentError as error:
        print(str(error), file=sys.stderr)
        return 1


if __name__ == "__main__":
    sys.exit(main())
