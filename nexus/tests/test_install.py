import re
import subprocess
from pathlib import Path

HERE = Path(__file__).resolve().parent.parent
INSTALL = (HERE / "install.sh").read_text()


def test_installer_is_valid_bash():
    assert subprocess.run(["bash", "-n", str(HERE / "install.sh")]).returncode == 0


def test_installer_safety():
    for want in ("visudo -cf", "read -rs", "umask 077", "--needed", "--uninstall"):
        assert want in INSTALL, want
    for bad in ('echo "$key"', "echo $key", "set -x"):
        assert bad not in INSTALL, bad


def test_minecraft_stops_cleanly():
    unit = (HERE / "systemd" / "nexus-minecraft.service").read_text()
    assert "send-keys -t minecraft stop" in unit and "Type=forking" in unit
    # its own tmux server: never the user's own tmux sessions
    for use in re.findall(r"tmux [^;']*", unit):
        assert "-L nexus-minecraft" in use, use
    assert "tmux attach -t minecraft" not in INSTALL + (HERE / "README.md").read_text()


def test_installer_sets_up_the_mini_pc_with_its_own_key():
    assert 'ssh-keygen -q -t ed25519 -N "" -C nexus-minecraft -f "$mc_key"' in INSTALL
    assert "setup-minecraft.sh nexus-minipc/minecraft_key.pub" in INSTALL
    assert '"minecraft_host": os.environ["NX_MCHOST"]' in INSTALL


def test_installer_survives_ollama_not_running():
    for line in INSTALL.splitlines():
        if "ollama list" in line:
            assert "||" in line, line


def test_no_addresses_in_repo_files():
    ip = re.compile(r"\b(?!127\.0\.0\.1\b)\d{1,3}\.\d{1,3}\.\d{1,3}\.\d{1,3}\b")
    for p in HERE.rglob("*"):
        if p.is_file() and "__pycache__" not in p.parts and ".pytest_cache" not in p.parts:
            assert not ip.search(p.read_text(errors="ignore")), p


def test_voice_setup_checks_its_downloads():
    assert "sha256sum -c --status" in INSTALL and '--no-deps "openwakeword==' in INSTALL
    sums = dict(reversed(l.split()) for l in INSTALL.split("<<'SUMS'\n")[1].split("SUMS\n")[0].splitlines())
    assert set(sums) == {"melspectrogram.onnx", "embedding_model.onnx", "hey_jarvis_v0.1.onnx"}
    assert all(len(s) == 64 for s in sums.values())
    assert (HERE / "nexus-talk.desktop").read_text().count("nexus talk") == 1
