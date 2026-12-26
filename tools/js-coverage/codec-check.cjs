"use strict";

// Exercise the actual two private codec functions, without executing UI requests,
// exposing test hooks in production, or importing this result as browser coverage.
const fs = require("node:fs");
const path = require("node:path");
for (const name of ["passkeys.js", "passkey-login.js"]) {
    const source = fs.readFileSync(path.resolve(__dirname, "../../src/main/resources/static/admin", name), "utf8");
    const functions = ["encode", "decode"].map(name => {
        const declaration = source.match(new RegExp("    function " + name + "\\([^]*?\\n    }"));
        if (!declaration) throw new Error("Codec declaration not found");
        return Function("return (" + declaration[0] + ");")();
    });
    const [encode, decode] = functions;
    for (let length = 0; length <= 64; length++) {
        const input = Uint8Array.from({ length }, (_, index) => (index * 127 + 251) % 256);
        const encoded = encode(input.buffer);
        if (encoded !== Buffer.from(input).toString("base64url")) throw new Error("Base64url encoding differs");
        if (!Buffer.from(decode(encoded)).equals(Buffer.from(input))) throw new Error("Base64url roundtrip differs");
    }
}
console.log("Both production Base64url codecs roundtrip lengths 0–64, including zero/one/two padding characters.");
