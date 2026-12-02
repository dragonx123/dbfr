// Minimal service worker: lets phones install the web app (and show it in the share menu).
// It doesn't cache anything; your notes always come fresh from the brain.
self.addEventListener("install", () => self.skipWaiting());
self.addEventListener("activate", e => e.waitUntil(self.clients.claim()));
self.addEventListener("fetch", () => {});
