"use strict";

(() => {
    const shell = document.getElementById("history-shell");
    if (!shell || !window.htmx) return;
    let active = null;
    let focused = null;
    shell.addEventListener("htmx:before:request", event => {
        active = event.detail.ctx;
    });
    // Registered after the shared handlers: an aborted/older filter may never overwrite the new one.
    document.addEventListener("htmx:before:swap", event => {
        if (!shell.contains(event.detail.ctx.sourceElement)) return;
        if (event.detail.ctx !== active) {
            event.preventDefault();
            return;
        }
        focused = shell.contains(document.activeElement) ? document.activeElement.id : null;
    });
    document.addEventListener("htmx:after:swap", event => {
        if (event.detail.ctx !== active) return;
        if (active.response.status === 200) document.getElementById("request-feedback").hidden = true;
        if (focused) {
            const target = document.getElementById(focused) || document.getElementById("history-title")
                || document.getElementById("error-title") || document.getElementById("content");
            if (!target.matches("input, select, button, a[href]")) target.tabIndex = -1;
            target.focus();
        }
        focused = null;
    });
    window.addEventListener("pagehide", () => {
        active = null;
        window.htmx.trigger(shell, "htmx:abort");
    });
})();
