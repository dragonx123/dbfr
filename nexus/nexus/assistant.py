"""The conversation loop: the local AI picks tools; anything that needs a yes waits for the user."""
import json
import re
import socket
import time
import urllib.error
import urllib.request
from dataclasses import dataclass, field
from urllib.parse import urlsplit

from . import log, tools
from .config import Config, load_config

SYSTEM = ("You are Nexus, an assistant on the user's Linux PC (CachyOS, KDE, fish shell). Answer briefly. Use "
          "the tools to act on the PC, check its health, read logs, and search the user's notes. Only use the "
          "fix_ tools for problems you found. For any problem no tool can fix, explain it and give the exact "
          "commands for the user to run themselves, in fish shell syntax, in a code block. When you explain an "
          "error or a crash, quote the 1 to 3 log lines you based it on. Never claim you ran something you "
          "didn't.")
YES = re.compile(r"^\s*(yes|yeah|yep|do it|ok(ay)?|sure|y)\W*$", re.I)
NO = re.compile(r"^\s*(no|nope|cancel|n)\W*$", re.I)
PENDING_FOR = 300
ROUNDS = 6
HISTORY = 12
OLLAMA_DOWN = "The AI isn't running (Ollama). Start it with: systemctl start ollama"


@dataclass
class Reply:
    text: str
    pending: str | None = None
    tools_used: list[str] = field(default_factory=list)


class AIError(Exception):
    pass


class Assistant:
    def __init__(self, config: Config | None = None):
        self.config = config
        self.history: list[dict] = []
        self.pending: dict | None = None

    # ------------------------------------------------------------ public

    def ask(self, text: str) -> Reply:
        if self.pending and time.monotonic() - self.pending["at"] > PENDING_FOR:
            self._drop_pending("It expired before the user answered.")
        if self.pending and YES.match(text):
            return self.confirm(True)
        if self.pending and NO.match(text):
            return self.confirm(False)
        if self.pending:
            self._drop_pending("The user asked something else instead, so it wasn't run.")
        self._add({"role": "user", "content": text})
        used, trace = [], []
        reply = self._loop(used, trace)
        log.write({"asked": text, "tools": trace, "pending": reply.pending, "confirmed": None,
                   "answer": reply.text})
        return reply

    def confirm(self, yes: bool) -> Reply:
        p, self.pending = self.pending, None
        if not p:
            return Reply("There's nothing waiting for a yes.")
        if time.monotonic() - p["at"] > PENDING_FOR:   # covers the Yes button and Ctrl+Y too
            self._add({"role": "tool", "tool_name": p["name"], "content": "It expired before the user answered."})
            return Reply("That expired; ask again.")
        if yes:
            try:
                text = tools.call(p["name"], p["args"])
            except Exception as e:
                text = f"That didn't work: {e}"
            self._add({"role": "tool", "tool_name": p["name"], "content": f"The user said yes. Result: {text}"})
        else:
            text = "Okay, I won't."
            self._add({"role": "tool", "tool_name": p["name"], "content": "The user said no; it wasn't run."})
        log.write({"asked": p["question"], "tools": [{"name": p["name"], "args": p["args"],
                   "result": text[:300] if yes else ""}], "pending": None, "confirmed": yes, "answer": text})
        return Reply(text, None, [p["name"]] if yes else [])

    # ------------------------------------------------------------ loop

    def _cfg(self) -> Config:
        return self.config or load_config()

    def _add(self, m: dict) -> None:
        self.history.append(m)
        self.history = self.history[-HISTORY:]
        while self.history and self.history[0]["role"] == "tool":   # never start on an orphan tool result
            self.history.pop(0)

    def _drop_pending(self, why: str) -> None:
        self._add({"role": "tool", "tool_name": self.pending["name"], "content": why})
        self.pending = None

    def _loop(self, used: list, trace: list) -> Reply:
        cfg = self._cfg()
        for _ in range(ROUNDS + 1):
            try:
                m = self._chat(cfg)
            except AIError as e:
                return Reply(str(e), None, used)
            calls = m.get("tool_calls") or []
            self._add({"role": "assistant", "content": m.get("content", ""), **({"tool_calls": calls} if calls else {})})
            if not calls:
                return Reply(_clean(m.get("content", "")), None, used)
            for i, c in enumerate(calls):
                fn = c.get("function") or {}
                name, args = fn.get("name", ""), fn.get("arguments", {})
                try:
                    t, clean = tools.check(name, args)
                    if t.confirm:
                        question = t.describe(**clean) if t.describe else f"Run {name}?"
                        self.pending = {"name": name, "args": clean, "question": question, "at": time.monotonic()}
                        for later in calls[i + 1:]:
                            self._add({"role": "tool", "tool_name": (later.get("function") or {}).get("name", ""),
                                       "content": "Not run: waiting for the user's yes on another step."})
                        return Reply(f"{question} (yes/no)", question, used)
                    result = t.func(**clean)
                    used.append(name)
                except Exception as e:   # bad calls go back to the AI as text
                    result = f"Error: {e}"
                trace.append({"name": name, "args": args, "result": str(result)[:300]})
                self._add({"role": "tool", "tool_name": name, "content": str(result)})
        return Reply("I couldn't finish that; try asking more simply.", None, used)

    def _chat(self, cfg: Config) -> dict:
        u = urlsplit(cfg.ollama_url)
        try:   # fail fast when Ollama isn't there
            socket.create_connection((u.hostname, u.port or 80), timeout=5).close()
        except OSError:
            raise AIError(OLLAMA_DOWN)
        body = json.dumps({"model": cfg.model, "stream": False, "tools": tools.schemas(),
                           "messages": [{"role": "system", "content": SYSTEM}, *self.history]}).encode()
        req = urllib.request.Request(cfg.ollama_url.rstrip("/") + "/api/chat", body,
                                     headers={"Content-Type": "application/json"})
        try:
            with urllib.request.urlopen(req, timeout=120) as r:
                return json.loads(r.read()).get("message") or {}
        except urllib.error.HTTPError as e:
            detail = e.read().decode("utf-8", "replace")
            if e.code == 404 or "not found" in detail:
                raise AIError(f"The model {cfg.model} isn't installed: ollama pull {cfg.model}")
            raise AIError(f"The AI had a problem: {detail[:200]}")
        except (OSError, ValueError):
            raise AIError(OLLAMA_DOWN)


def _clean(text: str) -> str:
    return re.sub(r"<think>.*?</think>", "", text or "", flags=re.S).strip()
