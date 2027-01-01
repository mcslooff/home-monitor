"use strict";

(() => {
    const root = document.getElementById("passkey-login-controls");
    if (!root) return;
    const start = document.getElementById("passkey-login");
    const cancel = document.getElementById("passkey-login-cancel");
    const status = document.getElementById("passkey-login-status");
    const support = document.getElementById("passkey-login-support");
    const recovery = document.getElementById("passkey-login-recovery");
    const form = document.getElementById("login-form");
    const passwordSubmit = form.querySelector('button[type="submit"]');
    if (!(window.isSecureContext && window.PublicKeyCredential && navigator.credentials
        && typeof navigator.credentials.get === "function")) {
        support.textContent = "Deze browser kan hier geen passkey gebruiken. Meld je aan met je wachtwoord.";
        support.hidden = false;
        return;
    }
    start.disabled = false;
    const token = document.querySelector('meta[name="_csrf"]');
    const header = document.querySelector('meta[name="_csrf_header"]');
    let active = null;
    let automaticAllowed = true;
    let switching = false;
    let submitting = false;
    let needsReload = false;
    let uncertain = false;
    class ServerFailure extends Error {
        constructor(status) {
            super();
            this.status = status;
        }
    }
    class NetworkFailure extends Error {}

    async function post(url, body, signal) {
        const headers = { "Content-Type": "application/json", "Accept": "application/json" };
        if (token && header) headers[header.content] = token.content;
        const network = new AbortController();
        const abort = () => network.abort();
        signal?.addEventListener("abort", abort, { once: true });
        if (signal?.aborted) network.abort();
        const timeout = setTimeout(abort, 15000);
        try {
            let response;
            try {
                response = await fetch(url, { method: "POST", credentials: "same-origin", cache: "no-store",
                    redirect: "error", headers, body: JSON.stringify(body), signal: network.signal });
            } catch {
                throw new NetworkFailure();
            }
            if (!response.ok) throw new ServerFailure(response.status);
            return await response.json();
        } finally {
            clearTimeout(timeout);
            signal?.removeEventListener("abort", abort);
        }
    }

    function decode(text) {
        const base64 = text.replace(/-/g, "+").replace(/_/g, "/");
        return Uint8Array.from(atob(base64 + "=".repeat((4 - base64.length % 4) % 4)), c => c.charCodeAt(0));
    }

    function encode(buffer) {
        let binary = "";
        new Uint8Array(buffer).forEach(value => { binary += String.fromCharCode(value); });
        return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/={1,2}$/, "");
    }

    function requestOptions(options) {
        if (typeof PublicKeyCredential.parseRequestOptionsFromJSON === "function") {
            return PublicKeyCredential.parseRequestOptionsFromJSON(options);
        }
        return { ...options, challenge: decode(options.challenge),
            allowCredentials: (options.allowCredentials || []).map(item => ({ ...item, id: decode(item.id) })) };
    }

    function showRecovery(checkSession = false) {
        recovery.textContent = checkSession ? "Aanmeldstatus controleren" : "Loginpagina opnieuw openen";
        recovery.hidden = false;
    }

    function controls() {
        const completing = active?.completing;
        start.disabled = switching || submitting || needsReload || uncertain
            || Boolean(active && (!active.conditional || completing));
        cancel.hidden = !active || active.conditional;
        cancel.disabled = !active || completing || active.controller.signal.aborted;
        passwordSubmit.disabled = uncertain || submitting || Boolean(completing);
    }

    function stop(reason) {
        if (active) {
            active.reason = reason;
            active.controller.abort();
            controls();
        }
    }

    cancel.addEventListener("click", () => stop("cancel"));
    form.addEventListener("submit", event => {
        if (uncertain || active?.completing) {
            event.preventDefault();
            return;
        }
        automaticAllowed = false;
        submitting = true;
        stop("password");
        controls();
    });
    window.addEventListener("pagehide", () => {
        automaticAllowed = false;
        submitting = true;
        stop("leave");
    });

    start.addEventListener("click", async () => {
        if (switching || submitting || needsReload || uncertain || active?.completing) return;
        automaticAllowed = false;
        switching = true;
        controls();
        try {
            const previous = active;
            stop("switch");
            // Finish cancellation before obtaining another challenge. A late cancel
            // must not erase the next same-session operation.
            if (previous) await previous.done;
            if (!(submitting || needsReload || uncertain)) launch(false);
        } finally {
            switching = false;
            controls();
        }
    });

    function launch(conditional) {
        if (active || submitting || needsReload || uncertain) return;
        const operation = { conditional, controller: new AbortController(), completing: false, reason: "", succeeded: false };
        active = operation;
        operation.done = perform(operation);
    }

    async function perform(operation) {
        const signal = operation.controller.signal;
        // Stop before the server's 120s TTL, including time spent requesting options.
        // No polling or automatic renewal: an explicit click starts fresh options.
        const timeout = setTimeout(() => stop("expired"), 110000);
        recovery.hidden = true;
        controls();
        try {
            if (!operation.conditional) status.textContent = "Aanmelding wordt voorbereid.";
            const query = root.dataset.next ? "?next=" + encodeURIComponent(root.dataset.next) : "";
            const options = await post("/webauthn/authenticate/options" + query, {}, signal);
            if (signal.aborted) return;
            const publicKey = requestOptions(options);
            if (operation.conditional) delete publicKey.allowCredentials;
            else status.textContent = "Volg de aanwijzingen van je browser of apparaat.";
            const credential = await navigator.credentials.get({
                publicKey, signal, ...(operation.conditional ? { mediation: "conditional" } : {})
            });
            if (!credential || signal.aborted) return;
            const response = credential.response;
            operation.completing = true;
            controls();
            status.textContent = "Aanmelding wordt gecontroleerd.";
            const result = await post("/login/webauthn", {
                id: credential.id, rawId: encode(credential.rawId), type: credential.type,
                response: { authenticatorData: encode(response.authenticatorData),
                    clientDataJSON: encode(response.clientDataJSON), signature: encode(response.signature),
                    userHandle: response.userHandle ? encode(response.userHandle) : null },
                clientExtensionResults: credential.getClientExtensionResults()
            }, signal);
            // Only a same-origin GET navigation, never replay a request or form.
            if (typeof result.redirect !== "string") throw new Error("Missing destination");
            const destination = new URL(result.redirect, window.location.origin);
            if (destination.origin !== window.location.origin) throw new Error("Invalid destination");
            operation.succeeded = true;
            window.location.assign(destination.href);
        } catch (failure) {
            if (["switch", "password", "leave"].includes(operation.reason)) {
                return;
            } else if (operation.completing && (!(failure instanceof ServerFailure) || failure.status >= 500)) {
                uncertain = true;
                status.textContent = "Geen bevestiging ontvangen. Controleer eerst of je bent aangemeld.";
                showRecovery(true);
            } else if (operation.reason === "cancel") {
                status.textContent = "Passkeyaanmelding geannuleerd. Je kunt je wachtwoord gebruiken.";
            } else if (operation.reason === "expired") {
                status.textContent = "Het passkeyverzoek is verlopen. Gebruik de passkeyknop of je wachtwoord.";
            } else if (failure instanceof NetworkFailure) {
                status.textContent = "Geen verbinding of geen tijdig antwoord van de server. Probeer het later opnieuw.";
                showRecovery();
            } else if (failure instanceof ServerFailure) {
                if (failure.status >= 500) {
                    status.textContent = "Aanmelden met passkey is tijdelijk niet beschikbaar. Probeer het later opnieuw.";
                } else if (failure.status === 401) {
                    status.textContent = "Aanmelden met passkey is niet gelukt. Probeer opnieuw of gebruik je wachtwoord.";
                } else {
                    status.textContent = "Het passkeyverzoek is niet meer geldig. Open de loginpagina opnieuw.";
                    showRecovery();
                }
            } else if (operation.conditional) {
                // Unsupported/refused passive autofill is not a failed password login.
                // Keep both explicit methods available without an unsolicited prompt.
                return;
            } else if (failure.name === "NotAllowedError" || failure.name === "AbortError") {
                status.textContent = "Passkeyaanmelding geannuleerd of verlopen. Probeer opnieuw of gebruik je wachtwoord.";
            } else if (failure.name === "NotSupportedError" || failure.name === "SecurityError") {
                status.textContent = "Je apparaat kan hier geen passkey gebruiken. Gebruik je wachtwoord.";
            } else {
                status.textContent = "Passkeyaanmelding is niet gelukt. Open de loginpagina opnieuw.";
                showRecovery();
            }
        } finally {
            clearTimeout(timeout);
            if (!operation.succeeded && !operation.completing && !["password", "leave"].includes(operation.reason)) {
                try {
                    await post("/webauthn/authenticate/cancel", {});
                } catch {
                    // The server TTL remains authoritative. Do not start a new
                    // challenge while an unconfirmed cancel might still arrive.
                    needsReload = true;
                    if (!submitting) showRecovery();
                }
            }
            if (operation.succeeded) submitting = true;
            active = null;
            controls();
        }
    }

    async function prepareAutofill() {
        try {
            const supported = typeof PublicKeyCredential.getClientCapabilities === "function"
                ? (await PublicKeyCredential.getClientCapabilities()).conditionalGet
                : typeof PublicKeyCredential.isConditionalMediationAvailable === "function"
                    && await PublicKeyCredential.isConditionalMediationAvailable();
            if (supported && automaticAllowed && !active && !submitting) launch(true);
        } catch {
            // Feature detection is only a progressive enhancement, not account discovery.
        }
    }
    // Optional autofill handles detection failures internally; do not delay explicit login.
    void prepareAutofill();
})();
