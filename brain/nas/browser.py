"""A real web browser for Brain Chat (runs in its own container on the NAS).

GET /read?url=...  opens the page in headless Chromium (so JavaScript runs), and answers with JSON:
{"title", "url", "text", "links": [{"text", "url"}]}. Only public internet addresses are ever loaded:
every request the page makes (scripts, frames, redirects) is checked, so a page can't reach your
NAS, router or anything else at home. Nothing is kept between pages (no cookies, no logins).
The browser starts on the first request and closes after two idle minutes to free memory.
"""
import ipaddress
import json
import os
import socket
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urljoin, urlsplit

from playwright.sync_api import sync_playwright

PORT = int(os.environ.get("BROWSER_PORT", "3000"))
IDLE = 120
SKIP = {"image", "media", "font"}            # not needed to read a page; saves time and memory
EXE = os.environ.get("BROWSER_EXECUTABLE") or None   # only for testing outside the container
ALLOW_PRIVATE = os.environ.get("BROWSER_ALLOW_PRIVATE") == "1"  # tests only
ARGS = ["--disable-dev-shm-usage", "--no-sandbox", "--force-webrtc-ip-handling-policy=disable_non_proxied_udp",
        "--webrtc-ip-handling-policy=disable_non_proxied_udp", "--disable-background-networking"]
EXTRACT = """() => {
  const links = [], seen = new Set();
  for (const a of document.querySelectorAll('a[href]')) {
    const t = (a.innerText || a.getAttribute('aria-label') || a.title || '').replace(/\\s+/g, ' ').trim();
    if (!t || !/^https?:/.test(a.href) || seen.has(a.href)) continue;
    seen.add(a.href); links.push({text: t.slice(0, 100), url: a.href});
  }
  for (const d of document.querySelectorAll('details')) d.open = true;            // steps folded away
  const long = e => e && e.innerText.length > 500;
  const arts = [...document.querySelectorAll('article')].filter(a => !a.parentElement.closest('article'));
  const main = [document.querySelector('main, [role=main]'), arts.length === 1 ? arts[0] : null].find(long);   // several articles: the whole page
  const body = main || document.body;
  for (const ol of body ? body.querySelectorAll('ol') : []) {                      // innerText leaves out the step numbers
    let n = ol.start;
    for (const li of ol.children) if (li.tagName === 'LI') li.prepend((li.value || n) + '. '), n = (li.value || n) + 1;
  }
  return {title: document.title, text: body ? body.innerText : '', links, v: 2};
}"""


def public(url: str) -> bool:
    """True if every address the host name points to is on the public internet."""
    p = urlsplit(url)
    if p.scheme in ("data", "blob", "about"):
        return True
    if p.scheme not in ("http", "https") or not p.hostname or p.username or p.password:
        return False
    if ALLOW_PRIVATE:
        return True
    try:
        infos = socket.getaddrinfo(p.hostname, p.port or (443 if p.scheme == "https" else 80), proto=socket.IPPROTO_TCP)
    except OSError:
        return False
    return bool(infos) and all(ipaddress.ip_address(i[4][0].split("%")[0]).is_global for i in infos)


class Browser:
    def __init__(self):
        self.lock, self.pw, self.browser, self.last = threading.Lock(), None, None, time.time()
        threading.Thread(target=self._reaper, daemon=True).start()

    def _reaper(self):
        while True:
            time.sleep(15)
            with self.lock:
                if self.browser and time.time() - self.last > IDLE:
                    self._close()

    def _close(self):
        try:
            self.browser.close()
            self.pw.stop()
        except Exception:
            pass
        self.browser = self.pw = None

    def _guard(self, route):
        req = route.request
        if req.resource_type in SKIP:
            return route.abort()
        if not public(req.url):
            return route.abort("blockedbyclient")
        if urlsplit(req.url).scheme not in ("http", "https"):
            return route.continue_()
        try:  # fetch it ourselves, without following redirects, so each hop is checked again
            resp = route.fetch(max_redirects=0, timeout=15000)
        except Exception:
            return route.abort()
        loc = resp.headers.get("location")
        if 300 <= resp.status < 400 and loc and not public(urljoin(req.url, loc)):
            return route.abort("blockedbyclient")
        route.fulfill(response=resp)

    def read(self, url: str, max_chars: int = 30000) -> dict:
        if not public(url):
            return {"error": "Only public internet pages can be opened (not addresses on your home network)."}
        with self.lock:
            self.last = time.time()
            if not self.browser:
                self.pw = sync_playwright().start()
                self.browser = self.pw.chromium.launch(args=ARGS, executable_path=EXE)
            ctx = self.browser.new_context(service_workers="block", accept_downloads=False, java_script_enabled=True,
                                           viewport={"width": 1280, "height": 900}, locale="en-US")
            try:
                ctx.route("**/*", self._guard)
                if hasattr(ctx, "route_web_socket"):
                    ctx.route_web_socket("**/*", lambda ws: ws.close())
                page = ctx.new_page()
                page.set_default_timeout(20000)
                resp = page.goto(url, wait_until="domcontentloaded", timeout=25000)
                try:
                    page.wait_for_load_state("networkidle", timeout=6000)   # let scripts fill the page in
                except Exception:
                    pass
                page.mouse.wheel(0, 4000)                                 # wake up lazy-loaded content
                page.wait_for_timeout(700)
                data = page.evaluate(EXTRACT)
                text = "\n".join(ln.strip() for ln in (data.get("text") or "").splitlines() if ln.strip())
                return {"title": data.get("title") or "", "url": page.url, "status": resp.status if resp else None,
                        "text": text[:max_chars], "cut": len(text) > max_chars, "links": data.get("links", [])[:80], "v": data.get("v", 1)}
            except Exception as e:
                msg = str(e).splitlines()[0][:200]
                if "ERR_BLOCKED_BY_CLIENT" in msg:
                    return {"error": "That page tried to send me to an address on your home network, so I didn't open it."}
                return {"error": f"Couldn't open the page: {msg}"}
            finally:
                try:
                    ctx.close()
                except Exception:
                    pass
                self.last = time.time()


BROWSER = Browser()


class Handler(BaseHTTPRequestHandler):
    def log_message(self, *a):
        pass

    def do_GET(self):
        p = urlsplit(self.path)
        if p.path == "/health":
            return self._send(200, {"ok": True})
        if p.path != "/read":
            return self._send(404, {"error": "not found"})
        q = parse_qs(p.query)
        url = (q.get("url") or [""])[0]
        try:
            max_chars = max(1000, min(int((q.get("max") or ["30000"])[0]), 400000))
        except ValueError:
            max_chars = 30000
        self._send(200, BROWSER.read(url, max_chars))

    def _send(self, code, data):
        body = json.dumps(data).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(body)))
        self.end_headers()
        self.wfile.write(body)


if __name__ == "__main__":
    print(f"brain browser on :{PORT}", flush=True)
    ThreadingHTTPServer(("0.0.0.0", PORT), Handler).serve_forever()
