"use strict";

// Native details remains usable without JS. Remember only this tab's menu choice.
const appMenu = document.getElementById("app-menu");
if (appMenu) {
    try {
        appMenu.open = sessionStorage.getItem("home-monitor-menu") === "open";
    } catch {
        // Storage may be disabled; navigation must still work.
    }
    appMenu.addEventListener("toggle", function () {
        try {
            sessionStorage.setItem("home-monitor-menu", appMenu.open ? "open" : "closed");
        } catch {
            // The native control does not depend on storage.
        }
    });
    appMenu.addEventListener("keydown", function (event) {
        if (event.key === "Escape" && appMenu.open) {
            appMenu.open = false;
            appMenu.querySelector("summary").focus();
        }
    });
}

const fragmentErrorStatuses = [400, 403, 404, 409, 503];

document.addEventListener("htmx:config:request", function (event) {
    const token = document.querySelector('meta[name="_csrf"]');
    const header = document.querySelector('meta[name="_csrf_header"]');
    if (token && header) event.detail.ctx.request.headers[header.content] = token.content;
});

document.addEventListener("htmx:before:swap", function (event) {
    const { ctx, tasks } = event.detail;
    // Keep the HTMX 2 error policy: only our expected HTML error fragments may swap.
    if (ctx.response.status >= 400 && !fragmentErrorStatuses.includes(ctx.response.status)) {
        event.preventDefault();
    }
    // HTMX 4 removed allowScriptTags. All scripts load on full pages, never from fragments.
    // The existing CSP separately forbids inline scripts and dynamic evaluation.
    tasks.forEach(task => task.fragment.querySelectorAll("script").forEach(script => script.remove()));
});

document.addEventListener("htmx:after:swap", function (event) {
    if (!event.detail.ctx.sourceElement?.closest("[data-live-view], #history-shell")) document.getElementById("content")?.focus();
});

function clearPasswords(root) {
    root.querySelectorAll('input[type="password"], input[data-sensitive-field]').forEach(input => {
        input.value = "";
        input.removeAttribute("value");
    });
}

// Ordinary sensitive POST forms: serialize first, then scrub the live DOM while the request runs.
document.addEventListener("formdata", function (event) {
    if (event.target.matches("form[data-sensitive-form]")) clearPasswords(event.target);
}, true);

document.addEventListener("htmx:finally:request", function (event) {
    clearPasswords(event.detail.ctx.sourceElement);
    if (event.detail.ctx.request.form) clearPasswords(event.detail.ctx.request.form);
});

["htmx:error", "htmx:response:error"].forEach(name => {
    document.addEventListener(name, function (event) {
        // Expected server errors already render their own actionable HTML feedback.
        if (name === "htmx:response:error" && fragmentErrorStatuses.includes(event.detail.ctx.response.status)) return;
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

// Login-only enhancement; the native password form remains usable without JavaScript.
const loginPassword = document.querySelector("#login-form #password");
const loginToggle = document.getElementById("login-password-toggle");
if (loginPassword && loginToggle) {
    loginToggle.hidden = false;
    loginToggle.addEventListener("click", function () {
        const shown = loginPassword.type === "password";
        loginPassword.type = shown ? "text" : "password";
        loginToggle.textContent = shown ? "Verberg wachtwoord" : "Toon wachtwoord";
        loginToggle.setAttribute("aria-pressed", String(shown));
    });
    document.getElementById("login-error")?.focus();
}
