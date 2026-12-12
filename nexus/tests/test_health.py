import json

import pytest

from nexus import health
from nexus.registry import ToolError, call

ROOT = ["sudo", "-n", "/usr/local/lib/nexus/nexus-root"]
SENSORS = json.dumps({"k10temp-pci-00c3": {"Adapter": "PCI adapter", "Tctl": {"temp1_input": 55.0}},
                      "nvme-pci-0100": {"Composite": {"temp1_input": 41.9}}})
GPU = "NVIDIA GeForce RTX 4070 SUPER, 61, 34, 9318, 12282\n"


@pytest.fixture
def proc(tmp_path, monkeypatch):
    mem = tmp_path / "meminfo"
    mem.write_text("MemTotal:       33554432 kB\nMemFree:  1 kB\nMemAvailable:   20971520 kB\n")
    up = tmp_path / "uptime"
    up.write_text("11520.5 20000.0\n")
    monkeypatch.setattr(health, "MEMINFO", str(mem))
    monkeypatch.setattr(health, "UPTIME", str(up))


def test_pc_health_all_parts(proc, fake_run):
    fake_run.on(["sensors", "-j"], out=SENSORS)
    fake_run.on(["nvidia-smi", "--query-gpu=name,temperature.gpu,utilization.gpu,memory.used,memory.total"], out=GPU)
    fake_run.on([*ROOT, "smart"], out="nvme0n1 PASSED\n")
    fake_run.on(["systemctl", "--failed"], out="bluetooth.service loaded failed failed Bluetooth\n")
    fake_run.on(["systemctl", "--user", "--failed"], out="")
    out = call("pc_health", {})
    for want in ("CPU: 55", "12.0 of 32.0 GB", "nvme0n1 PASSED", "bluetooth.service", "3 h 12 min", "RTX 4070"):
        assert want in out, (want, out)
    assert out.splitlines()[0].startswith("CPU:")


def test_pc_health_parts_fail_independently(proc, fake_run):
    fake_run.on([*ROOT, "smart"], code=1, err="sudo: a password is required")
    out = call("pc_health", {})
    assert "CPU: couldn't check" in out and "re-run the Nexus installer" in out
    assert "12.0 of 32.0 GB" in out and "3 h 12 min" in out


def journal_line(i, msg, unit="kwin_wayland", pid=900):
    return f"2026-12-12T10:{i // 60 % 60:02d}:{i % 60:02d}+0000 pc {unit}[{pid}]: {msg}"


def test_recent_errors_groups_and_trims(fake_run):
    lines = [journal_line(i, "Failed to get DRM device, retrying") for i in range(2500)]
    lines += [journal_line(i, f"distinct problem {i} " + "x" * 400, unit="u" * 80) for i in range(499)]
    lines.append(journal_line(9, "bad byte � here"))
    fake_run.on(["journalctl", "-p", "warning"], out="\n".join(lines) + "\n")
    out = call("recent_errors", {"since": "today"})
    rows = out.splitlines()
    assert rows[0].startswith("3000 warnings/errors since today (")
    assert any(r.startswith("2500× kwin_wayland: Failed to get DRM device") for r in rows)
    assert len(rows) <= 31 and all(len(r) <= 260 for r in rows)
    assert "-n" in fake_run.calls[0] and "3000" in fake_run.calls[0]
    assert fake_run.calls[0][fake_run.calls[0].index("-S") + 1] == "today"


def test_recent_errors_bad_since_and_no_access(fake_run):
    with pytest.raises(ToolError):
        call("recent_errors", {"since": "yesterday"})
    fake_run.on(["journalctl"], code=1, err="Failed to open journal: Permission denied")
    assert "sudo usermod -aG wheel $USER" in call("recent_errors", {})
    call("recent_errors", {"since": "boot"})
    assert "-b" in fake_run.calls[-1]


CORES = ("Sat 2026-12-12 21:14:03 GMT  4242 1000 1000 SIGSEGV present  /usr/bin/java   5.1M\n"
         "Sat 2026-12-12 20:01:00 GMT  3001 1000 1000 SIGABRT present  /usr/bin/kate   1.0M\n")


def test_why_crashed_sections(fake_run):
    fake_run.on(["coredumpctl", "list"], out=CORES)
    fake_run.on(["coredumpctl", "info"], out="Signal: 11 (SEGV)\n" * 100)
    fake_run.on(["journalctl", "-p", "warning"], out="2026-12-12T21:14:01+0000 pc java[4242]: OutOfMemoryError\n")
    fake_run.on(["journalctl", "-k", "-S", "-24h", "-g", "NVRM: Xid"],
                out="2026-12-12T21:13:59+0000 pc kernel: NVRM: Xid (PCI:0000:01:00): 79, GPU has fallen off the bus\n")
    fake_run.on(["journalctl", "-k", "-S", "-24h", "-g", "Out of memory|oom-kill|Killed process"],
                out="2026-12-12T21:14:02+0000 pc kernel: Out of memory: Killed process 4242 (java)\n")
    out = call("why_crashed", {"app": "java"})
    for want in ("Crashes", "4242", "NVIDIA errors", "79, GPU has fallen off", "Out of memory", "OutOfMemoryError"):
        assert want in out, want
    assert "3001" not in out
    assert ["coredumpctl", "info", "--no-pager", "4242"] in fake_run.calls
    assert out.count("Signal: 11") <= 60 and len(out) < 4 * 4200
    around = [c for c in fake_run.calls if c[:3] == ["journalctl", "-p", "warning"]][0]
    assert "2026-12-12 21:12:03" in around and "2026-12-12 21:16:03" in around
    oomd = [c for c in fake_run.calls if c[:3] == ["journalctl", "-u", "systemd-oomd"]][0]
    assert "-g" in oomd  # only its kill lines, not "Started systemd-oomd"


def test_why_crashed_nothing(fake_run):
    for p in (["coredumpctl"], ["journalctl"]):
        fake_run.on(p, out="")
    assert call("why_crashed", {"since": "today"}) == "No crashes, GPU errors or out-of-memory kills since today."
