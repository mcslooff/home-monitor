// Disposable, credential-free policy harness. Drive the real dashboard script with virtual time.
window.pollCount = 0;
window.pending = null;
window.lastSwap = null;
window.testHidden = false;
Object.defineProperty(document, "hidden", { configurable: true, get: () => window.testHidden });
window.htmx = {
    trigger(view, name) {
        if (name !== "dashboard-refresh") return;
        const ctx = { sourceElement: view, request: {}, response: null };
        if (view.dispatchEvent(new CustomEvent("htmx:before:request", {
            bubbles: true, cancelable: true, detail: { ctx }
        }))) {
            window.pending = ctx;
            window.pollCount++;
        }
    }
};
window.completePoll = (code, html) => {
    const view = document.querySelector("[data-live-view]");
    const values = document.getElementById("live-values");
    const ctx = window.pending;
    if (code) ctx.response = { status: code, headers: new Headers() };
    const fragment = document.createDocumentFragment();
    const tasks = [{ fragment }];
    // Transport failures have no response or swap events in HTMX 4.
    window.lastSwap = code !== 0 && view.dispatchEvent(new CustomEvent("htmx:before:swap", {
        bubbles: true, cancelable: true, detail: { ctx, tasks }
    }));
    if (window.lastSwap) {
        if (html === undefined) values.textContent = "new-success";
        else values.innerHTML = html;
        view.dispatchEvent(new CustomEvent("htmx:after:swap", { bubbles: true, detail: { ctx } }));
    }
    window.pending = null;
    view.dispatchEvent(new CustomEvent("htmx:finally:request", { bubbles: true, detail: { ctx } }));
};
window.hideDashboard = hidden => {
    window.testHidden = hidden;
    document.dispatchEvent(new Event("visibilitychange"));
};
