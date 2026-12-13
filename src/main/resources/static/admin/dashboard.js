"use strict";

// One timer and one HTMX request per view. No storage, catch-up queue or per-card timers.
(() => {
    const view = document.querySelector("[data-live-view]");
    if (!view || !window.htmx) return;
    const status = view.querySelector("[data-live-status]");
    const values = view.querySelector("#live-values");
    let timer = null;
    let active = null;
    let failures = 0;
    let stopped = false;
    let resume = false;
    let focused = null;

    function cancelTimer() {
        window.clearTimeout(timer);
        timer = null;
    }

    function schedule(delay) {
        cancelTimer();
        if (stopped || document.hidden || active) return;
        timer = window.setTimeout(() => {
            timer = null;
            if (!stopped && !document.hidden && !active) window.htmx.trigger(view, "dashboard-refresh");
        }, delay);
    }

    function stop(message, clearValues) {
        stopped = true;
        cancelTimer();
        status.textContent = message;
        if (clearValues) values.replaceChildren();
    }

    view.addEventListener("htmx:beforeRequest", event => {
        if (event.detail.elt !== view) return;
        if (stopped || document.hidden || active) {
            event.preventDefault();
            return;
        }
        cancelTimer();
        active = event.detail.xhr;
    });

    document.addEventListener("htmx:beforeSwap", event => {
        if (!view.contains(event.detail.elt)) return;
        // Override the shared admin error-swap handler: never replace last good data with an error.
        event.detail.shouldSwap = !stopped && !document.hidden && event.detail.xhr === active
            && event.detail.xhr.status === 200;
        if (event.detail.shouldSwap) {
            const element = document.activeElement;
            focused = values.contains(element) ? element.id : null;
        }
    });

    view.addEventListener("htmx:afterSwap", () => {
        if (focused && document.activeElement === document.body) {
            (document.getElementById(focused) || document.getElementById("live-refresh"))?.focus();
        }
        focused = null;
    });

    view.addEventListener("htmx:afterRequest", event => {
        if (event.detail.elt !== view || event.detail.xhr !== active) return;
        const code = active.status;
        active = null;
        if (stopped) return;
        if ([400, 401, 403, 404].includes(code) || event.detail.xhr.getResponseHeader("HX-Redirect")) {
            stop("Automatisch verversen gestopt. Meld opnieuw aan of open het bronoverzicht.", code === 401 || code === 403);
            return;
        }
        if (code === 200 && !document.hidden) {
            failures = 0;
            status.textContent = "Automatisch verversen: 10 s na ieder afgerond verzoek. Geen verbindingsstatus.";
        } else if (code !== 200) {
            failures = Math.min(failures + 1, 3);
            status.textContent = "Niet ververst. Getoonde waarden en ouderdom gelden op de eerdere berekentijd; "
                + "laatste geslaagde verversing blijft ongewijzigd. Nieuwe poging over "
                + (10 * (2 ** failures)) + " s, alleen in een zichtbare tab.";
        }
        const delay = resume ? 0 : 10000 * (2 ** failures);
        resume = false;
        schedule(delay);
    });

    document.addEventListener("visibilitychange", () => {
        cancelTimer();
        if (stopped) return;
        if (document.hidden) {
            status.textContent = "Automatisch verversen gepauzeerd in verborgen tab; waarden zijn niet opnieuw gecontroleerd.";
        } else {
            resume = true;
            if (!active) {
                resume = false;
                schedule(0);
            }
        }
    });
    window.addEventListener("pagehide", () => {
        stop("Automatisch verversen gestopt.", false);
        window.htmx.trigger(view, "htmx:abort");
    });
    status.textContent = "Automatisch verversen: 10 s na ieder afgerond verzoek. Geen verbindingsstatus.";
    schedule(10000);
})();
