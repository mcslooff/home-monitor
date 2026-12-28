"use strict";

(() => {
    const root = document.getElementById("passkey-controls");
    if (!root) return;
    const support = document.getElementById("passkey-support");
    const status = document.getElementById("passkey-status");
    const supported = window.isSecureContext && window.PublicKeyCredential
        && navigator.credentials && typeof navigator.credentials.create === "function";
    if (!supported) {
        support.textContent = "Deze browser kan hier geen passkey registreren. Gebruik je bestaande wachtwoordlogin.";
        return;
    }
    support.textContent = "Passkeyregistratie is beschikbaar. Kies zelf wanneer je een passkey toevoegt.";
    root.querySelectorAll("[data-passkey-enable]").forEach(input => { input.disabled = false; });
    const token = document.querySelector('meta[name="_csrf"]');
    const header = document.querySelector('meta[name="_csrf_header"]');
    let active = null;
    let busy = false;
    let manuallyCancelled = false;
    class ServerFailure extends Error {}
    class NetworkFailure extends Error {}

    async function post(url, body) {
        const headers = { "Content-Type": "application/json", "Accept": "application/json" };
        if (token && header) headers[header.content] = token.content;
        const network = new AbortController();
        const timeout = setTimeout(() => network.abort(), 15000);
        try {
            let response;
            try {
                response = await fetch(url, {
                    method: "POST", credentials: "same-origin", cache: "no-store", redirect: "error",
                    headers, body: JSON.stringify(body), signal: network.signal
                });
            } catch {
                throw new NetworkFailure();
            }
            const data = await response.json();
            if (!response.ok) throw new ServerFailure(data.message || "Het verzoek kon niet worden bevestigd. Open het overzicht opnieuw.");
            return data;
        } finally {
            clearTimeout(timeout);
        }
    }

    function decode(text) {
        const base64 = text.replace(/-/g, "+").replace(/_/g, "/");
        const padded = base64 + "=".repeat((4 - base64.length % 4) % 4);
        return Uint8Array.from(atob(padded), character => character.charCodeAt(0));
    }

    function encode(buffer) {
        const bytes = new Uint8Array(buffer);
        let binary = "";
        bytes.forEach(value => { binary += String.fromCharCode(value); });
        return btoa(binary).replace(/\+/g, "-").replace(/\//g, "_").replace(/={1,2}$/, "");
    }

    function creationOptions(options) {
        if (typeof PublicKeyCredential.parseCreationOptionsFromJSON === "function") {
            return PublicKeyCredential.parseCreationOptionsFromJSON(options);
        }
        return { ...options, challenge: decode(options.challenge),
            user: { ...options.user, id: decode(options.user.id) },
            excludeCredentials: (options.excludeCredentials || []).map(item => ({ ...item, id: decode(item.id) })) };
    }

    function setBusy(value) {
        busy = value;
        root.querySelectorAll("[data-passkey-enable]").forEach(input => { input.disabled = value; });
        const cancel = document.getElementById("passkey-cancel");
        if (cancel) cancel.disabled = !value || !active;
    }

    document.getElementById("passkey-confirm").addEventListener("submit", async event => {
        event.preventDefault();
        if (busy) return;
        const input = document.getElementById("passkey-password");
        const password = input.value;
        input.value = "";
        setBusy(true);
        try {
            await post(event.currentTarget.action, { password });
            window.location.reload();
        } catch (failure) {
            status.textContent = failure instanceof NetworkFailure
                ? "Geen verbinding of geen tijdig antwoord van de server. Je wachtwoord is niet bewaard; probeer later bewust opnieuw."
                : failure instanceof ServerFailure ? failure.message
                : "Bevestiging niet ontvangen. Open het overzicht opnieuw; je wachtwoord is niet bewaard.";
        } finally {
            setBusy(false);
        }
    });

    const form = document.getElementById("passkey-register");
    if (!form) return;
    document.getElementById("passkey-cancel").addEventListener("click", () => {
        manuallyCancelled = true;
        if (active) active.abort();
        // Best effort, never automatically retry. Pending state expires server-side after 120 seconds.
        post("/account/passkeys/cancel", {}).catch(() => {});
    });

    form.addEventListener("submit", async event => {
        event.preventDefault();
        if (busy) return;
        const label = document.getElementById("passkey-label").value;
        if (!label.trim() || Array.from(label).length > 64) {
            status.textContent = "Gebruik een herkenbare naam van 1–64 tekens.";
            return;
        }
        active = new AbortController();
        manuallyCancelled = false;
        setBusy(true);
        let completing = false;
        const timeout = setTimeout(() => active?.abort(), 120000);
        try {
            status.textContent = "Registratieverzoek wordt voorbereid.";
            const options = await post(form.action, { label });
            if (manuallyCancelled || active.signal.aborted) return;
            status.textContent = "Volg de aanwijzingen van je authenticator; je kunt annuleren.";
            const credential = await navigator.credentials.create({ publicKey: creationOptions(options), signal: active.signal });
            if (!credential || manuallyCancelled || active.signal.aborted) return;
            const response = credential.response;
            const payload = { label, credential: {
                id: credential.id, rawId: encode(credential.rawId), type: credential.type,
                response: { attestationObject: encode(response.attestationObject),
                    clientDataJSON: encode(response.clientDataJSON),
                    transports: typeof response.getTransports === "function" ? response.getTransports() : [] },
                clientExtensionResults: credential.getClientExtensionResults()
            } };
            completing = true;
            status.textContent = "Registratie wordt geverifieerd en opgeslagen.";
            const result = await post("/webauthn/register", payload);
            status.textContent = result.message;
        } catch (failure) {
            if (completing) {
                status.textContent = "De opslag is niet bevestigd. De passkey kan al zijn opgeslagen. "
                    + "Open het actuele overzicht en registreer niet automatisch opnieuw.";
            } else if (manuallyCancelled) {
                status.textContent = "Registratie geannuleerd of verlopen. Je wachtwoordlogin blijft bruikbaar.";
            } else if (failure instanceof NetworkFailure) {
                status.textContent = "Geen verbinding of geen tijdig antwoord van de server. Gebruik je wachtwoord en probeer later bewust opnieuw.";
            } else if (failure.name === "NotAllowedError") {
                status.textContent = "De browser heeft de registratie niet toegestaan of het verzoek is verlopen. "
                    + "Controleer of HTTPS zonder certificaatwaarschuwing opent en je passkeyprovider beschikbaar is. "
                    + "Je wachtwoordlogin blijft bruikbaar.";
            } else if (failure.name === "AbortError") {
                status.textContent = "Het registratieverzoek is afgebroken of verlopen. Je wachtwoordlogin blijft bruikbaar.";
            } else if (failure.name === "NotSupportedError" || failure.name === "SecurityError") {
                status.textContent = "De browser of authenticator kan hier geen geschikte passkey registreren. "
                    + "Controleer de vertrouwde HTTPS-verbinding en gebruik zo nodig je wachtwoord.";
            } else {
                status.textContent = failure instanceof ServerFailure ? failure.message
                    : "Registratie niet bevestigd. Controleer het overzicht voordat je bewust opnieuw begint.";
            }
        } finally {
            clearTimeout(timeout);
            active = null;
            setBusy(false);
            if (manuallyCancelled && !completing) {
                status.textContent = "Registratie geannuleerd. Controleer bij twijfel het actuele overzicht.";
            }
        }
    });
})();
