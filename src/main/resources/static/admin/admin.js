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

document.addEventListener("htmx:afterSwap", function () {
    document.getElementById("content")?.focus();
});

// A cached document must not bring a logged-out administration page back to life.
window.addEventListener("pageshow", function (event) {
    if (event.persisted) window.location.reload();
});
