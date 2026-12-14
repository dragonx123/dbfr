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
    minecraft_host: str = ""    # SSH login of the PC running the Minecraft container, e.g. you@minipc
    log: bool = True
    shortcut: str = "Meta+Space"
    tts_url: str = ""           # Kokoro (OpenAI-compatible), e.g. http://localhost:8880/v1: spoken answers
    stt_url: str = ""           # speech-to-text server; empty = Whisper inside Nexus
    voice: bool = False         # hold to talk, talk shortcut, wake word
    wake_word: bool = True
    wake_model: str = ""        # empty = your hey_nexus.onnx, else the ready-made "Hey Jarvis"
    wake_threshold: float = 0.5
    stt_model: str = "Systran/faster-whisper-small"
    whisper_model: str = "small.en"
    tts_voice: str = "af_heart"
    talk_shortcut: str = "Meta+Shift+Space"
    satellite_port: int = 0     # Byte and other satellites, home network only; 0 = off
    satellite_key: str = ""     # their secret (the installer makes it); never logged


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
