import json
import os
import subprocess
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

import pytest

from nexus import assistant
from nexus.assistant import SYSTEM, Assistant


class Ollama(BaseHTTPRequestHandler):
    queue: list = []
    requests: list = []
    forever = None

    def do_POST(self):
        Ollama.requests.append(json.loads(self.rfile.read(int(self.headers["Content-Length"]))))
        status, body = Ollama.forever or (Ollama.queue.pop(0) if Ollama.queue else (200, msg("…")))
        data = json.dumps(body).encode()
        self.send_response(status)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def log_message(self, *a):
        pass


def msg(content="", calls=()):
    return {"message": {"role": "assistant", "content": content,
                        "tool_calls": [{"function": {"name": n, "arguments": a}} for n, a in calls]}}


@pytest.fixture
def ai(tmp_home):
    srv = ThreadingHTTPServer(("127.0.0.1", 0), Ollama)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    Ollama.queue, Ollama.requests, Ollama.forever = [], [], None
    cfg = tmp_home / ".config" / "nexus" / "config.toml"
    cfg.parent.mkdir(parents=True, exist_ok=True)
    cfg.write_text(f'ollama_url = "http://127.0.0.1:{srv.server_address[1]}"\n'
                   'brain_url = "http://127.0.0.1:9"\nagent_key = "agent-key-xyz"\n')

    def script(*replies):
        Ollama.queue = [r if isinstance(r, tuple) else (200, r) for r in replies]
    script.assistant = Assistant()
    yield script
    srv.shutdown()


def tool_msgs(req):
    return [m for m in req["messages"] if m["role"] == "tool"]


def test_plain_answer(ai):
    ai(msg("Hi"))
    r = ai.assistant.ask("hello")
    assert r.text == "Hi" and r.pending is None
    req = Ollama.requests[0]
    assert req["messages"][0] == {"role": "system", "content": SYSTEM}
    assert req["tools"] and req["stream"] is False and req["model"] == "qwen3:8b"


def test_tool_round(ai, fake_run):
    fake_run.on(["nvidia-smi"], out="NVIDIA GeForce RTX 4070 SUPER, 50, 5, 1024, 12282\n")
    ai(msg(calls=[("gpu_status", {})]), msg("Your GPU is cool"))
    r = ai.assistant.ask("gpu temp?")
    assert r.text == "Your GPU is cool" and r.tools_used == ["gpu_status"]
    assert "RTX" in tool_msgs(Ollama.requests[1])[0]["content"]


def test_bad_tool_call_goes_back_as_error(ai, fake_run):
    ai(msg(calls=[("rm_rf", {})]), msg(calls=[("open_app", "{}")]), msg("Sorry"))
    assert ai.assistant.ask("do stuff").text == "Sorry"
    errors = [m["content"] for m in tool_msgs(Ollama.requests[2])]
    assert len(errors) == 2 and all(e.startswith("Error:") for e in errors)
    assert fake_run.calls == []


AUDIO = ["systemctl", "--user", "restart", "pipewire", "pipewire-pulse", "wireplumber"]


def test_confirm_flow(ai, fake_run):
    fake_run.on(["systemctl"])
    ai(msg(calls=[("fix_restart_audio", {})]), msg("ok then"))
    r = ai.assistant.ask("audio broke")
    assert r.text == "Restart audio (PipeWire)? (yes/no)" and r.pending == "Restart audio (PipeWire)?"
    assert fake_run.calls == []
    n = len(Ollama.requests)
    r = ai.assistant.ask("Yes!")
    assert r.text == "Restarted audio." and fake_run.calls == [AUDIO] and len(Ollama.requests) == n
    assert ai.assistant.ask("yes").text == "ok then" and len(Ollama.requests) == n + 1
    assert fake_run.calls == [AUDIO]


def test_pending_dropped_and_expired(ai, fake_run, monkeypatch):
    fake_run.on(["systemctl"])
    ai(msg(calls=[("fix_restart_audio", {})]), msg("Your GPU is fine"), msg("?"))
    ai.assistant.ask("audio broke")
    ai.assistant.ask("what's my gpu temp")
    ai.assistant.ask("yes")
    assert fake_run.calls == []
    ai(msg(calls=[("fix_restart_audio", {})]), msg("?"))
    ai.assistant.ask("audio broke")
    real = time.monotonic()
    monkeypatch.setattr(assistant.time, "monotonic", lambda: real + 361)
    ai.assistant.ask("yes")
    assert fake_run.calls == []
    assert ai.assistant.confirm(True).text == "There's nothing waiting for a yes."


def test_no_means_no(ai, fake_run):
    ai(msg(calls=[("fix_restart_audio", {})]))
    ai.assistant.ask("audio broke")
    assert ai.assistant.ask("no").text == "Okay, I won't."
    assert fake_run.calls == []


def test_ollama_down_and_missing_model(ai, tmp_home):
    cfg = tmp_home / ".config" / "nexus" / "config.toml"
    text = cfg.read_text()
    cfg.write_text('ollama_url = "http://127.0.0.1:9"\n')
    t = time.monotonic()
    r = Assistant().ask("hi")
    assert r.text == "The AI isn't running (Ollama). Start it with: systemctl start ollama"
    assert time.monotonic() - t < 6
    cfg.write_text(text)
    ai((404, {"error": 'model "qwen3:8b" not found, try pulling it first'}))
    assert Assistant().ask("hi").text == "The model qwen3:8b isn't installed: ollama pull qwen3:8b"


def test_round_limit(ai, fake_run):
    fake_run.on(["nvidia-smi"], out="X, 1, 1, 1, 1\n")
    Ollama.forever = (200, msg(calls=[("gpu_status", {})]))
    assert ai.assistant.ask("loop").text == "I couldn't finish that; try asking more simply."
    assert len(Ollama.requests) == 7


def test_log_has_no_key(ai, tmp_home):
    ai(msg(calls=[("search_notes", {"query": "nas"})]), msg("No luck"))
    ai.assistant.ask("search my notes for nas")
    log = (tmp_home / ".local" / "share" / "nexus" / "log.jsonl").read_text()
    assert "search_notes" in log and "agent-key-xyz" not in log
    entry = json.loads(log.splitlines()[-1])
    assert entry["asked"] == "search my notes for nas" and entry["answer"] == "No luck"


def test_think_tags_removed(ai):
    ai(msg("<think>hmm</think>\nHello"))
    assert ai.assistant.ask("hi").text == "Hello"


def test_show_not_running(tmp_home):
    env = {**os.environ, "PYTHONPATH": str(Path(__file__).resolve().parent.parent)}
    p = subprocess.run([sys.executable, "-m", "nexus", "show"], env=env, capture_output=True, text=True)
    assert p.returncode == 1 and "isn't running" in p.stdout + p.stderr


def test_late_button_yes_runs_nothing(ai, fake_run, monkeypatch):
    fake_run.on(["systemctl"])
    ai(msg(calls=[("fix_restart_audio", {})]))
    ai.assistant.ask("audio broke")
    real = time.monotonic()
    monkeypatch.setattr(assistant.time, "monotonic", lambda: real + 1200)
    assert ai.assistant.confirm(True).text == "That expired; ask again."
    assert fake_run.calls == [] and ai.assistant.pending is None


def test_nothing_to_do_asks_nothing(ai, fake_run):
    fake_run.on(["checkupdates"], code=2)
    ai(msg(calls=[("fix_system_update", {})]), msg("You're up to date."))
    r = ai.assistant.ask("update my pc")
    assert r.pending is None and r.text == "You're up to date."
    assert "Everything is up to date" in tool_msgs(Ollama.requests[-1])[-1]["content"]
    assert not any(c[0] == "konsole" for c in fake_run.calls)
