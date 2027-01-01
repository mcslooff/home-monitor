"use strict";

// Decide from the entire PR/push diff. Uncertainty must never skip a build.
const fs = require("node:fs");
const { execFileSync } = require("node:child_process");

function requiresBuild(eventName, event, git) {
    let base, head;
    if (eventName === "pull_request") {
        head = event.pull_request.head.sha;
        base = git(["merge-base", event.pull_request.base.sha, head]).toString().trim();
    } else if (eventName === "push") {
        ({ before: base, after: head } = event);
        if (!base || !head) throw new Error("Missing push revision");
        if (/^0+$/.test(base)) {
            base = git(["merge-base", `refs/remotes/origin/${event.repository.default_branch}`, head]).toString().trim();
        }
    } else {
        return true;
    }
    if (!base || !head) throw new Error("Missing comparison revision");
    // Disabling rename detection keeps deleted source paths visible when moved to docs.
    const paths = git(["diff", "--no-renames", "--name-only", "-z", base, head])
        .toString("utf8").split("\0").filter(Boolean);
    return paths.length === 0 || paths.some(file => !file.endsWith(".md") && !file.startsWith("docs/"));
}

function main(env = process.env, git = args => execFileSync("git", args)) {
    let required = true;
    try {
        required = requiresBuild(env.GITHUB_EVENT_NAME,
            JSON.parse(fs.readFileSync(env.GITHUB_EVENT_PATH, "utf8")), git);
    } catch {
        // Missing history, malformed payloads and Git failures all require verification.
    }
    fs.appendFileSync(env.GITHUB_OUTPUT, `build_required=${required}\n`);
    console.log(required ? "Build required" : "Documentation only: build not required");
    return required;
}

module.exports = { requiresBuild, main };
if (require.main === module) main();
