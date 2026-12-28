"use strict";

(() => {
    const root = document.getElementById("passkey-login-controls");
    if (!root) return;
    const start = document.getElementById("passkey-login");
    const cancel = document.getElementById("passkey-login-cancel");
    const status = document.getElementById("passkey-login-status");
    const support = document.getElementById("passkey-login-support");
    if (!(window.isSecureContext && window.PublicKeyCredential && navigator.credentials
        && typeof navigator.credentials.get === "function")) {
        support.textContent = "Deze browser kan hier geen passkey gebruiken. Meld je aan met je wachtwoord.";
        return;
    }
    support.textContent = "Kies zelf wanneer je met een bestaande passkey wilt aanmelden.";
    start.disabled = false;
    const token = document.querySelector('meta[name="_csrf"]');
    const header = document.querySelector('meta[name="_csrf_header"]');
    let active = null;
    let cancelled = false;
    class ServerFailure extends Error {}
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
            const data = await response.json();
            if (!response.ok) throw new ServerFailure(data.message || "Open de loginpagina opnieuw of gebruik je wachtwoord.");
            return data;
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

    function abandon() {
        cancelled = true;
        active?.abort();
        // Best effort only; server-side TTL and single use remain authoritative.
        post("/webauthn/authenticate/cancel", {}).catch(() => {});
    }

    cancel.addEventListener("click", abandon);
    document.querySelector('form[action$="/login"]')?.addEventListener("submit", () => {
        if (active) abandon();
    });

    start.addEventListener("click", async () => {
        if (active) return;
        active = new AbortController();
        const signal = active.signal;
        cancelled = false;
        start.disabled = true;
        cancel.disabled = false;
        const timeout = setTimeout(() => active?.abort(), 120000);
        let completing = false;
        try {
            status.textContent = "Aanmelding wordt voorbereid.";
            const query = root.dataset.next ? "?next=" + encodeURIComponent(root.dataset.next) : "";
            const options = await post("/webauthn/authenticate/options" + query, {}, signal);
            if (signal.aborted) return;
            status.textContent = "Volg de aanwijzingen van je authenticator; je kunt annuleren.";
            const credential = await navigator.credentials.get({ publicKey: requestOptions(options), signal });
            if (!credential || signal.aborted) return;
            const response = credential.response;
            completing = true;
            cancel.disabled = true;
            status.textContent = "Aanmelding wordt gecontroleerd.";
            const result = await post("/login/webauthn", {
                id: credential.id, rawId: encode(credential.rawId), type: credential.type,
                response: { authenticatorData: encode(response.authenticatorData),
                    clientDataJSON: encode(response.clientDataJSON), signature: encode(response.signature),
                    userHandle: response.userHandle ? encode(response.userHandle) : null },
                clientExtensionResults: credential.getClientExtensionResults()
            }, signal);
            // Only a same-origin GET navigation, never replay a request or form.
            const destination = new URL(result.redirect, window.location.origin);
            if (destination.origin !== window.location.origin) throw new Error("Invalid destination");
            window.location.assign(destination.href);
        } catch (failure) {
            if (completing && !(failure instanceof ServerFailure)) {
                status.textContent = "Geen bevestiging ontvangen. Open de loginpagina opnieuw om je sessie te controleren. Herhaal niet automatisch.";
            } else if (cancelled) {
                status.textContent = "Passkeyaanmelding geannuleerd of verlopen. Je kunt je wachtwoord gebruiken.";
            } else if (failure instanceof NetworkFailure) {
                status.textContent = "Geen verbinding of geen tijdig antwoord van de server. Gebruik je wachtwoord en probeer later bewust opnieuw.";
            } else if (failure.name === "NotAllowedError") {
                status.textContent = "De browser heeft de passkeyaanmelding niet toegestaan of het verzoek is verlopen. "
                    + "Controleer of HTTPS zonder certificaatwaarschuwing opent en je passkeyprovider beschikbaar is. "
                    + "Je kunt je wachtwoord gebruiken.";
            } else if (failure.name === "AbortError") {
                status.textContent = "Het aanmeldverzoek is afgebroken of verlopen. Je kunt je wachtwoord gebruiken.";
            } else if (failure.name === "NotSupportedError" || failure.name === "SecurityError") {
                status.textContent = "De browser of authenticator kan hier niet aanmelden. "
                    + "Controleer de vertrouwde HTTPS-verbinding en gebruik je wachtwoord.";
            } else {
                status.textContent = failure instanceof ServerFailure ? failure.message
                    : "Passkeyaanmelding is niet gelukt. Open de loginpagina opnieuw of gebruik je wachtwoord.";
            }
        } finally {
            clearTimeout(timeout);
            active = null;
            start.disabled = false;
            cancel.disabled = true;
        }
    });
})();
