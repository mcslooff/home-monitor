"use strict";

const fs = require("node:fs");

module.exports = async function convert(v8toIstanbul, source, functions) {
    const converter = v8toIstanbul(source, 0);
    await converter.load();
    // A counter flush can contain only callbacks called since the previous flush.
    // v8-to-istanbul otherwise initializes unmentioned lines to one. Start at
    // zero so only actual recorded V8 ranges can contribute positive hits.
    converter.applyCoverage([{
        functionName: "", isBlockCoverage: false,
        ranges: [{ startOffset: 0, endOffset: fs.readFileSync(source, "utf8").length, count: 0 }]
    }]);
    converter.applyCoverage(functions);
    return converter.toIstanbul();
};
