"""Local regression checks for change detection and coverage artifact contracts."""

import importlib.util
import json
import os
import re
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

SPEC = importlib.util.spec_from_file_location(
    "ci_changes", Path(__file__).with_name("ci-changes.py")
)
CI = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(CI)


class CiChangesTest(unittest.TestCase):
    def test_push_paths(self):
        cases = [
            (b"README.md\0", False),
            (b"docs/contract.md\0docs/diagram.svg\0", False),
            (b"src/main/java/App.java\0README.md\0", True),
            (b"src/test/java/AppTest.java\0", True),
            (b"src/main/resources/application.yml\0", True),
            (b"pom.xml\0", True),
            (b"config/checkstyle.xml\0", True),
            (b".github/workflows/maven.yml\0", True),
            (b".github/scripts/ci-changes.py\0", True),
            (b"Dockerfile\0", True),
            (b"unknown-file\0", True),
            (b"", True),
        ]
        for paths, expected in cases:
            with self.subTest(paths=paths):
                result = CI.requires_build(
                    "push", {"before": "a", "after": "b"}, lambda args: paths
                )
                self.assertEqual(expected, result)

    def test_new_branch_compares_to_default_branch(self):
        calls = []

        def git(args):
            calls.append(args)
            return b"base\n" if args[0] == "merge-base" else b"README.md\0"

        self.assertFalse(CI.requires_build(
            "push",
            {"before": "0" * 40, "after": "head", "repository": {"default_branch": "main"}},
            git,
        ))
        self.assertEqual(["merge-base", "refs/remotes/origin/main", "head"], calls[0])

    def test_git_failure_requires_build(self):
        with tempfile.TemporaryDirectory(prefix="ci-changes-") as directory:
            event_path = Path(directory) / "event.json"
            output_path = Path(directory) / "output"
            event_path.write_text(json.dumps({"before": "a", "after": "b"}))
            with patch.dict(os.environ, {
                "GITHUB_EVENT_PATH": str(event_path),
                "GITHUB_OUTPUT": str(output_path),
                "GITHUB_EVENT_NAME": "push",
            }), patch.object(CI.subprocess, "check_output",
                             side_effect=subprocess.CalledProcessError(1, "git")):
                CI.main()
            self.assertEqual("build_required=true\n", output_path.read_text())

    def test_pr_uses_entire_branch_diff_and_counts_renamed_code(self):
        with tempfile.TemporaryDirectory(prefix="ci-changes-") as directory:
            def git(*args):
                return subprocess.check_output(["git", "-C", directory, *args])

            def commit(message):
                git("add", ".")
                git("-c", "user.name=CI test", "-c", "user.email=ci@example.invalid",
                    "commit", "-qm", message)
                return git("rev-parse", "HEAD").decode().strip()

            git("init", "-q")
            root = Path(directory)
            (root / "App.java").write_text("class App {}\n")
            base = commit("base")
            (root / "App.java").write_text("class App { int value; }\n")
            commit("source change")
            (root / "README.md").write_text("Documentation\n")
            head = commit("docs after source change")
            event = {"pull_request": {"base": {"sha": base}, "head": {"sha": head}}}
            self.assertTrue(CI.requires_build("pull_request", event, lambda args: git(*args)))

            (root / "App.java").rename(root / "App.md")
            renamed = commit("move code to documentation path")
            self.assertTrue(CI.requires_build(
                "push", {"before": head, "after": renamed}, lambda args: git(*args)
            ))
            (root / "README.md").write_text("Updated documentation\n")
            docs = commit("documentation only")
            self.assertFalse(CI.requires_build(
                "push", {"before": renamed, "after": docs}, lambda args: git(*args)
            ))
            docs_pr = {"pull_request": {
                "base": {"sha": renamed}, "head": {"sha": docs}
            }}
            self.assertFalse(CI.requires_build(
                "pull_request", docs_pr, lambda args: git(*args)
            ))


class CoverageArtifactContractTest(unittest.TestCase):
    root = Path(__file__).resolve().parents[2]

    def artifact_step(self, name):
        workflow = (self.root / ".github/workflows/maven.yml").read_text()
        steps = re.split(r"(?m)^    - ", workflow)
        matches = [
            step for step in steps
            if re.search(rf"(?m)^        name: {re.escape(name)}$", step)
        ]
        self.assertEqual(1, len(matches), f"Expected exactly one {name} artifact")
        return matches[0]

    def test_java_coverage_artifact_keeps_existing_consumer_root(self):
        # Adding sibling paths changes upload-artifact's common root and breaks
        # the default-branch workflow_run consumer, even when Maven stays green.
        self.assertRegex(self.artifact_step("coverage"),
                         r"(?m)^        path: target/site/$")
        consumer = (self.root / ".github/workflows/coverage-report.yml").read_text()
        self.assertIn("const file = 'coverage-data/coverage-summary.json';", consumer)
        producer = (self.root / ".github/scripts/coverage-summary.py").read_text()
        self.assertIn('Path("target/site/coverage-summary.json")', producer)

    def test_browser_coverage_uses_separate_artifact(self):
        step = self.artifact_step("javascript-coverage")
        self.assertIn("target/js-coverage/lcov.info", step)
        self.assertIn("target/js-coverage/coverage-summary.json", step)
        self.assertNotIn("target/site/", step)


if __name__ == "__main__":
    unittest.main()
