"use strict";

// Enhance a working, concrete-window GET form. Only one kind of boundary is ever submitted.
(() => {
    const initialized = new WeakSet();
    function initialize() {
        document.querySelectorAll("[data-window-form]").forEach(form => {
            if (initialized.has(form)) return;
            initialized.add(form);
            const choice = form.querySelector("[data-window-choice]");
            const bounds = form.querySelector("[data-window-bounds]");
            const details = form.querySelector("[data-window-details]");
            const preset = form.querySelector("[data-window-preset]");
            function selectWindow(changed = false) {
                const custom = choice.value === "custom";
                const relative = !custom && changed;
                bounds.disabled = relative;
                if (preset) {
                    preset.disabled = custom || relative;
                    preset.value = choice.value;
                }
                if (!relative) choice.removeAttribute("name");
                else {
                    choice.name = "range";
                    details.open = false;
                }
            }
            selectWindow();
            choice.disabled = false;
            form.querySelector("[data-window-picker]").hidden = false;
            choice.addEventListener("change", () => selectWindow(true));
            bounds.addEventListener("input", () => {
                choice.value = "custom";
                selectWindow();
            });
            // Native validation must be able to focus a field inside the collapsed advanced controls.
            form.addEventListener("invalid", () => { details.open = true; }, true);
        });
    }
    initialize();
    document.addEventListener("htmx:after:swap", initialize);
    document.querySelector("[data-history-errors]")?.focus();
})();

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
        const errors = shell.querySelector("[data-history-errors]");
        if (errors) {
            const feedback = document.getElementById("request-feedback");
            if (feedback) feedback.hidden = true;
            errors.focus();
            focused = null;
            return;
        }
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
