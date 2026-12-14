import json
import os
import stat

from nexus import config, log, run


def test_config_defaults_and_file(tmp_home):
    p = tmp_home / ".config" / "nexus" / "config.toml"
    assert config.load_config(p).model == "qwen3:8b"
    p.parent.mkdir(parents=True)
    p.write_text('model = "gemma3:12b"\nagent_key = "k"\nbogus = 1\n')
    os.chmod(p, 0o644)
    c = config.load_config(p)
    assert c.model == "gemma3:12b" and c.agent_key == "k"
    assert stat.S_IMODE(p.stat().st_mode) == 0o600
    assert config.load_config().agent_key == "k"   # default path follows XDG_CONFIG_HOME


def test_run_missing_program_and_timeout():
    r = run.cmd(["nexus-no-such-prog"])
    assert r.code == 127 and "isn't installed" in r.err
    assert run.cmd(["sleep", "5"], timeout=0.2).code == 124


def test_run_bad_bytes():
    assert run.cmd(["printf", "\\377ok"]).out.endswith("ok")


def test_log_writes_and_can_be_off(tmp_home):
    log.write({"asked": "a"})
    log.write({"asked": "b"})
    f = tmp_home / ".local" / "share" / "nexus" / "log.jsonl"
    lines = [json.loads(x) for x in f.read_text().splitlines()]
    assert [x["asked"] for x in lines] == ["a", "b"] and "ts" in lines[0]
    f.unlink()
    cfg = tmp_home / ".config" / "nexus" / "config.toml"
    cfg.parent.mkdir(parents=True)
    cfg.write_text("log = false\n")
    log.write({"asked": "c"})
    assert not f.exists()


def test_fake_run_prefix(fake_run):
    fake_run.on(["systemctl", "--user"], out="a")
    fake_run.on(["systemctl", "--user", "restart"], out="b")
    assert run.cmd(["systemctl", "--user", "restart", "x"]).out == "b"
    assert run.cmd(["systemctl", "--user", "status"]).out == "a"
    assert len(fake_run.calls) == 2


def test_wakeword_command(tmp_home, capsys):
    from nexus.__main__ import main
    src = tmp_home / "hey_nexus.onnx"
    src.write_bytes(b"model")
    assert main(["wakeword", str(src)]) == 0 and "Hey Nexus" in capsys.readouterr().out
    assert main(["wakeword", str(tmp_home / "missing.onnx")]) == 1
