"""A local log of what you asked and what Nexus did (never leaves the PC; `log = false` turns it off)."""
import json
import os
from datetime import datetime
from pathlib import Path

from .config import load_config


def log_path() -> Path:
    base = os.environ.get("XDG_DATA_HOME") or str(Path.home() / ".local" / "share")
    return Path(base) / "nexus" / "log.jsonl"


def write(entry: dict) -> None:
    if not load_config().log:
        return
    p = log_path()
    p.parent.mkdir(parents=True, exist_ok=True)
    with p.open("a", encoding="utf-8") as f:
        f.write(json.dumps({"ts": datetime.now().isoformat(timespec="seconds"), **entry}) + "\n")
