"use strict";

// UI lifecycle only: no authenticator responses, credentials or network requests.
// Run the actual production script, keeping test hooks out of the application.
const fs = require("node:fs");
const path = require("node:path");
const vm = require("node:vm");
const assert = require("node:assert/strict");
const source = fs.readFileSync(path.resolve(__dirname, "../../src/main/resources/static/admin/passkey-login.js"), "utf8");

function deferred() {
    let resolve;
    const promise = new Promise(done => { resolve = done; });
    return { promise, resolve };
}

async function settle() {
    for (let turn = 0; turn < 40; turn++) await Promise.resolve();
}

function fixture({ capability = true, cancellation } = {}) {
    const elements = new Map();
    const requests = [];
    const gets = [];
    const timers = new Map();
    function element(id) {
        if (!elements.has(id)) elements.set(id, {
            disabled: false, hidden: false, textContent: "", dataset: {}, listeners: {},
            addEventListener(name, callback) { this.listeners[name] = callback; }
        });
        return elements.get(id);
    }
    element("passkey-login-controls").dataset.next = "/dashboard/weather";
    element("passkey-login-recovery").hidden = true;
    element("login-form").querySelector = () => element("submit");
    const publicKeyCredential = { getClientCapabilities: async () => ({ conditionalGet: await capability }) };
    const context = {
        AbortController, URL, Uint8Array, atob, btoa,
        PublicKeyCredential: publicKeyCredential,
        navigator: { credentials: { get(options) {
            gets.push(options);
            return new Promise((resolve, reject) => {
                options.signal.addEventListener("abort",
                    () => reject(Object.assign(new Error(), { name: "AbortError" })), { once: true });
            });
        } } },
        document: {
            getElementById: element,
            querySelector: () => ({ content: "fixed-ui-fixture" })
        },
        window: { isSecureContext: true, PublicKeyCredential: publicKeyCredential,
            location: { origin: "https://example.test", assign() { throw new Error("UI-only fixture must not authenticate"); } },
            addEventListener() {} },
        setTimeout(callback, delay) {
            const id = {};
            timers.set(id, { callback, delay });
            return id;
        },
        clearTimeout(id) { timers.delete(id); },
        async fetch(url) {
            requests.push(url);
            if (url.endsWith("/cancel") && cancellation) await cancellation();
            return { ok: true, status: 200, json: async () => url.includes("/options")
                ? { challenge: "AA", allowCredentials: [] } : {} };
        }
    };
    vm.runInNewContext(source, context);
    return { element, requests, gets, timers };
}

function optionsCount(f) {
    return f.requests.filter(url => url.includes("/options")).length;
}

(async () => {
    {
        const f = fixture();
        await settle();
        assert.equal(optionsCount(f), 1);
        assert.equal(f.gets[0].mediation, "conditional");
        assert.equal(f.gets[0].publicKey.allowCredentials, undefined);
        assert.equal(f.element("passkey-login").disabled, false);
        assert.equal(f.element("passkey-login-cancel").hidden, true);
        assert.equal(f.element("submit").disabled, false);
        const expiry = [...f.timers.values()].find(timer => timer.delay === 110000);
        expiry.callback();
        await settle();
        assert.equal(optionsCount(f), 1, "Expiry must not renew automatically");
        assert.match(f.element("passkey-login-status").textContent, /verlopen/);
        await f.element("passkey-login").listeners.click();
        await settle();
        assert.equal(optionsCount(f), 2);
        assert.equal(f.gets[1].mediation, undefined);
        assert.equal(f.element("passkey-login-cancel").hidden, false);
        f.element("passkey-login-cancel").listeners.click();
        await settle();
        assert.equal(f.element("passkey-login-cancel").hidden, true);
        assert.equal(f.element("passkey-login").disabled, false);
    }
    {
        const cancel = deferred();
        const f = fixture({ cancellation: () => cancel.promise });
        await settle();
        const switching = f.element("passkey-login").listeners.click();
        await settle();
        assert.equal(optionsCount(f), 1, "Wait for cancel before creating fresh options");
        cancel.resolve();
        await switching;
        await settle();
        assert.equal(optionsCount(f), 2);
        assert.deepEqual(f.requests.map(url => url.includes("/options") ? "options" : "cancel"),
            ["options", "cancel", "options"]);
    }
    {
        const support = deferred();
        const f = fixture({ capability: support.promise });
        await f.element("passkey-login").listeners.click();
        support.resolve(true);
        await settle();
        assert.equal(optionsCount(f), 1, "Late feature detection must not replace an explicit operation");
        assert.equal(f.gets[0].mediation, undefined);
    }
    {
        const f = fixture();
        await settle();
        let prevented = false;
        f.element("login-form").listeners.submit({ preventDefault() { prevented = true; } });
        await settle();
        assert.equal(prevented, false);
        assert.equal(f.gets[0].signal.aborted, true);
        assert.equal(f.requests.length, 1, "Password auth resets server state; no late cancel may race its response");
    }
    {
        const f = fixture({ cancellation: async () => { throw new Error("UI network unavailable"); } });
        await settle();
        await f.element("passkey-login").listeners.click();
        await settle();
        assert.equal(optionsCount(f), 1, "Unconfirmed cancel must not be followed by new options");
        assert.equal(f.element("passkey-login").disabled, true);
        assert.equal(f.element("submit").disabled, false);
        assert.equal(f.element("passkey-login-recovery").hidden, false);
    }
    {
        const f = fixture({ capability: false });
        await settle();
        assert.equal(f.requests.length, 0);
        assert.equal(f.element("submit").disabled, false);
        await f.element("passkey-login").listeners.click();
        await settle();
        assert.equal(optionsCount(f), 1);
        assert.equal(f.gets[0].mediation, undefined);
    }
    {
        const f = fixture({ capability: Promise.reject(new Error("Capability detection unavailable")) });
        await settle();
        assert.equal(f.requests.length, 0, "Failed detection must not start passive authentication");
        assert.equal(f.element("submit").disabled, false);
        assert.equal(f.element("passkey-login").disabled, false);
        assert.equal(f.element("passkey-login-status").textContent, "");
        await f.element("passkey-login").listeners.click();
        await settle();
        assert.equal(optionsCount(f), 1, "Explicit login stays usable after failed detection");
        assert.equal(f.gets[0].mediation, undefined);
        f.element("passkey-login-cancel").listeners.click();
        await settle();
    }
    console.log("Login UI lifecycle: passive/explicit switching, expiry, no renewal, late capability, password and failed cancel verified.");
})().catch(error => {
    console.error(error);
    process.exitCode = 1;
});
