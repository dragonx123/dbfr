"""Things Nexus does on the PC right away: open apps, music, GPU status, Minecraft."""
import configparser
import difflib
import os
import re
from pathlib import Path

from . import run
from .config import load_config
from .registry import ToolError, tool


# ---------------------------------------------------------------- apps

def _app_dirs() -> list[Path]:
    home = os.environ.get("XDG_DATA_HOME") or str(Path.home() / ".local" / "share")
    dirs = os.environ.get("XDG_DATA_DIRS") or "/usr/local/share:/usr/share"
    return [Path(home) / "applications"] + [Path(d) / "applications" for d in dirs.split(":") if d]


def list_apps() -> list[tuple[str, str, str]]:
    """(name, file id, path) for every app in the menu; your own entries win over system ones."""
    seen, apps = set(), []
    for d in _app_dirs():
        for p in sorted(d.glob("**/*.desktop")) if d.is_dir() else []:
            fid = p.relative_to(d).as_posix()[:-len(".desktop")].replace("/", "-")
            if fid in seen:
                continue
            seen.add(fid)
            cp = configparser.ConfigParser(interpolation=None, strict=False)
            cp.optionxform = str
            try:
                cp.read(p, encoding="utf-8")
                e = cp["Desktop Entry"]
            except (configparser.Error, KeyError, UnicodeDecodeError):
                continue
            if e.get("NoDisplay", "").lower() == "true" or e.get("Hidden", "").lower() == "true":
                continue
            if e.get("Type", "Application") != "Application" or not e.get("Name"):
                continue
            apps.append((e["Name"], fid, str(p)))
    return apps


def find_app(name: str) -> list[tuple[str, str, str]]:
    q = name.strip().lower()
    apps = list_apps()
    for test in (lambda a: q in (a[0].lower(), a[1].lower()),
                 lambda a: q in a[0].lower() or q in a[1].lower()):
        hits = [a for a in apps if test(a)]
        if hits:
            return sorted(hits, key=lambda a: a[0].lower())
    close = difflib.get_close_matches(q, [a[0].lower() for a in apps], n=5, cutoff=0.75)
    return [a for c in close for a in apps if a[0].lower() == c][:5]


@tool("open_app", "Open an app from the PC's menu by name, e.g. Steam or Firefox.",
      {"name": {"type": "string", "description": "The app's name"}}, ["name"])
def open_app(name: str) -> str:
    hits = find_app(name)
    if not hits:
        return f"I can't find an app called {name}."
    if len(hits) > 1:
        return "Which one? " + ", ".join(a[0] for a in hits[:5])
    app_name, _, path = hits[0]
    r = run.cmd(["kioclient", "exec", path])
    if r.code == 127:
        r = run.cmd(["gio", "launch", path])
    if r.code != 0:
        return f"Couldn't open {app_name}: {(r.err or r.out).strip()[:200]}"
    return f"Opened {app_name}."


# ---------------------------------------------------------------- music

_MUSIC = {"play_pause": ["play-pause"], "next": ["next"], "previous": ["previous"],
          "now_playing": ["metadata", "--format", "{{artist}} - {{title}} ({{status}})"]}


@tool("music", "Control the music or video that's playing: play_pause, next, previous, or now_playing.",
      {"action": {"type": "string", "enum": list(_MUSIC)}}, ["action"])
def music(action: str) -> str:
    r = run.cmd(["playerctl", *_MUSIC[action]])
    if r.code != 0:
        return "No music player is running."
    return r.out.strip() if action == "now_playing" else "Done."


@tool("volume", "Read the volume, or set it to a level from 0 to 150 percent.",
      {"level": {"type": "integer", "description": "Percent, 0-150; leave out to read it"}})
def volume(level: int | None = None) -> str:
    sink = "@DEFAULT_AUDIO_SINK@"
    if level is None:
        r = run.cmd(["wpctl", "get-volume", sink])
        m = re.search(r"([\d.]+)", r.out)
        if r.code != 0 or not m:
            return "Couldn't read the volume."
        return f"Volume {round(float(m.group(1)) * 100)}%" + (" (muted)" if "MUTED" in r.out else "")
    if not 0 <= level <= 150:
        raise ToolError("volume level must be 0-150")
    r = run.cmd(["wpctl", "set-volume", sink, f"{level}%"])
    return f"Volume set to {level}%." if r.code == 0 else "Couldn't set the volume."


# ---------------------------------------------------------------- GPU

@tool("gpu_status", "The graphics card's temperature, load, memory use and which programs use it.")
def gpu_status() -> str:
    r = run.cmd(["nvidia-smi", "--query-gpu=name,temperature.gpu,utilization.gpu,memory.used,memory.total",
                 "--format=csv,noheader,nounits"])
    if r.code != 0 or not r.out.strip():
        return f"Couldn't read the GPU: {(r.err or 'no output').strip()[:200]}"
    try:
        name, temp, load, used, total = [x.strip() for x in r.out.splitlines()[0].split(",")]
        used_gb, total_gb = float(used) / 1024, float(total) / 1024
    except ValueError:
        return "Couldn't read the GPU: unexpected nvidia-smi output"
    name = name.replace("NVIDIA ", "").replace("GeForce ", "")
    line = f"{name}: {temp}°C, {load}% load, {used_gb:.1f} of {total_gb:.1f} GB VRAM."
    a = run.cmd(["nvidia-smi", "--query-compute-apps=process_name,used_memory", "--format=csv,noheader,nounits"])
    procs = []
    for row in a.out.splitlines() if a.code == 0 else []:
        try:
            pname, mem = row.rsplit(",", 1)
            procs.append((float(mem), os.path.basename(pname.strip())))
        except ValueError:
            continue
    if procs:
        procs.sort(reverse=True)
        line += " Using it: " + ", ".join(f"{n} {m / 1024:.1f} GB" for m, n in procs[:5])
    return line


# ---------------------------------------------------------------- Minecraft

NOT_SET_UP = "Minecraft isn't set up yet: re-run the Nexus installer."
UNIT = "nexus-minecraft"
# The mini PC only accepts these words from Nexus's key (nexus/minipc/nexus-mc-ssh); the host is the user's setting.
HOST_RE = re.compile(r"^(?:[A-Za-z0-9._][A-Za-z0-9._-]*@)?[A-Za-z0-9][A-Za-z0-9.-]*$")
BAD_HOST = "The Minecraft mini PC login in Nexus's settings looks wrong: re-run the Nexus installer."


def remote_mc(word: str, timeout: float = 30):
    """Run one fixed word (status/start/stop/restart/players) on the mini PC. Returns run.Result or a message."""
    from .config import config_path
    host = load_config().minecraft_host
    if not HOST_RE.match(host):
        return BAD_HOST
    key = config_path().parent / "minecraft_key"
    r = run.cmd(["ssh", "-i", str(key), "-o", "BatchMode=yes", "-o", "ConnectTimeout=5", "-o", "IdentitiesOnly=yes",
                 "-o", "StrictHostKeyChecking=accept-new", "--", host, word], timeout=timeout)
    if r.code == 255:
        return "Can't reach the mini PC: " + r.err.strip()[:200]
    return r


def mc_do(word: str, ok: str, timeout: float = 120) -> str:
    """start/stop/restart, on the mini PC if one is set, else the PC's own service."""
    if load_config().minecraft_host:
        r = remote_mc(word, timeout)
        if isinstance(r, str):
            return r
    elif load_config().minecraft_script:
        r = run.cmd(["systemctl", "--user", word, UNIT], timeout=timeout)
    else:
        return NOT_SET_UP
    return ok if r.code == 0 else f"That didn't work: {(r.err or r.out).strip()[:200]}"


@tool("minecraft", "Start the Minecraft server, check whether it's running, or see who's playing.",
      {"action": {"type": "string", "enum": ["start", "status", "players"]}}, ["action"])
def minecraft(action: str) -> str:
    if action not in ("start", "status", "players"):
        raise ToolError("action must be start, status or players")
    cfg = load_config()
    if action == "start":
        return mc_do("start", "Starting the Minecraft server.")
    if cfg.minecraft_host:
        r = remote_mc(action)
        if isinstance(r, str):
            return r
        if action == "players":
            return r.out.strip()[:500] if r.code == 0 else f"Couldn't ask the server: {(r.err or r.out).strip()[:200]}"
        state = r.out.strip()
        if state == "missing":
            return "There's no Minecraft container on the mini PC."
        return "Minecraft server is running." if state == "running" else "Minecraft server is stopped."
    if not cfg.minecraft_script:
        return NOT_SET_UP
    if action == "players":
        return "Seeing who's playing only works for a server on the mini PC."
    r = run.cmd(["systemctl", "--user", "is-active", UNIT])
    return "Minecraft server is running." if r.out.strip() == "active" else "Minecraft server is stopped."


@tool("minecraft_stop", "Stop the Minecraft server cleanly (asks the user first).",
      confirm=True, describe=lambda: "Stop the Minecraft server?")
def minecraft_stop() -> str:
    return mc_do("stop", "Minecraft server stopped.")
