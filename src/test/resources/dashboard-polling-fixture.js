// Disposable, credential-free policy harness. Drive the real dashboard script with virtual time.
window.pollCount = 0;
window.pending = null;
window.lastSwap = null;
window.testHidden = false;
Object.defineProperty(document, "hidden", { configurable: true, get: () => window.testHidden });
window.htmx = {
    trigger(view, name) {
        if (name !== "dashboard-refresh") return;
        const xhr = { status: 0, getResponseHeader: () => null };
        if (view.dispatchEvent(new CustomEvent("htmx:beforeRequest", {
            bubbles: true, cancelable: true, detail: { elt: view, xhr }
        }))) {
            window.pending = xhr;
            window.pollCount++;
        }
    }
};
window.completePoll = (code, html) => {
    const view = document.querySelector("[data-live-view]");
    const values = document.getElementById("live-values");
    const xhr = window.pending;
    xhr.status = code;
    const swap = { elt: values, xhr, shouldSwap: code === 200, isError: code !== 200 };
    values.dispatchEvent(new CustomEvent("htmx:beforeSwap", { bubbles: true, detail: swap }));
    window.lastSwap = swap.shouldSwap;
    if (swap.shouldSwap) {
        if (html === undefined) values.textContent = "new-success";
        else values.innerHTML = html;
        values.dispatchEvent(new CustomEvent("htmx:afterSwap", { bubbles: true, detail: { elt: values, xhr } }));
    }
    window.pending = null;
    view.dispatchEvent(new CustomEvent("htmx:afterRequest", { bubbles: true, detail: { elt: view, xhr } }));
};
window.hideDashboard = hidden => {
    window.testHidden = hidden;
    document.dispatchEvent(new Event("visibilitychange"));
};
