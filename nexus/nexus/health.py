"""Read-only checks: how the PC is doing, recent errors, and why something crashed."""
import json
import os
import re
import shutil
from collections import OrderedDict
from datetime import datetime, timedelta
from pathlib import Path

from . import run
from .actions import gpu_status
from .registry import tool

MEMINFO = "/proc/meminfo"
UPTIME = "/proc/uptime"
ROOT_HELPER = ["sudo", "-n", "/usr/local/lib/nexus/nexus-root"]
SINCE = ["today", "1h", "6h", "24h", "boot"]
_JOURNAL_SINCE = {"today": ["-S", "today"], "1h": ["-S", "-1h"], "6h": ["-S", "-6h"],
                  "24h": ["-S", "-24h"], "boot": ["-b"]}
NO_ACCESS = ("I can't read the system log: add yourself to the wheel group, then log out and back in:\n"
             "sudo usermod -aG wheel $USER")


# ---------------------------------------------------------------- health

def _cpu() -> str:
    r = run.cmd(["sensors", "-j"])
    if r.code != 0:
        raise RuntimeError((r.err or "sensors failed").strip()[:120])
    chips = json.loads(r.out)
    temp = None
    for chip, data in chips.items():
        if chip.startswith("k10temp") and isinstance(data.get("Tctl"), dict):
            temp = data["Tctl"].get("temp1_input")
            break
    if temp is None:
        for chip, data in chips.items():
            if chip.startswith(("k10temp", "coretemp")):
                temp = next((v for f in data.values() if isinstance(f, dict)
                             for k, v in f.items() if k.endswith("_input")), None)
                if temp is not None:
                    break
    if temp is None:
        raise RuntimeError("no CPU sensor found")
    load = " / ".join(f"{x:.1f}" for x in os.getloadavg())
    return f"{temp:.0f}°C, load {load}"


def _ram() -> str:
    info = {}
    for line in Path(MEMINFO).read_text().splitlines():
        k, _, v = line.partition(":")
        info[k] = int(v.split()[0])
    used = (info["MemTotal"] - info["MemAvailable"]) / 1048576
    return f"{used:.1f} of {info['MemTotal'] / 1048576:.1f} GB used"


def _disk() -> str:
    parts, seen = [], set()
    for path in ("/", str(Path.home())):
        dev = os.stat(path).st_dev
        if dev in seen:
            continue
        seen.add(dev)
        u = shutil.disk_usage(path)
        pct = u.free / u.total * 100
        parts.append(f"{path} {u.free / 1e9:.0f} GB free ({pct:.0f}%)" + (" — low" if pct < 10 else ""))
    return ", ".join(parts)


def _drives() -> str:
    r = run.cmd([*ROOT_HELPER, "smart"], timeout=60)
    if r.code != 0:
        raise RuntimeError("re-run the Nexus installer")
    return ", ".join(r.out.split("\n")).strip(", ") or "no drives found"


def _failed() -> str:
    names = []
    for args in (["systemctl", "--failed", "--plain", "--no-legend"],
                 ["systemctl", "--user", "--failed", "--plain", "--no-legend"]):
        r = run.cmd(args)
        names += [line.split()[0] for line in r.out.splitlines() if line.strip()]
    return ", ".join(names) or "none"


def _uptime() -> str:
    secs = int(float(Path(UPTIME).read_text().split()[0]))
    d, rest = divmod(secs, 86400)
    return (f"{d} d " if d else "") + f"{rest // 3600} h {rest % 3600 // 60} min"


@tool("pc_health", "A health check of the PC: CPU and GPU temperature and load, RAM, disk space, "
      "drive health, failed services, and uptime.")
def pc_health() -> str:
    lines = []
    for label, part in (("CPU", _cpu), ("GPU", lambda: gpu_status().split(". Using")[0]),
                        ("RAM", _ram), ("Disk", _disk), ("Drives", _drives),
                        ("Failed services", _failed), ("Uptime", _uptime)):
        try:
            lines.append(f"{label}: {part()}")
        except Exception as e:  # one broken check never hides the others
            lines.append(f"{label}: couldn't check ({e})")
    return "\n".join(lines)


# ---------------------------------------------------------------- errors

_LINE = re.compile(r"^(\S+) \S+ ([^:\[]+?)(?:\[\d+\])?: (.*)$")


def _no_access(r) -> bool:
    text = (r.err + r.out).lower()
    return "no journal files were found" in text or (r.code == 1 and "permission" in text)


@tool("recent_errors", "Errors and warnings from the system log, grouped, for: today, 1h, 6h, 24h, or boot.",
      {"since": {"type": "string", "enum": SINCE}})
def recent_errors(since: str = "today") -> str:
    r = run.cmd(["journalctl", "-p", "warning", *_JOURNAL_SINCE[since],
                 "-o", "short-iso", "--no-pager", "-q", "-n", "3000"], timeout=30)
    if _no_access(r):
        return NO_ACCESS
    groups: "OrderedDict[tuple, list]" = OrderedDict()
    total = 0
    for line in r.out.splitlines():
        if not line.strip() or line.startswith("-- "):
            continue
        total += 1
        m = _LINE.match(line)
        unit, msg = (m.group(2)[:40], m.group(3)) if m else ("log", line)
        key = (unit, msg[:200])
        groups.setdefault(key, [0, ""])
        groups[key][0] += 1
        groups[key][1] = m.group(1) if m else ""
        groups.move_to_end(key)
    if not total:
        return f"No warnings or errors since {since}."
    ranked = sorted(enumerate(groups.items()), key=lambda x: (-x[1][1][0], -x[0]))  # most repeats, then newest
    rows = [f"{n}× {unit}: {msg}" for _, ((unit, msg), (n, _)) in ranked][:30]
    return "\n".join([f"{total} warnings/errors since {since} ({len(groups)} kinds):", *rows])


# ---------------------------------------------------------------- crashes

def _clip(text: str, lines: int = 40, chars: int = 4000) -> str:
    return "\n".join(text.strip().splitlines()[:lines])[:chars]


def _core_since(since: str) -> str:
    if since == "boot":
        up = float(Path(UPTIME).read_text().split()[0])
        return f"-{int(up)}s"
    return _JOURNAL_SINCE[since][1]


@tool("why_crashed", "Look for why an app or the PC crashed: crash records, the log around the crash, "
      "NVIDIA GPU errors and out-of-memory kills. app is optional (e.g. java, steam).",
      {"app": {"type": "string"}, "since": {"type": "string", "enum": SINCE}})
def why_crashed(app: str = "", since: str = "24h") -> str:
    sections = []
    r = run.cmd(["coredumpctl", "list", "--no-pager", "--no-legend", "-q", "-S", _core_since(since)])
    rows = [line.split() for line in r.out.splitlines() if line.strip()]
    rows = [t for t in rows if len(t) >= 9 and (not app or app.lower() in " ".join(t[9:]).lower()
                                                 or app.lower() in t[-2].lower())]
    if rows:
        newest = max(rows, key=lambda t: f"{t[1]} {t[2]}")
        info = run.cmd(["coredumpctl", "info", "--no-pager", newest[4]])
        sections.append("Crashes:\n" + _clip("\n".join(" ".join(t) for t in rows)) +
                        f"\n\nNewest crash (PID {newest[4]}):\n" + _clip(info.out, 60))
        try:
            when = datetime.strptime(f"{newest[1]} {newest[2]}", "%Y-%m-%d %H:%M:%S")
            a, b = (when - timedelta(minutes=2)), (when + timedelta(minutes=2))
            around = run.cmd(["journalctl", "-p", "warning", "-S", f"{a:%Y-%m-%d %H:%M:%S}",
                              "-U", f"{b:%Y-%m-%d %H:%M:%S}", "-o", "short-iso", "--no-pager", "-q", "-n", "40"])
            if around.out.strip():
                sections.append("Log around then:\n" + _clip(around.out))
        except ValueError:
            pass
    kernel_since = _JOURNAL_SINCE[since]
    xid = run.cmd(["journalctl", "-k", *kernel_since, "-g", "NVRM: Xid", "--no-pager", "-q", "-o", "short-iso"])
    if xid.out.strip():
        sections.append("NVIDIA errors:\n" + _clip(xid.out))
    oom = run.cmd(["journalctl", "-k", *kernel_since, "-g", "Out of memory|oom-kill|Killed process",
                   "--no-pager", "-q", "-o", "short-iso"])
    oomd = run.cmd(["journalctl", "-u", "systemd-oomd", *kernel_since, "-g", "Killed|kill", "--no-pager", "-q"])
    if oom.out.strip() or oomd.out.strip():
        sections.append("Out of memory:\n" + _clip(oom.out + "\n" + oomd.out))
    if not sections:
        return f"No crashes, GPU errors or out-of-memory kills since {since}."
    return "\n\n".join(sections)
