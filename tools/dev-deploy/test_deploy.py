"""Offline tests only: no Podman, database, network or live credentials."""

import argparse
import contextlib
import copy
import io
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch
import zipfile

import deploy
import build_budget


def source():
    return {
        "Id": "old-id", "Name": deploy.LIVE, "ImageName": "localhost/home-monitor:old",
        "State": {"Running": True},
        "Config": {"User": "1000:1000", "Env": ["SPRING_CONFIG_IMPORT=configtree:/run/secrets/home-monitor/",
                                             "FIXTURE_SECRET=not-a-real-password"],
                   "CreateCommand": ["podman", "run", "-d", "--name", deploy.LIVE, "--network", "host",
                                     "--user", "1000:1000", "--userns", "keep-id", "--env-file", "/old/env",
                                     "--mount", "type=bind,src=/fixture,dst=/run/secrets/home-monitor,ro",
                                     "localhost/home-monitor:old"]},
        "HostConfig": {"NetworkMode": "host", "IDMappings": {"UidMap": ["fixture-map"]}},
        "Mounts": [{"Source": "/fixture", "Destination": "/run/secrets/home-monitor", "RW": False}],
    }


class ContractTests(unittest.TestCase):
    def testRecreationUsesExplicitSettingsRatherThanCloneDefaults(self):
        original = source()
        command = deploy.recreation_command(original, "candidate", "localhost/home-monitor:new", Path("/new/env"))
        self.assertEqual(["podman", "create"], command[:2])
        self.assertNotIn("-d", command)
        self.assertEqual("host", command[command.index("--network") + 1])
        self.assertEqual("1000:1000", command[command.index("--user") + 1])
        self.assertEqual("keep-id", command[command.index("--userns") + 1])
        self.assertEqual("/new/env", command[command.index("--env-file") + 1])
        self.assertEqual("candidate", command[command.index("--name") + 1])
        self.assertEqual("localhost/home-monitor:new", command[-1])
        self.assertEqual("-d", original["Config"]["CreateCommand"][2])

    def testConfigurationComparesNetworkingIdentityEnvironmentAndMounts(self):
        original = source()
        deploy.verify_configuration(original, copy.deepcopy(original))
        for field in ("network", "user", "mapping", "env", "mount"):
            candidate = copy.deepcopy(original)
            if field == "network":
                candidate["HostConfig"]["NetworkMode"] = "pasta"
            elif field == "user":
                candidate["Config"]["User"] = "appuser"
            elif field == "mapping":
                candidate["HostConfig"]["IDMappings"] = {}
            elif field == "env":
                candidate["Config"]["Env"] = []
            else:
                candidate["Mounts"] = []
            with self.subTest(field=field), self.assertRaises(deploy.DeploymentError):
                deploy.verify_configuration(original, candidate)

    def testMissingCreationMetadataFailsClosed(self):
        original = source()
        original["Config"]["CreateCommand"] = []
        with self.assertRaises(deploy.DeploymentError):
            deploy.recreation_command(original, "new", "image", Path("/fixture"))

    def testMountOrderDoesNotChangeRuntimeButEveryMountFieldStillMatters(self):
        original = source()
        original["Mounts"].append({"Source": "/fixture/weather-key", "Destination": "/run/secrets/weather-key",
                                   "RW": False, "Type": "bind", "Options": ["rbind"], "Propagation": "rprivate"})
        candidate = copy.deepcopy(original)
        candidate["Mounts"].reverse()
        deploy.verify_configuration(original, candidate)
        for field, value in (("Source", "/fixture/other"), ("Destination", "/run/secrets/other"),
                             ("RW", True), ("Type", "volume"), ("Options", []), ("Propagation", "shared")):
            changed = copy.deepcopy(candidate)
            changed["Mounts"][0][field] = value
            with self.subTest(field=field), self.assertRaises(deploy.DeploymentError):
                deploy.verify_configuration(original, changed)

    def testMountDestinationsMustRemainUniqueAndAbsolute(self):
        original = source()
        for mount in (copy.deepcopy(original["Mounts"][0]), {"Destination": "relative"}):
            candidate = copy.deepcopy(original)
            candidate["Mounts"].append(mount)
            with self.subTest(mount=mount), self.assertRaises(deploy.DeploymentError):
                deploy.verify_configuration(original, candidate)

    def testSchemaChangesRefusedBeforeCutover(self):
        with tempfile.TemporaryDirectory() as folder:
            old, new = Path(folder) / "old.jar", Path(folder) / "new.jar"
            with zipfile.ZipFile(old, "w") as archive:
                archive.writestr("db/migration/V1__fixture.sql", "CREATE TABLE fixture(id INT);")
            for kind in ("same", "changed", "added"):
                with zipfile.ZipFile(new, "w") as archive:
                    archive.writestr("db/migration/V1__fixture.sql",
                                     "CREATE TABLE fixture(id INT);" if kind != "changed" else "SELECT 1;")
                    if kind == "added":
                        archive.writestr("db/migration/V2__fixture.sql", "SELECT 1;")
                if kind == "same":
                    deploy.verify_migrations(old, new)
                else:
                    with self.subTest(kind=kind), self.assertRaises(deploy.DeploymentError):
                        deploy.verify_migrations(old, new)

    def testSourceFingerprintIncludesNewUntrackedCode(self):
        with tempfile.TemporaryDirectory() as folder, patch.object(deploy, "ROOT", Path(folder)):
            root = Path(folder)
            (root / "pom.xml").write_text("fixture")
            (root / "src").mkdir()
            before = deploy.source_hashes()
            (root / "src/New.java").write_text("class New {}")
            self.assertNotEqual(before, deploy.source_hashes())

    def testBuildSnapshotExcludesSharedTargetAndIdeFilesButIncludesUntrackedSource(self):
        with tempfile.TemporaryDirectory() as folder, patch.object(deploy, "ROOT", Path(folder) / "checkout"):
            root = deploy.ROOT
            (root / "src").mkdir(parents=True)
            (root / "pom.xml").write_text("fixture")
            (root / "src/New.java").write_text("class New {}")
            for name in (".github/scripts/ci-changes.cjs", ".github/workflows/maven.yml"):
                source = root / name
                source.parent.mkdir(parents=True, exist_ok=True)
                source.write_text("CI contract fixture")
            (root / "target").mkdir()
            (root / "target/stale.class").write_bytes(b"fixture")
            (root / ".classpath").write_text("fixture IDE settings")
            snapshot = Path(folder) / "snapshot"
            expected = deploy.source_hashes()
            deploy.copy_build_sources(snapshot, expected)
            self.assertEqual("class New {}", (snapshot / "src/New.java").read_text())
            for name in (".github/scripts/ci-changes.cjs", ".github/workflows/maven.yml"):
                self.assertEqual("CI contract fixture", (snapshot / name).read_text())
            self.assertFalse((snapshot / ".classpath").exists())
            self.assertFalse((snapshot / "target").exists())
            self.assertTrue(all(deploy.digest(snapshot / name) == value for name, value in expected.items()))


class FlowTests(unittest.TestCase):
    def testFullVerifyStreamsToProtectedLogFromIsolatedSourceDirectory(self):
        with tempfile.TemporaryDirectory() as folder:
            instance = deploy.Deployment(argparse.Namespace())
            instance.directory = Path(folder)
            build = Path(folder) / "source"
            with patch("deploy.BuildBudget") as budget_class, \
                    patch("deploy.subprocess.run", return_value=argparse.Namespace(returncode=0)) as run:
                budget = budget_class.return_value
                budget.scope_command.side_effect = lambda command: ["systemd-run", "--scope"] + command
                budget.environment.return_value = {"HOME_MONITOR_TEST_CGROUP_PARENT": "fixture.slice"}
                budget.metadata.return_value = {"memory_max_bytes": 3 * 1024 * 1024 * 1024}
                instance.run_verify(build)
                budget.start.assert_called_once()
                budget.probe.assert_called_once()
                budget.close.assert_called_once()
            args, kwargs = run.call_args
            self.assertEqual(["clean", "verify"], args[0][-2:])
            self.assertEqual(build, kwargs["cwd"])
            self.assertEqual(str(Path(folder) / "commands.log"), kwargs["stdout"].name)
            self.assertEqual(deploy.subprocess.STDOUT, kwargs["stderr"])
            self.assertNotIn("capture_output", kwargs)
            self.assertEqual("fixture.slice", kwargs["env"]["HOME_MONITOR_TEST_CGROUP_PARENT"])
            self.assertEqual("systemd-run", args[0][0])
            self.assertIn(b"aggregate resource budget verified", (Path(folder) / "commands.log").read_bytes())

    def testBudgetProbeFailureNeverLaunchesUnboundedMaven(self):
        from build_budget import BudgetError
        with tempfile.TemporaryDirectory() as folder:
            instance = deploy.Deployment(argparse.Namespace())
            instance.directory = Path(folder)
            with patch("deploy.BuildBudget") as budget_class, patch("deploy.subprocess.run") as run:
                budget = budget_class.return_value
                budget.probe.side_effect = BudgetError("Resource delegation unavailable.")
                budget.metadata.return_value = {}
                with self.assertRaises(deploy.DeploymentError):
                    instance.run_verify(Path(folder) / "source")
                run.assert_not_called()
                budget.close.assert_called_once()

    def exercise(self, failure=None, check=False):
        class FakeDeployment(deploy.Deployment):
            def __init__(self):
                super().__init__(argparse.Namespace(check=check))
                self.events = []

            def preflight(self):
                self.events.append("preflight")
                return {}, {}, Path("/fixture")

            def prepare(self, *_):
                self.events.extend(["snapshot", "clean verify"])
                if failure == "build":
                    raise deploy.DeploymentError("Build failed.")
                self.record["previous"] = "timestamped-previous"
                self.events.append("candidate/configuration")

            def cutover(self):
                self.events.append("stop/backup/start")
                self.outage_started = True
                if failure == "start":
                    raise deploy.DeploymentError("Startup failed.")
                if failure == "interrupt":
                    raise KeyboardInterrupt()
                self.events.append("verify")

            def rollback(self):
                self.events.append("rollback")

        instance = FakeDeployment()
        with contextlib.redirect_stdout(io.StringIO()), contextlib.redirect_stderr(io.StringIO()), patch("deploy.signal.signal"):
            result = instance.execute()
        return result, instance.events

    def testBuildFailureDoesNotStopOrReplaceLiveContainer(self):
        result, events = self.exercise("build")
        self.assertEqual(1, result)
        self.assertEqual(["preflight", "snapshot", "clean verify"], events)

    def testSuccessfulFlowBuildsBeforeAnyOutage(self):
        result, events = self.exercise()
        self.assertEqual(0, result)
        self.assertEqual(["preflight", "snapshot", "clean verify", "candidate/configuration",
                          "stop/backup/start", "verify"], events)

    def testStartupFailureAndInterruptionRestorePreviousContainer(self):
        for failure in ("start", "interrupt"):
            with self.subTest(failure=failure):
                result, events = self.exercise(failure)
                self.assertEqual(1, result)
                self.assertEqual("rollback", events[-1])

    def testCheckDoesNotBuildBackUpOrDeploy(self):
        result, events = self.exercise(check=True)
        self.assertEqual(0, result)
        self.assertEqual(["preflight"], events)

    def testRollbackUsesImmutableIdsAcrossHalfCompletedRenames(self):
        class FakeRuntime(deploy.Deployment):
            def __init__(self):
                super().__init__(argparse.Namespace())
                self.record = {"original_id": "old", "candidate_id": "new", "failed": "failed-with-timestamp"}
                self.containers = {"old": {"Id": "old", "Name": "previous-with-timestamp", "State": {"Running": False}},
                                   "new": {"Id": "new", "Name": deploy.LIVE, "State": {"Running": True}}}
                self.verified = False

            def inspect(self, name):
                return copy.deepcopy(self.containers[name])

            def command(self, label, args, **_):
                container = self.containers[args[2] if args[1] != "stop" else args[-1]]
                if args[1] == "stop":
                    container["State"]["Running"] = False
                elif args[1] == "rename":
                    container["Name"] = args[3]
                elif args[1] == "start":
                    container["State"]["Running"] = True

            def wait_ready(self, name):
                self.verified = name == deploy.LIVE

            def save(self, status):
                self.record["status"] = status

        runtime = FakeRuntime()
        runtime.rollback()
        self.assertEqual(deploy.LIVE, runtime.containers["old"]["Name"])
        self.assertTrue(runtime.containers["old"]["State"]["Running"])
        self.assertEqual("failed-with-timestamp", runtime.containers["new"]["Name"])
        self.assertFalse(runtime.containers["new"]["State"]["Running"])
        self.assertTrue(runtime.verified)
        self.assertEqual("failed_rollback_verified", runtime.record["status"])


class BackupTests(unittest.TestCase):
    def exercise(self, folder, dump_status=0, decrypt_status=0):
        class FakeProcess:
            def __init__(self, args, **_):
                self.returncode = dump_status if args[0] == "mariadb-dump" else 0
                self.stdout = io.BytesIO(b"fixture database dump")
                if args[0] == "gpg":
                    Path(args[args.index("--output") + 1]).write_bytes(b"fixture ciphertext")

            def wait(self, **_):
                return self.returncode

            def poll(self):
                return self.returncode

        instance = deploy.Deployment(argparse.Namespace(backup_key_file=Path("/fixture/backup-passphrase")))
        instance.directory = Path(folder)
        instance.work = Path(folder)
        result = argparse.Namespace(returncode=decrypt_status, stdout=b"fixture database dump")
        with patch("deploy.subprocess.Popen", side_effect=FakeProcess), patch("deploy.subprocess.run", return_value=result):
            instance.database_backup()
        return instance

    def testDumpFailureNeverPublishesAnApparentlyValidBackup(self):
        with tempfile.TemporaryDirectory() as folder:
            with self.assertRaises(deploy.DeploymentError):
                self.exercise(folder, dump_status=1)
            self.assertFalse((Path(folder) / "database.sql.gpg").exists())
            self.assertTrue((Path(folder) / "database.sql.gpg.partial").exists())

    def testDecryptFailureNeverPublishesAnApparentlyValidBackup(self):
        with tempfile.TemporaryDirectory() as folder:
            with self.assertRaises(deploy.DeploymentError):
                self.exercise(folder, decrypt_status=1)
            self.assertFalse((Path(folder) / "database.sql.gpg").exists())

    def testSuccessfulBackupIsChecksummedOnlyAfterDecryptVerification(self):
        with tempfile.TemporaryDirectory() as folder:
            instance = self.exercise(folder)
            self.assertTrue(instance.record["database_backup_decryption_verified"])
            self.assertEqual(deploy.digest(Path(folder) / "database.sql.gpg"),
                             instance.record["database_backup_sha256"])
            self.assertFalse((Path(folder) / "database.sql.gpg.partial").exists())


class BudgetPolicyTests(unittest.TestCase):
    def testEffectiveKernelLimitsMustMatchTheSharedBudget(self):
        with tempfile.TemporaryDirectory() as folder:
            budget = build_budget.BuildBudget()
            budget.path = Path(folder)
            for name, value in {"memory.max": str(build_budget.MEMORY_MAX),
                                "memory.high": str(build_budget.MEMORY_HIGH), "memory.swap.max": "0",
                                "pids.max": str(build_budget.TASKS_MAX), "cpu.max": "150000 100000"}.items():
                (budget.path / name).write_text(value)
            budget.verify()
            (budget.path / "memory.max").write_text("max")
            with self.assertRaises((build_budget.BudgetError, ValueError)):
                budget.verify()

    def testAllChildJvmsAndDatabasesGetTheBudgetSettings(self):
        with patch.dict("os.environ", {}, clear=True):
            budget = build_budget.BuildBudget()
            env = budget.environment()
            self.assertEqual(budget.unit, env["HOME_MONITOR_TEST_CGROUP_PARENT"])
            self.assertIn("-Xmx768m", env["JAVA_TOOL_OPTIONS"])
            self.assertIn("-XX:ActiveProcessorCount=2", env["JAVA_TOOL_OPTIONS"])
            self.assertIn("-Xmx384m", env["MAVEN_OPTS"])
            self.assertIn("--slice=" + budget.unit, budget.scope_command(["mvn", "clean", "verify"]))


if __name__ == "__main__":
    unittest.main()
