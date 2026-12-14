"""The mini PC side of Minecraft control: Nexus's SSH key can only send one word from a fixed list."""
import os
import subprocess
from pathlib import Path

import pytest

HERE = Path(__file__).resolve().parent.parent / "minipc"
WORDS = ["status", "start", "stop", "restart", "players"]


def fake(bin_dir: Path, name: str, log: Path, out: str = ""):
    p = bin_dir / name
    p.write_text(f'#!/bin/sh\necho "{name} $*" >> "{log}"\nprintf "{out}"\n')
    p.chmod(0o755)


@pytest.fixture
def box(tmp_path):
    b = tmp_path / "bin"
    b.mkdir()
    log = tmp_path / "log"
    env = {**os.environ, "PATH": f"{b}:/usr/bin:/bin"}
    return b, log, env


def test_ssh_wrapper_passes_only_known_words(box):
    b, log, env = box
    fake(b, "sudo", log)
    for w in WORDS:
        r = subprocess.run([str(HERE / "nexus-mc-ssh")], env={**env, "SSH_ORIGINAL_COMMAND": w})
        assert r.returncode == 0
    assert log.read_text().splitlines() == [f"sudo -n /usr/local/bin/nexus-mc {w}" for w in WORDS]
    log.unlink()
    for bad in ["", "status; rm -rf ~", "stop now", "bash", "status\nstart", "$(reboot)"]:
        r = subprocess.run([str(HERE / "nexus-mc-ssh")], env={**env, "SSH_ORIGINAL_COMMAND": bad},
                           capture_output=True)
        assert r.returncode == 2, bad
    assert not log.exists()


def helper(tmp_path) -> Path:
    h = tmp_path / "nexus-mc"
    h.write_text((HERE / "nexus-mc").read_text().replace("@CONTAINER@", "minecraft")
                 .replace("@DIR@", str(tmp_path / "mc")))
    h.chmod(0o755)
    return h


def test_helper_runs_fixed_docker_commands(box, tmp_path):
    b, log, env = box
    fake(b, "docker", log, out="running\\n")
    h = helper(tmp_path)
    for w in ["status", "stop", "restart", "players", "start"]:
        assert subprocess.run([str(h), w], env=env, capture_output=True).returncode == 0
    assert log.read_text().splitlines() == [
        "docker inspect -f {{.State.Status}} minecraft", "docker stop -t 60 minecraft",
        "docker restart -t 60 minecraft", "docker exec minecraft rcon-cli list", "docker start minecraft"]
    (tmp_path / "mc").mkdir()
    (tmp_path / "mc" / "docker-compose.yml").write_text("services: {}\n")
    log.unlink()
    subprocess.run([str(h), "start"], env=env, check=True)
    assert log.read_text() == "docker compose up -d --quiet-pull\n"
    assert subprocess.run([str(h), "rm"], env=env, capture_output=True).returncode == 2


def test_helper_says_missing_without_container(box, tmp_path):
    b, log, env = box
    (b / "docker").write_text("#!/bin/sh\nexit 1\n")
    (b / "docker").chmod(0o755)
    r = subprocess.run([str(helper(tmp_path)), "status"], env=env, capture_output=True, text=True)
    assert r.stdout.strip() == "missing"


def test_setup_locks_the_key_down():
    s = (HERE / "setup-minecraft.sh").read_text()
    assert 'restrict,command="/usr/local/bin/nexus-mc-ssh"' in s
    assert "for w in status start stop restart players" in s
    assert "NOPASSWD: /usr/local/bin/nexus-mc %s" in s and "visudo -cf" in s
    assert "ssh-ed25519" in s
    assert subprocess.run(["bash", "-n", str(HERE / "setup-minecraft.sh")]).returncode == 0
