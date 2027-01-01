"use strict";

// Maven supplies both executables: never resolve npm or Node through PATH/NVM.
const fs = require("node:fs");
const path = require("node:path");
const { execFileSync } = require("node:child_process");
const root = path.resolve(__dirname, "../..");
const packages = path.join(root, "target/js-tools");
const npmCli = process.argv[2];
if (!npmCli || !fs.existsSync(npmCli)) throw new Error("Maven-managed npm CLI is missing");
fs.mkdirSync(packages, { recursive: true });
for (const name of ["package.json", "package-lock.json"]) {
    fs.copyFileSync(path.join(__dirname, name), path.join(packages, name));
}
execFileSync(process.execPath, [npmCli, "ci", "--prefix", packages, "--ignore-scripts", "--no-audit", "--no-fund"],
    { stdio: "inherit" });
