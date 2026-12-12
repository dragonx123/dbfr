"""Known fixes. Every one needs the user's yes (`confirm=True`); add new ones here, with a test."""
import os
import re
import signal
import time
from pathlib import Path

from . import run
from .registry import ToolError, tool

PROC = "/proc"
ROOT_HELPER = ["sudo", "-n", "/usr/local/lib/nexus/nexus-root"]
UNIT_RE = re.compile(r"^[A-Za-z0-9@_:][A-Za-z0-9@._:-]*\.(service|socket|timer)$")


def _done(r, ok: str) -> str:
    return ok if r.code == 0 else f"That didn't work: {(r.err or r.out).strip()[:300]}"


@tool("fix_restart_audio", "Fix broken sound by restarting PipeWire (asks the user first).",
      confirm=True, describe=lambda: "Restart audio (PipeWire)?")
def fix_restart_audio() -> str:
    return _done(run.cmd(["systemctl", "--user", "restart", "pipewire", "pipewire-pulse", "wireplumber"]),
                 "Restarted audio.")


@tool("fix_restart_desktop", "Restart the KDE desktop shell (panel, wallpaper) if it froze (asks first).",
      confirm=True, describe=lambda: "Restart the KDE desktop shell? Open windows stay open.")
def fix_restart_desktop() -> str:
    return _done(run.cmd(["systemctl", "--user", "restart", "plasma-plasmashell"]), "Restarted the desktop shell.")


# ---------------------------------------------------------------- kill an app

# Parts of the desktop session: closing these logs you out or breaks the desktop.
PROTECTED = {"systemd", "kwin_wayland", "kwin_x11", "plasmashell", "ksmserver", "kded6", "pipewire",
             "pipewire-pulse", "wireplumber", "dbus-daemon", "dbus-broker", "xwayland", "sddm", "startplasma-wayland"}
MAX_PIDS = 20
WAIT = 5.0
_pidfd, _close = os.pidfd_open, os.close


def _send(fd: int, sig: int) -> None:
    signal.pidfd_send_signal(fd, sig)


def _check_name(name: str) -> str:
    q = name.strip().lower()
    if len(q) < 2 or "/" in q:
        raise ToolError("give the app's program name, e.g. steam")
    if q in PROTECTED or q.startswith(("kwin", "pipewire", "dbus")):
        raise ToolError(f"I won't close {name}: it's part of your desktop session")
    return q


def _matches(name: str) -> list[int]:
    q, me, mine = _check_name(name), os.getuid(), {os.getpid(), os.getppid()}
    pids = []
    for d in Path(PROC).iterdir():
        if not d.name.isdigit() or int(d.name) in mine:
            continue
        try:
            if d.stat().st_uid != me:
                continue
            comm = (d / "comm").read_text().strip().lower()
            argv0 = (d / "cmdline").read_bytes().split(b"\0")[0].decode("utf-8", "replace")
        except OSError:
            continue
        if q in (comm, os.path.basename(argv0).lower()):
            pids.append(int(d.name))
    if len(pids) > MAX_PIDS:
        raise ToolError(f"too many programs called {name} ({len(pids)}); close it from its own window")
    return sorted(pids)


def _describe_kill(name: str) -> str:
    pids = _matches(name)
    if not pids:
        raise ToolError(f"Nothing called {name} is running.")   # nothing to ask a yes for
    return f"Close {name} (PIDs {', '.join(map(str, pids))})? Unsaved work in it is lost."


def _alive(fd: int) -> bool:
    try:
        _send(fd, 0)
        return True
    except ProcessLookupError:
        return False
    except OSError:
        return True


@tool("fix_kill_app", "Close a frozen app by its program name, e.g. steam (asks the user first).",
      {"name": {"type": "string"}}, ["name"], confirm=True, describe=_describe_kill)
def fix_kill_app(name: str) -> str:
    fds = []
    for pid in _matches(name):
        try:   # a pidfd keeps pointing at THIS process even if its PID gets reused
            fds.append(_pidfd(pid))
        except OSError:
            pass
    if not fds:
        return f"Nothing called {name} is running."
    try:
        for fd in fds:
            try:
                _send(fd, signal.SIGTERM)
            except OSError:
                pass
        deadline = time.monotonic() + WAIT
        while time.monotonic() < deadline and any(_alive(fd) for fd in fds):
            time.sleep(0.1)
        for fd in fds:
            if _alive(fd):
                try:
                    _send(fd, signal.SIGKILL)
                except OSError:
                    pass
    finally:
        for fd in fds:
            _close(fd)
    return f"Closed {name}."


# ---------------------------------------------------------------- services

def _unit(unit: str) -> str:
    unit = unit.strip()
    if "." not in unit:
        unit += ".service"
    if not UNIT_RE.match(unit):
        raise ToolError(f"{unit!r} isn't a service name")
    return unit


def _failed(user: bool) -> set[str]:
    r = run.cmd(["systemctl", *(["--user"] if user else []), "--failed", "--plain", "--no-legend"])
    return {line.split()[0] for line in r.out.splitlines() if line.strip()}


@tool("fix_restart_service", "Restart a service that has failed (from pc_health's failed list; asks first).",
      {"unit": {"type": "string"}}, ["unit"], confirm=True,
      describe=lambda unit: f"Restart the failed service {unit}?")
def fix_restart_service(unit: str) -> str:
    unit = _unit(unit)
    if unit in _failed(user=True):
        return _done(run.cmd(["systemctl", "--user", "restart", "--", unit]), f"Restarted {unit}.")
    if unit in _failed(user=False):
        return _done(run.cmd([*ROOT_HELPER, "restart-failed", unit], timeout=150), f"Restarted {unit}.")
    raise ToolError(f"{unit} isn't a failed service")


@tool("fix_clean_package_cache", "Free disk space by deleting old package downloads (asks first).",
      confirm=True, describe=lambda: "Delete old package downloads (keeps the last 2 of each)?")
def fix_clean_package_cache() -> str:
    r = run.cmd([*ROOT_HELPER, "clean-cache"], timeout=120)
    return _done(r, (r.out.strip().splitlines() or ["Cleaned the package cache."])[-1])


# ---------------------------------------------------------------- updates

def _has_paru() -> bool:
    return run.cmd(["paru", "--version"]).code != 127


def _pending_updates() -> list[str]:
    names = []
    r = run.cmd(["checkupdates"], timeout=60)
    if r.code == 0:
        names += [line.split()[0] for line in r.out.splitlines() if line.strip()]
    if _has_paru():
        a = run.cmd(["paru", "-Qua"], timeout=60)
        if a.code == 0:
            names += [line.split()[0] for line in a.out.splitlines() if line.strip()]
    return names


def _describe_update() -> str:
    names = _pending_updates()
    if not names:
        raise ToolError("Everything is up to date.")   # nothing to ask a yes for
    shown = ", ".join(names[:15]) + (", …" if len(names) > 15 else "")
    return f"Update {len(names)} packages ({shown})? A terminal opens; answer its questions there."


@tool("fix_system_update", "Update the system (official and AUR packages) in a terminal the user watches "
      "(asks first and shows what will change).", confirm=True, describe=_describe_update)
def fix_system_update() -> str:
    argv = ["paru", "-Syu"] if _has_paru() else ["sudo", "pacman", "-Syu"]
    r = run.spawn(["konsole", "--hold", "-e", *argv])
    return "Opened the update in a terminal." if r.code == 0 else f"Couldn't open a terminal: {r.err}"


@tool("fix_restart_minecraft", "Restart the Minecraft server (asks first).", confirm=True,
      describe=lambda: "Restart the Minecraft server? Players get disconnected.")
def fix_restart_minecraft() -> str:
    return _done(run.cmd(["systemctl", "--user", "restart", "nexus-minecraft"], timeout=120),
                 "Restarted the Minecraft server.")
