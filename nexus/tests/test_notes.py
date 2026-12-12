import json
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import pytest

from nexus import notes, tools
from nexus.registry import REGISTRY, call

KEY = "agent-key-xyz"


class Brain(BaseHTTPRequestHandler):
    seen = []
    slow = False

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        Brain.seen.append((self.path, self.headers.get("Authorization"), body))
        if Brain.slow:
            time.sleep(2)
        if self.headers.get("Authorization") != f"Bearer {KEY}":
            self.send_response(401)
            self.end_headers()
            return
        p = body["params"]
        if p["name"] == "read_note" and p["arguments"]["path"] == "private/x.md":
            result = {"content": [{"type": "text", "text": "Error: that note is private"}], "isError": True}
        else:
            result = {"content": [{"type": "text", "text": f"{p['name']} ok: {json.dumps(p['arguments'])}"}]}
        data = json.dumps({"jsonrpc": "2.0", "id": body["id"], "result": result}).encode()
        self.send_response(200)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, *a):
        pass


@pytest.fixture
def brain(tmp_home):
    srv = ThreadingHTTPServer(("127.0.0.1", 0), Brain)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    Brain.seen, Brain.slow = [], False
    url = f"http://127.0.0.1:{srv.server_address[1]}"
    cfg = tmp_home / ".config" / "nexus" / "config.toml"
    cfg.parent.mkdir(parents=True, exist_ok=True)

    def configure(u=url, key=KEY):
        cfg.write_text(f'brain_url = "{u}"\nagent_key = "{key}"\n')
    configure()
    yield configure
    srv.shutdown()


def test_search_and_add_task(brain):
    out = call("search_notes", {"query": "nas backup"})
    assert out.startswith("search_brain ok") and "nas backup" in out
    path, auth, body = Brain.seen[-1]
    assert path == "/mcp" and auth == f"Bearer {KEY}"
    assert body["method"] == "tools/call" and body["params"]["name"] == "search_brain"
    assert call("add_task", {"text": "buy thermal paste"}).startswith("add_task ok")
    assert call("remember", {"fact": "fan curve changed"}).startswith("remember ok")
    assert call("read_note", {"path": "private/x.md"}) == "The brain said: Error: that note is private"


def test_brain_down_and_bad_key(brain, monkeypatch):
    brain(u="http://127.0.0.1:9")
    out = call("search_notes", {"query": "x"})
    assert out == "Your brain (NAS) isn't reachable right now." and KEY not in out
    brain(key="wrong-key")
    out = call("search_notes", {"query": "x"})
    assert out == "The brain rejected the agent key: re-run the Nexus installer." and "wrong-key" not in out
    brain()
    Brain.slow = True
    monkeypatch.setattr(notes, "TIMEOUT", 0.5)
    t = time.monotonic()
    assert call("search_notes", {"query": "x"}) == "Your brain (NAS) isn't reachable right now."
    assert time.monotonic() - t < 1.5


def test_write_needs_yes():
    assert REGISTRY["write_note"].confirm and REGISTRY["append_note"].confirm
    assert not REGISTRY["add_task"].confirm and not REGISTRY["remember"].confirm
    assert REGISTRY["write_note"].describe(path="ideas.md", content="abc") == "Write the note ideas.md (3 characters)?"
    assert REGISTRY["append_note"].describe(path="ideas.md", content="abc") == "Add to the note ideas.md?"


def test_not_configured(tmp_home):
    assert call("search_notes", {"query": "x"}) == "Notes aren't set up: re-run the Nexus installer."


def test_tools_module_has_everything():
    names = {t["function"]["name"] for t in tools.schemas()}
    assert {"open_app", "pc_health", "fix_kill_app", "search_notes", "write_note"} <= names
    assert tools.call is not None and tools.REGISTRY is REGISTRY
