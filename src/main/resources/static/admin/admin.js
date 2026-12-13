"use strict";

document.addEventListener("htmx:configRequest", function (event) {
    const token = document.querySelector('meta[name="_csrf"]');
    const header = document.querySelector('meta[name="_csrf_header"]');
    if (token && header) event.detail.headers[header.content] = token.content;
});

document.addEventListener("htmx:beforeSwap", function (event) {
    if ([400, 403, 404, 409, 503].includes(event.detail.xhr.status)) {
        event.detail.shouldSwap = true;
        event.detail.isError = false;
    }
});

document.addEventListener("htmx:afterSwap", function (event) {
    if (!event.detail.elt?.closest("[data-live-view], #history-shell")) document.getElementById("content")?.focus();
});

function clearPasswords(root) {
    root.querySelectorAll('input[type="password"]').forEach(input => {
        input.value = "";
        input.removeAttribute("value");
    });
}

document.addEventListener("htmx:afterRequest", function (event) {
    clearPasswords(event.target);
});

["htmx:sendError", "htmx:timeout", "htmx:responseError"].forEach(name => {
    document.addEventListener(name, function () {
        const feedback = document.getElementById("request-feedback");
        if (feedback) {
            feedback.hidden = false;
            feedback.tabIndex = -1;
            feedback.focus();
        }
    });
});

window.addEventListener("pagehide", function () {
    clearPasswords(document);
});

// A cached document must not bring a logged-out administration page back to life.
window.addEventListener("pageshow", function (event) {
    if (event.persisted) window.location.reload();
});

// Secret responses are ordinary POSTs, never HTMX/flash/session data.
// Refresh becomes a read-only GET. Scrub before the document can enter bfcache.
const secret = document.getElementById("issued-secret");
const exit = document.getElementById("secret-exit");
if (secret && exit) {
    const copy = document.getElementById("copy-secret");
    const status = document.getElementById("copy-status");
    if (copy && status && navigator.clipboard && window.isSecureContext) {
        copy.hidden = false;
        copy.addEventListener("click", async function () {
            try {
                await navigator.clipboard.writeText(secret.value);
                status.textContent = "Gekopieerd. Sla het geheim veilig op en wis daarna je klembord.";
            } catch {
                status.textContent = "Kopiëren is niet gelukt. Selecteer het geheim en kopieer het handmatig.";
                secret.focus();
                secret.select();
            }
        });
    }
    history.replaceState(null, "", exit.href);
    window.addEventListener("pagehide", function () {
        secret.value = "";
        secret.removeAttribute("value");
    });
    window.addEventListener("pageshow", function (event) {
        if (event.persisted) window.location.replace(exit.href);
    });
}

document.addEventListener("submit", function (event) {
    if (event.target.matches("form[data-once]")) {
        event.target.querySelectorAll('button[type="submit"]').forEach(button => { button.disabled = true; });
    }
});
