"use strict";

const assert = require("node:assert/strict");
const { test } = require("node:test");
const fs = require("node:fs");
const os = require("node:os");
const path = require("node:path");
const { execFileSync } = require("node:child_process");
const { requiresBuild, main } = require("./ci-changes.cjs");
const root = path.resolve(__dirname, "../..");

test("push paths keep source, configuration, deletes and unknown changes build-relevant", () => {
    for (const [paths, expected] of [
        ["README.md\0", false], ["docs/contract.md\0docs/diagram.svg\0", false],
        ["src/main/java/App.java\0README.md\0", true], ["src/test/java/AppTest.java\0", true],
        ["src/main/resources/application.yml\0", true], ["pom.xml\0", true],
        ["config/checkstyle.xml\0", true], [".github/workflows/maven.yml\0", true],
        [".github/scripts/ci-changes.cjs\0", true], ["Dockerfile\0", true],
        ["unknown-file\0", true], ["", true]
    ]) {
        assert.equal(requiresBuild("push", { before: "a", after: "b" }, () => Buffer.from(paths)), expected, paths);
    }
});

test("new branches compare with the default branch", () => {
    const calls = [];
    assert.equal(requiresBuild("push", {
        before: "0".repeat(40), after: "head", repository: { default_branch: "main" }
    }, args => {
        calls.push(args);
        return Buffer.from(args[0] === "merge-base" ? "base\n" : "README.md\0");
    }), false);
    assert.deepEqual(calls[0], ["merge-base", "refs/remotes/origin/main", "head"]);
});

test("uncertain events, payloads and Git failures fail open to a build", () => {
    const directory = fs.mkdtempSync(path.join(os.tmpdir(), "home-monitor-ci-"));
    try {
        const event = path.join(directory, "event.json"), output = path.join(directory, "output");
        const env = { GITHUB_EVENT_NAME: "push", GITHUB_EVENT_PATH: event, GITHUB_OUTPUT: output };
        fs.writeFileSync(event, JSON.stringify({ before: "a", after: "b" }));
        assert.equal(main(env, () => { throw new Error("Git unavailable"); }), true);
        assert.equal(fs.readFileSync(output, "utf8"), "build_required=true\n");
        fs.writeFileSync(event, "invalid JSON");
        assert.equal(main(env), true);
        fs.writeFileSync(event, "{}");
        assert.equal(main(env), true);
        assert.equal(requiresBuild("workflow_dispatch", {}, () => { throw new Error("Not needed"); }), true);
    } finally {
        fs.rmSync(directory, { recursive: true, force: true });
    }
});

test("real Git: entire PR diff, renamed/deleted code and docs-only PRs", () => {
    const directory = fs.mkdtempSync(path.join(os.tmpdir(), "home-monitor-ci-git-"));
    const git = args => execFileSync("git", args, { cwd: directory });
    const commit = message => {
        git(["add", "."]);
        git(["-c", "user.name=CI test", "-c", "user.email=ci@example.invalid", "commit", "-qm", message]);
        return git(["rev-parse", "HEAD"]).toString().trim();
    };
    const pr = (base, head) => ({ pull_request: { base: { sha: base }, head: { sha: head } } });
    try {
        git(["init", "-q"]);
        fs.writeFileSync(path.join(directory, "App.java"), "class App {}\n");
        const base = commit("base");
        fs.writeFileSync(path.join(directory, "App.java"), "class App { int value; }\n");
        commit("source");
        fs.writeFileSync(path.join(directory, "README.md"), "Documentation\n");
        const head = commit("docs after source");
        assert.equal(requiresBuild("pull_request", pr(base, head), git), true);
        fs.renameSync(path.join(directory, "App.java"), path.join(directory, "App.md"));
        const renamed = commit("move code to docs path");
        assert.equal(requiresBuild("push", { before: head, after: renamed }, git), true);
        fs.writeFileSync(path.join(directory, "README.md"), "Updated documentation\n");
        const docs = commit("docs only");
        assert.equal(requiresBuild("push", { before: renamed, after: docs }, git), false);
        assert.equal(requiresBuild("pull_request", pr(renamed, docs), git), false);
        fs.writeFileSync(path.join(directory, "Deleted.java"), "class Deleted {}\n");
        const added = commit("add code");
        fs.unlinkSync(path.join(directory, "Deleted.java"));
        const deleted = commit("delete code");
        assert.equal(requiresBuild("push", { before: added, after: deleted }, git), true);
    } finally {
        fs.rmSync(directory, { recursive: true, force: true });
    }
});

function artifactStep(name) {
    const workflow = fs.readFileSync(path.join(root, ".github/workflows/maven.yml"), "utf8");
    const matches = workflow.split(/^    - /m).filter(step => step.includes(`        name: ${name}\n`));
    assert.equal(matches.length, 1, `Expected exactly one ${name} artifact`);
    return matches[0];
}

test("Java coverage keeps the existing consumer root and Maven summary contract", () => {
    assert.match(artifactStep("coverage"), /^        path: target\/site\/$/m);
    const consumer = fs.readFileSync(path.join(root, ".github/workflows/coverage-report.yml"), "utf8");
    assert.ok(consumer.includes("const file = 'coverage-data/coverage-summary.json';"));
    const pom = fs.readFileSync(path.join(root, "pom.xml"), "utf8");
    assert.ok(pom.includes("${project.build.directory}/site/coverage-summary.json"));
    assert.ok(pom.includes("nl.tufa.poc.bme680.build.CoverageSummary"));
});

test("browser coverage uses its own artifact, not a sibling of the Java root", () => {
    const step = artifactStep("javascript-coverage");
    assert.ok(step.includes("target/js-coverage/lcov.info"));
    assert.ok(step.includes("target/js-coverage/coverage-summary.json"));
    assert.ok(!step.includes("target/site/"));
});
