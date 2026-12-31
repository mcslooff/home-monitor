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
    let previous = null;

    // Keep absolute source timestamps intact; only their visible label uses the browser's zone.
    function localTimes() {
        const formatter = new Intl.DateTimeFormat("nl-NL", {
            day: "2-digit", month: "2-digit", year: "numeric",
            hour: "2-digit", minute: "2-digit", second: "2-digit", hour12: false
        });
        values.querySelectorAll("time[data-local-time]").forEach(time => {
            const date = new Date(time.dateTime);
            if (!Number.isFinite(date.getTime())) return;
            time.textContent = formatter.format(date).replace(",", "");
            const fallback = time.parentElement.querySelector("[data-time-fallback]");
            if (fallback) fallback.hidden = true;
        });
    }

    // Compare the displayed decimal precision exactly, including large compensated gas values.
    function decimal(value) {
        if (!/^-?\d+(\.\d{1,6})?$/.test(value || "")) return null;
        const [whole, fraction = ""] = value.split(".");
        return BigInt(whole + fraction.padEnd(6, "0"));
    }

    function key(element) {
        return element.closest("[data-source]").dataset.source + ":" + element.dataset.reading;
    }

    function snapshot() {
        return new Map(Array.from(values.querySelectorAll("[data-source] [data-reading]"),
            element => [key(element), decimal(element.dataset.value)]));
    }

    function showTrends() {
        if (!previous) return;
        values.querySelectorAll("[data-source] [data-reading]").forEach(element => {
            const before = previous.get(key(element));
            const after = decimal(element.dataset.value);
            if (before == null || after == null) return;
            const direction = after > before ? "up" : after < before ? "down" : "equal";
            const arrow = document.createElement("span");
            arrow.className = "reading-trend";
            arrow.dataset.direction = direction;
            arrow.textContent = { up: "↑", down: "↓", equal: "→" }[direction];
            arrow.setAttribute("role", "img");
            const label = { up: "Gestegen", down: "Gedaald", equal: "Gelijk gebleven" }[direction]
                + " sinds de vorige verversing";
            arrow.setAttribute("aria-label", label);
            arrow.title = label;
            element.parentElement.append(arrow);
        });
        previous = null;
    }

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
        previous = null;
        cancelTimer();
        status.textContent = message;
        if (clearValues) values.replaceChildren();
    }

    view.addEventListener("htmx:before:request", event => {
        if (event.detail.ctx.sourceElement !== view) return;
        if (stopped || document.hidden || active) {
            event.preventDefault();
            return;
        }
        cancelTimer();
        active = event.detail.ctx;
    });

    view.addEventListener("click", event => {
        if (stopped || event.button !== 0 || event.ctrlKey || event.metaKey || event.shiftKey || event.altKey
                || !event.target.closest("#live-refresh")) return;
        event.preventDefault();
        if (!active && !document.hidden) window.htmx.trigger(view, "dashboard-refresh");
    });

    document.addEventListener("htmx:before:swap", event => {
        const ctx = event.detail.ctx;
        if (ctx.sourceElement !== view) return;
        // Override the shared admin error-swap handler: never replace last good data with an error.
        if (stopped || document.hidden || ctx !== active || ctx.response.status !== 200) {
            event.preventDefault();
            return;
        }
        previous = snapshot();
        const element = document.activeElement;
        focused = values.contains(element) ? element.id : null;
    });

    view.addEventListener("htmx:after:swap", event => {
        if (event.detail.ctx !== active) return;
        localTimes();
        showTrends();
        if (focused && document.activeElement === document.body) {
            (document.getElementById(focused) || document.getElementById("live-refresh"))?.focus();
        }
        focused = null;
    });

    // Unlike after:request, finally:request runs after swaps AND on timeout/network failure.
    view.addEventListener("htmx:finally:request", event => {
        if (event.detail.ctx !== active) return;
        const code = active.response?.status || 0;
        const redirect = active.response?.headers.get("HX-Redirect");
        active = null;
        if (stopped) return;
        if ([400, 401, 403, 404].includes(code) || redirect) {
            stop("Automatisch verversen gestopt. Meld opnieuw aan of open het bronoverzicht.", code === 401 || code === 403);
            return;
        }
        if (code === 200 && !document.hidden) {
            failures = 0;
            status.textContent = "Automatisch verversen: 10 s na ieder afgerond verzoek.";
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
    status.textContent = "Automatisch verversen: 10 s na ieder afgerond verzoek.";
    localTimes();
    schedule(10000);
})();
