"use strict";

const fs = require("node:fs");
const path = require("node:path");
const crypto = require("node:crypto");
const { execFileSync } = require("node:child_process");
const root = path.resolve(__dirname, "../..");
for (const name of ["lcov.info", "coverage-summary.json"]) {
    const previous = path.join(root, "target/js-coverage", name);
    if (fs.existsSync(previous)) fs.unlinkSync(previous);
}
execFileSync(process.execPath, [path.join(__dirname, "codec-check.cjs")], { stdio: "inherit" });
execFileSync(process.execPath, [path.join(__dirname, "login-check.cjs")], { stdio: "inherit" });
const packages = path.join(root, "target/js-tools");
fs.mkdirSync(packages, { recursive: true });
for (const name of ["package.json", "package-lock.json"]) {
    fs.copyFileSync(path.join(__dirname, name), path.join(packages, name));
}
execFileSync("npm", ["ci", "--prefix", packages, "--ignore-scripts", "--no-audit", "--no-fund"], { stdio: "inherit" });
const dependency = name => require(path.join(packages, "node_modules", name));
const v8toIstanbul = dependency("v8-to-istanbul");
const { createCoverageMap } = dependency("istanbul-lib-coverage");
const { createContext } = dependency("istanbul-lib-report");
const reports = dependency("istanbul-reports");
const convert = require("./convert.cjs");
const allowed = new Set(["admin.js", "dashboard.js", "history.js", "passkeys.js", "passkey-login.js"]);

(async () => {
    await require("./coverage-check.cjs")(v8toIstanbul, createCoverageMap, path.join(root, "target/js-coverage/check"));
    const coverageMap = createCoverageMap({});
    const seen = new Set();
    const input = path.join(root, "target/js-coverage/raw");
    for (const name of fs.readdirSync(input).filter(name => name.endsWith(".json"))) {
        const record = JSON.parse(fs.readFileSync(path.join(input, name), "utf8"));
        if (!allowed.has(record.file)) throw new Error("Unexpected coverage source");
        const source = path.join(root, "src/main/resources/static/admin", record.file);
        const hash = crypto.createHash("sha256").update(fs.readFileSync(source)).digest("hex");
        if (hash !== record.sha256) throw new Error("Coverage source does not match the tested asset");
        coverageMap.merge(await convert(v8toIstanbul, source, record.functions));
        seen.add(record.file);
    }
    if (seen.size !== allowed.size) throw new Error("The full browser suite must exercise all five production scripts");
    const output = path.join(root, "target/js-coverage");
    const context = createContext({ dir: output, coverageMap });
    reports.create("lcovonly").execute(context);
    reports.create("json-summary").execute(context);
    // The scanner runs inside /usr/src, not at the host checkout's absolute path.
    const lcov = path.join(output, "lcov.info");
    fs.writeFileSync(lcov, fs.readFileSync(lcov, "utf8").replace(/^SF:(.+)$/gm, (_, file) =>
        "SF:" + path.relative(root, path.resolve(root, file)).split(path.sep).join("/")));
    console.log("Browser JavaScript coverage: all five assets, source-verified V8 ranges, LCOV generated.");
})().catch(failure => {
    console.error("Browser JavaScript coverage reporting failed; no partial report is accepted: " + failure.message);
    process.exitCode = 1;
});
