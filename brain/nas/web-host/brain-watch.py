#!/usr/bin/env python3
"""Tells your phone when Brain stops answering. Runs on another computer that's always on (e.g. the mini PC), because
a NAS that's off can't say so itself.

It asks Brain's /health page every 2 minutes. After 3 misses in a row it sends one alert through ntfy, reminds you
once a day while Brain stays down, and says when it's back. The messages hold no addresses, names or notes.

Settings, in ~/.config/brain/watch.env (one NAME=value per line) or the environment:
  BRAIN_WATCH_URL   Brain's address, e.g. http://<nas-ip>:8765
  BRAIN_WATCH_NTFY  where alerts go, e.g. https://ntfy.sh/<a long random name>. Several, separated by spaces: each gets it.
Setup: "Alert when Brain is down" in nas/README.md. Try it with: python3 brain-watch.py --test
"""
import json
import os
import sys
import time
import urllib.error
import urllib.request
from pathlib import Path

ENV_FILE = Path(os.environ.get("BRAIN_WATCH_ENV", Path.home() / ".config" / "brain" / "watch.env"))
UNLOCK = "On the UGREEN: Files, Management, Shared folder management, your Brain folder, Mount."


def settings() -> dict:
    out = {}
    if ENV_FILE.exists():
        for line in ENV_FILE.read_text().splitlines():
            k, eq, v = line.strip().partition("=")
            if eq and not k.startswith("#"):
                out[k.strip()] = v.strip().strip("\"'")
    out.update({k: v for k, v in os.environ.items() if k.startswith("BRAIN_WATCH_") and v})
    return out


def check(url: str) -> str:
    """"" when Brain is fine, else what's wrong, in plain words."""
    try:
        with urllib.request.urlopen(url.rstrip("/") + "/health", timeout=15) as r:
            json.loads(r.read())
        return ""
    except urllib.error.HTTPError as e:
        if e.code == 503:
            return "Brain is on, but its notes folder is empty or locked. " + UNLOCK
        return f"Brain answers with an error ({e.code})."
    except (ConnectionRefusedError, ConnectionResetError):
        return "The NAS is on, but Brain isn't running. After a restart the folder is often still locked. " + UNLOCK
    except urllib.error.URLError as e:
        if isinstance(e.reason, (ConnectionRefusedError, ConnectionResetError)):
            return "The NAS is on, but Brain isn't running. After a restart the folder is often still locked. " + UNLOCK
        return "The NAS can't be reached. It may be off, or off the network."
    except (OSError, ValueError):
        return "The NAS can't be reached, or it answers very slowly."


def send(targets: list, title: str, text: str, priority: str, tag: str) -> bool:
    """True if at least one address took the message."""
    ok = False
    for t in targets:
        try:
            req = urllib.request.Request(t, text.encode(), {"Title": title, "Priority": priority, "Tags": tag})
            urllib.request.urlopen(req, timeout=15).read()
            ok = True
        except (OSError, ValueError) as e:
            print(f"brain-watch: couldn't send an alert: {e}", file=sys.stderr, flush=True)
    return ok


class Watch:
    """Decides when to send what. `tell(title, text, priority, tag)` sends it and says if that worked."""

    def __init__(self, tell, misses: int = 3, again: float = 86400):
        self.tell, self.misses, self.again = tell, misses, again
        self.missed, self.since, self.told = 0, 0.0, 0.0

    def step(self, problem: str, now: float) -> None:
        if not problem:
            if self.told:
                if not self.tell("Brain is back", f"It was down for about {self.age(now)}.", "default", "white_check_mark"):
                    return      # try again next time
            self.missed, self.since, self.told = 0, 0.0, 0.0
            return
        self.missed += 1
        self.since = self.since or now
        if self.missed >= self.misses and (not self.told or now - self.told >= self.again):
            title = "Brain is still down" if self.told else "Brain is down"
            if self.tell(title, f"{problem} (Down for about {self.age(now)}.)", "high", "warning"):
                self.told = now

    def age(self, now: float) -> str:
        m = max(1, round((now - self.since) / 60))
        return f"{m} min" if m < 90 else f"{round(m / 60)} hours" if m < 2880 else f"{round(m / 1440)} days"


def main() -> int:
    s = settings()
    url, targets = s.get("BRAIN_WATCH_URL", ""), s.get("BRAIN_WATCH_NTFY", "").split()
    if not url.startswith("http") or not targets or not all(t.startswith("http") for t in targets):
        print(f"brain-watch: set BRAIN_WATCH_URL and BRAIN_WATCH_NTFY in {ENV_FILE}", file=sys.stderr)
        return 1
    if "--test" in sys.argv:
        problem = check(url)
        print("Brain:", problem or "answering")
        ok = send(targets, "Brain alerts work", "You'll get a message like this if Brain stops answering.", "default", "bell")
        print("Alert:", "sent, check your phone" if ok else "NOT sent")
        return 0 if ok and not problem else 1
    w, every = Watch(lambda *a: send(targets, *a)), max(30, int(s.get("BRAIN_WATCH_EVERY", "120")))
    while True:
        w.step(check(url), time.time())
        time.sleep(every)


if __name__ == "__main__":
    sys.exit(main())
