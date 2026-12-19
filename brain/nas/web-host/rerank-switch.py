#!/usr/bin/env python3
"""On/off switch for the reranker (the ⏻ Reranker button in Brain Chat). Runs on the computer with the reranker.

GET  /switch               -> {"on": true}   is the brain-reranker container running?
POST /switch {"on": false} -> stops it; {"on": true} starts it.
Every request needs "Authorization: Bearer <key>", the key in the key file (made on first start).
Setup: "On/off button for the reranker" in nas/README.md. Only the NAS should reach the port (ufw).
"""
import hmac
import json
import os
import secrets
import subprocess
import sys
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

PORT = int(os.environ.get("RERANK_SWITCH_PORT", 8883))
CONTAINER = os.environ.get("RERANK_CONTAINER", "brain-reranker")
DOCKER = os.environ.get("RERANK_DOCKER", "docker")
KEY_FILE = Path(os.environ.get("RERANK_SWITCH_KEY_FILE", Path.home() / ".config" / "brain" / "rerank-switch.key"))


def load_key() -> str:
    if not KEY_FILE.exists():
        KEY_FILE.parent.mkdir(parents=True, exist_ok=True)
        KEY_FILE.write_text(secrets.token_hex(24) + "\n")
        KEY_FILE.chmod(0o600)
        print(f"rerank-switch: made a new key in {KEY_FILE}", file=sys.stderr, flush=True)
    return KEY_FILE.read_text().strip()


def running() -> bool:
    r = subprocess.run([DOCKER, "inspect", "-f", "{{.State.Running}}", CONTAINER], capture_output=True, text=True, timeout=20)
    return r.returncode == 0 and r.stdout.strip() == "true"


def turn(on: bool) -> bool:
    subprocess.run([DOCKER, "start" if on else "stop", CONTAINER], capture_output=True, timeout=60)
    return running()


class Switch(BaseHTTPRequestHandler):
    key = ""

    def log_message(self, *a):
        pass

    def answer(self, code: int, body: dict) -> None:
        data = json.dumps(body).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def allowed(self) -> bool:
        if self.path.split("?")[0] != "/switch":
            self.answer(404, {"error": "not found"})
            return False
        if not hmac.compare_digest(self.headers.get("Authorization", ""), f"Bearer {self.key}"):
            self.answer(401, {"error": "wrong key"})
            return False
        return True

    def do_GET(self):
        if self.allowed():
            self.answer(200, {"on": running()})

    def do_POST(self):
        if not self.allowed():
            return
        try:
            on = json.loads(self.rfile.read(min(int(self.headers.get("Content-Length", 0)), 1000)) or b"{}").get("on")
        except (ValueError, AttributeError):
            on = None
        if not isinstance(on, bool):
            return self.answer(400, {"error": 'send {"on": true} or {"on": false}'})
        self.answer(200, {"on": turn(on)})


def main() -> None:
    Switch.key = load_key()
    srv = ThreadingHTTPServer(("0.0.0.0", PORT), Switch)
    print(f"rerank-switch: on port {PORT} for container {CONTAINER}", file=sys.stderr, flush=True)
    srv.serve_forever()


if __name__ == "__main__":
    main()
