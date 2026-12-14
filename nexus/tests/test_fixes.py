import importlib.machinery
import importlib.util
import json
import os
import signal
import types
from pathlib import Path

import pytest

from nexus import fixes
from nexus.registry import REGISTRY, ToolError, call, check

ROOT = ["sudo", "-n", "/usr/local/lib/nexus/nexus-root"]


def test_fix_tools_all_need_yes():
    fix = [t for n, t in REGISTRY.items() if n.startswith("fix_")]
    assert len(fix) == 7
    assert all(t.confirm and t.describe for t in fix)
    others = {n for n, t in REGISTRY.items() if t.confirm and not n.startswith("fix_")}
    assert others <= {"minecraft_stop", "write_note", "append_note"}
    assert REGISTRY["fix_restart_audio"].describe() == "Restart audio (PipeWire)?"


def test_no_tool_runs_free_form_commands():
    for t in REGISTRY.values():
        assert not ({"command", "cmd", "shell", "script", "argv"} & set(t.params)), t.name


def test_simple_fixes(tmp_home, fake_run):
    cfg = tmp_home / ".config" / "nexus" / "config.toml"
    cfg.parent.mkdir(parents=True)
    cfg.write_text('minecraft_script = "/srv/mc/start.sh"\n')
    fake_run.on(["systemctl"])
    call("fix_restart_audio", {})
    assert fake_run.calls[-1] == ["systemctl", "--user", "restart", "pipewire", "pipewire-pulse", "wireplumber"]
    call("fix_restart_desktop", {})
    assert fake_run.calls[-1] == ["systemctl", "--user", "restart", "plasma-plasmashell"]
    call("fix_restart_minecraft", {})
    assert fake_run.calls[-1] == ["systemctl", "--user", "restart", "nexus-minecraft"]
    fake_run.on(ROOT)
    call("fix_clean_package_cache", {})
    assert fake_run.calls[-1] == [*ROOT, "clean-cache"]


@pytest.fixture
def procs(tmp_path, monkeypatch):
    for pid, comm, argv0 in ((11, "steam", "/usr/bin/steam"), (12, "steamwebhelper", "/x/steamwebhelper"),
                             (13, "firefox", "/usr/lib/firefox/firefox"), (14, "systemd", "/usr/lib/systemd/systemd"),
                             (os.getpid(), "python3", "/usr/bin/python3")):
        d = tmp_path / str(pid)
        d.mkdir()
        (d / "comm").write_text(comm + "\n")
        (d / "cmdline").write_bytes(argv0.encode() + b"\0--flag\0")
    class Killed(list):
        pass
    killed = Killed()
    state = {"alive": set()}

    def fake_open(pid):
        state["alive"].add(pid)
        return pid

    def fake_send(fd, sig):
        if sig == 0 and fd not in state["alive"]:
            raise ProcessLookupError
        if sig:
            killed.append((fd, sig))
        if sig == signal.SIGTERM and state.get("term_works", True):
            state["alive"].discard(fd)
        if sig == signal.SIGKILL and state.get("kill_denied"):
            raise PermissionError

    monkeypatch.setattr(fixes, "PROC", str(tmp_path))
    monkeypatch.setattr(fixes, "_pidfd", fake_open)
    monkeypatch.setattr(fixes, "_send", fake_send)
    monkeypatch.setattr(fixes, "_close", lambda fd: None)
    monkeypatch.setattr(fixes, "WAIT", 0.1)
    killed.state = state
    return killed


def test_kill_app(procs):
    t, a = check("fix_kill_app", {"name": "Steam"})
    assert t.describe(**a) == "Close Steam (PIDs 11)? Unsaved work in it is lost."
    assert "Closed" in call("fix_kill_app", {"name": "steam"})
    assert procs == [(11, signal.SIGTERM)]
    t, a = check("fix_kill_app", {"name": "blender"})
    with pytest.raises(ToolError, match="Nothing called blender is running."):
        t.describe(**a)
    assert call("fix_kill_app", {"name": "blender"}) == "Nothing called blender is running."
    assert procs == [(11, signal.SIGTERM)]


def test_restart_service_rules(fake_run):
    fake_run.on(["systemctl", "--user", "--failed"], out="syncthing.service loaded failed failed Sync\n")
    fake_run.on(["systemctl", "--failed"], out="bluetooth.service loaded failed failed BT\n")
    fake_run.on(["systemctl", "--user", "restart"])
    fake_run.on(ROOT)
    call("fix_restart_service", {"unit": "syncthing"})
    assert fake_run.calls[-1] == ["systemctl", "--user", "restart", "--", "syncthing.service"]
    call("fix_restart_service", {"unit": "bluetooth.service"})
    assert fake_run.calls[-1] == [*ROOT, "restart-failed", "bluetooth.service"]
    with pytest.raises(ToolError, match="isn't a failed service"):
        call("fix_restart_service", {"unit": "sshd"})
    n = len(fake_run.calls)
    with pytest.raises(ToolError):
        call("fix_restart_service", {"unit": "x; rm -rf ~"})
    assert len(fake_run.calls) == n


def test_system_update_preview_and_run(fake_run):
    fake_run.on(["checkupdates"], out="linux 6.18.1-1 -> 6.18.2-1\nmesa 1 -> 2\n")
    fake_run.on(["paru", "-Qua"], out="spotify 1.2 -> 1.3\n")
    fake_run.on(["paru", "--version"], out="paru v2")
    fake_run.on(["konsole"])
    t, a = check("fix_system_update", {})
    assert t.describe() == ("Update 3 packages (linux, mesa, spotify)? A terminal opens; "
                            "answer its questions there.")
    assert call("fix_system_update", {}) == "Opened the update in a terminal."
    assert fake_run.calls[-1] == ["konsole", "--hold", "-e", "paru", "-Syu"]
    fake_run.on(["checkupdates"], code=2)
    fake_run.on(["paru", "-Qua"], code=1)
    with pytest.raises(ToolError, match="Everything is up to date."):
        t.describe()


def test_system_update_without_paru(fake_run):
    fake_run.on(["checkupdates"], out="linux 1 -> 2\n")
    fake_run.on(["konsole"])
    call("fix_system_update", {})
    assert fake_run.calls[-1] == ["konsole", "--hold", "-e", "sudo", "pacman", "-Syu"]


def load_root_helper():
    path = Path(__file__).resolve().parent.parent / "root" / "nexus-root"
    loader = importlib.machinery.SourceFileLoader("nexus_root", str(path))
    mod = importlib.util.module_from_spec(importlib.util.spec_from_loader("nexus_root", loader))
    loader.exec_module(mod)
    return mod


def fake_sub(answers):
    calls = []

    def run(argv, **kw):
        calls.append(argv)
        for prefix, out in answers.items():
            if tuple(argv[:len(prefix)]) == prefix:
                return types.SimpleNamespace(returncode=0, stdout=out, stderr="")
        return types.SimpleNamespace(returncode=0, stdout="", stderr="")
    run.calls = calls
    return run


def test_root_helper(capsys):
    h = load_root_helper()
    run = fake_sub({("systemctl", "is-failed"): "active\n"})
    assert h.main(["restart-failed", "sshd.service"], run=run) == 2
    assert not any(c[:2] == ["systemctl", "restart"] for c in run.calls)
    run = fake_sub({("systemctl", "is-failed"): "failed\n"})
    assert h.main(["restart-failed", "sshd.service"], run=run) == 0
    assert ["systemctl", "restart", "--", "sshd.service"] in run.calls
    assert h.main(["restart-failed", "x;rm"], run=run) == 64
    assert h.main(["rm", "-rf", "/"], run=run) == 64
    assert h.main([], run=run) == 64
    run = fake_sub({("lsblk",): "nvme0n1 disk\nsda disk\nsr0 rom\n",
                    ("smartctl", "-H", "-j", "/dev/nvme0n1"): json.dumps({"smart_status": {"passed": True}}),
                    ("smartctl", "-H", "-j", "/dev/sda"): json.dumps({"smart_status": {"passed": False}})})
    capsys.readouterr()
    assert h.main(["smart"], run=run) == 0
    assert capsys.readouterr().out.splitlines() == ["nvme0n1 PASSED", "sda FAILED"]
    run = fake_sub({})
    assert h.main(["clean-cache"], run=run) == 0 and run.calls == [["paccache", "-rk2"]]


def test_kill_app_refuses_risky_names(procs, tmp_path):
    for bad in ("", " ", "x", "a/b"):
        with pytest.raises(ToolError):
            check("fix_kill_app", {"name": bad})[0].describe(name=bad)
        with pytest.raises(ToolError):
            call("fix_kill_app", {"name": bad})
    with pytest.raises(ToolError, match="desktop session"):
        call("fix_kill_app", {"name": "systemd"})
    assert call("fix_kill_app", {"name": "python3"}) == "Nothing called python3 is running."  # never Nexus itself
    for pid in range(100, 125):
        d = tmp_path / str(pid)
        d.mkdir()
        (d / "comm").write_text("worker\n")
        (d / "cmdline").write_bytes(b"worker\0")
    with pytest.raises(ToolError, match="too many"):
        call("fix_kill_app", {"name": "worker"})
    assert procs == []


def test_kill_app_survives_stubborn_and_denied(procs):
    procs.state["term_works"] = False
    procs.state["kill_denied"] = True
    assert call("fix_kill_app", {"name": "steam"}) == "Closed steam."
    assert procs == [(11, signal.SIGTERM), (11, signal.SIGKILL)]


def test_unit_names_cant_be_options(fake_run):
    with pytest.raises(ToolError):
        call("fix_restart_service", {"unit": "--help.service"})
    h = load_root_helper()
    run = fake_sub({("systemctl", "is-failed"): "failed\n"})
    assert h.main(["restart-failed", "--help.service"], run=run) == 64 and run.calls == []
    h.main(["restart-failed", "sshd.service"], run=run)
    assert run.calls == [["systemctl", "is-failed", "--", "sshd.service"],
                         ["systemctl", "restart", "--", "sshd.service"]]


def test_smart_skips_zram(capsys):
    h = load_root_helper()
    run = fake_sub({("lsblk",): "zram0 disk\nnvme0n1 disk\n",
                    ("smartctl", "-H", "-j", "/dev/nvme0n1"): json.dumps({"smart_status": {"passed": True}})})
    capsys.readouterr()
    h.main(["smart"], run=run)
    assert capsys.readouterr().out.splitlines() == ["nvme0n1 PASSED"]
