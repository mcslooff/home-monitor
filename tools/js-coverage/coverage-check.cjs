"use strict";

const fs = require("node:fs");
const path = require("node:path");
const convert = require("./convert.cjs");

module.exports = async function check(v8toIstanbul, createCoverageMap, directory) {
    const source = [
        "function unused() {",
        "  return 7;",
        "}",
        "function used() {",
        "  return 9;",
        "}",
        "used();",
        ""
    ].join("\n");
    const fixture = path.join(directory, "converter-fixture.js");
    fs.mkdirSync(directory, { recursive: true });
    fs.writeFileSync(fixture, source);
    try {
        const range = (name, count) => {
            const startOffset = source.indexOf("function " + name);
            return { functionName: name, isBlockCoverage: true,
                ranges: [{ startOffset, endOffset: source.indexOf("}", startOffset) + 1, count }] };
        };
        const initial = [{ functionName: "", isBlockCoverage: true,
            ranges: [{ startOffset: 0, endOffset: source.length, count: 1 }] },
        range("unused", 0), range("used", 1)];
        const map = createCoverageMap(await convert(v8toIstanbul, fixture, initial));
        // A later partial flush must not invent hits for the unused function.
        map.merge(await convert(v8toIstanbul, fixture, [range("used", 2)]));
        const lines = map.fileCoverageFor(fixture).getLineCoverage();
        if (lines[2] !== 0 || lines[5] !== 3 || lines[7] !== 1) {
            throw new Error("Coverage conversion invented or lost line hits");
        }
        console.log("Coverage converter regression: unused lines remain zero across partial counter flushes.");
    } finally {
        fs.unlinkSync(fixture);
    }
};
