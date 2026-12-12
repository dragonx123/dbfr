"""Settings from ~/.config/nexus/config.toml (written by the installer, readable only by you)."""
import os
import tomllib
from dataclasses import dataclass, fields
from pathlib import Path


@dataclass(frozen=True)
class Config:
    ollama_url: str = "http://127.0.0.1:11434"
    model: str = "qwen3:8b"
    brain_url: str = ""
    agent_key: str = ""
    minecraft_dir: str = ""
    minecraft_script: str = ""
    log: bool = True
    shortcut: str = "Meta+Space"
    tts_url: str = ""
    stt_url: str = ""


def config_path() -> Path:
    base = os.environ.get("XDG_CONFIG_HOME") or str(Path.home() / ".config")
    return Path(base) / "nexus" / "config.toml"


def load_config(path: Path | None = None) -> Config:
    path = Path(path) if path else config_path()
    try:
        raw = path.read_bytes()
    except FileNotFoundError:
        return Config()
    if path.stat().st_mode & 0o077:     # it holds the agent key: keep it private
        os.chmod(path, 0o600)
    data = tomllib.loads(raw.decode("utf-8", "replace"))
    known = {f.name for f in fields(Config)}
    return Config(**{k: v for k, v in data.items() if k in known})
