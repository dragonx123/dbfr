import pytest

from nexus import actions, fixes, health, registry  # noqa: F401
from nexus.registry import REGISTRY, ToolError, call, schemas


def desktop(folder, fid, name, extra=""):
    p = folder / f"{fid}.desktop"
    p.write_text(f"[Desktop Entry]\nType=Application\nName={name}\nExec={fid}\n{extra}")
    return str(p)


@pytest.fixture
def apps(tmp_home, tmp_path, monkeypatch):
    user = tmp_home / ".local" / "share" / "applications"
    user.mkdir(parents=True)
    sysdir = tmp_path / "usr-share"
    (sysdir / "applications").mkdir(parents=True)
    monkeypatch.setenv("XDG_DATA_DIRS", str(sysdir))
    return {
        "firefox": desktop(sysdir / "applications", "firefox", "Firefox"),
        "steam": desktop(sysdir / "applications", "steam", "Steam"),
        "steam-beta": desktop(user, "steam-beta", "Steam (Beta)"),
        "hidden": desktop(user, "hidden", "Secret", "NoDisplay=true\n"),
    }


def test_registry_validates(fake_run):
    fake_run.on(["playerctl"], out="")
    for name, args in (("nope", {}), ("open_app", {}), ("open_app", {"name": "x", "extra": 1}),
                       ("open_app", '{"name": 3}'), ("open_app", "not json")):
        with pytest.raises(ToolError):
            call(name, args)
    call("music", '{"action":"next"}')
    assert fake_run.calls[-1] == ["playerctl", "next"]
    s = {t["function"]["name"]: t["function"] for t in schemas()}
    assert s["open_app"]["parameters"]["required"] == ["name"]
    assert all(t["type"] == "function" for t in schemas())


def test_open_app_exact_fuzzy_ambiguous_missing(apps, fake_run):
    fake_run.on(["kioclient"])
    assert call("open_app", {"name": "firefox"}) == "Opened Firefox."
    assert fake_run.calls[-1] == ["kioclient", "exec", apps["firefox"]]
    assert call("open_app", {"name": "firefx"}) == "Opened Firefox."
    assert call("open_app", {"name": "steam"}) == "Opened Steam."
    assert fake_run.calls[-1] == ["kioclient", "exec", apps["steam"]]
    n = len(fake_run.calls)
    assert call("open_app", {"name": "ste"}) == "Which one? Steam, Steam (Beta)"
    for missing in ("secret", "blender"):
        assert call("open_app", {"name": missing}).startswith("I can't find an app called")
    assert len(fake_run.calls) == n


def test_open_app_falls_back_to_gio(apps, fake_run):
    fake_run.on(["gio"])
    assert call("open_app", {"name": "firefox"}) == "Opened Firefox."
    assert fake_run.calls[-1] == ["gio", "launch", apps["firefox"]]


def test_music_and_volume(fake_run):
    fake_run.on(["playerctl", "metadata"], out="Artist - Title (Playing)\n")
    assert call("music", {"action": "now_playing"}) == "Artist - Title (Playing)"
    fake_run.on(["playerctl", "metadata"], code=1, err="No players found")
    assert call("music", {"action": "now_playing"}) == "No music player is running."
    fake_run.on(["wpctl"])
    call("volume", {"level": 40})
    assert fake_run.calls[-1] == ["wpctl", "set-volume", "@DEFAULT_AUDIO_SINK@", "40%"]
    fake_run.on(["wpctl", "get-volume"], out="Volume: 0.40\n")
    assert call("volume", {}) == "Volume 40%"
    with pytest.raises(ToolError):
        call("volume", {"level": 200})
    with pytest.raises(ToolError):
        call("music", {"action": "explode"})


GPU = "NVIDIA GeForce RTX 4070 SUPER, 61, 34, 9318, 12282\n"
APPS = "/usr/local/bin/ollama, 8090\n/usr/lib/firefox/firefox, 310\n"


def test_gpu_status(fake_run):
    fake_run.on(["nvidia-smi", "--query-gpu=name,temperature.gpu,utilization.gpu,memory.used,memory.total"], out=GPU)
    fake_run.on(["nvidia-smi", "--query-compute-apps=process_name,used_memory"], out=APPS)
    assert call("gpu_status", {}) == ("RTX 4070 SUPER: 61°C, 34% load, 9.1 of 12.0 GB VRAM. "
                                      "Using it: ollama 7.9 GB, firefox 0.3 GB")


def test_minecraft(tmp_home, fake_run):
    assert call("minecraft", {"action": "status"}) == "Minecraft isn't set up yet: re-run the Nexus installer."
    cfg = tmp_home / ".config" / "nexus" / "config.toml"
    cfg.parent.mkdir(parents=True)
    cfg.write_text('minecraft_script = "/srv/mc/start.sh"\n')
    fake_run.on(["systemctl", "--user", "is-active"], out="active\n")
    assert call("minecraft", {"action": "status"}) == "Minecraft server is running."
    fake_run.on(["systemctl", "--user", "is-active"], out="inactive\n", code=3)
    assert call("minecraft", {"action": "status"}) == "Minecraft server is stopped."
    assert REGISTRY["minecraft_stop"].confirm is True
    assert REGISTRY["minecraft_stop"].describe() == "Stop the Minecraft server?"


def _remote(tmp_home, host="me@minipc"):
    cfg = tmp_home / ".config" / "nexus" / "config.toml"
    cfg.parent.mkdir(parents=True, exist_ok=True)
    cfg.write_text(f'minecraft_host = "{host}"\n')
    return ["ssh", "-i", str(tmp_home / ".config" / "nexus" / "minecraft_key"), "-o", "BatchMode=yes",
            "-o", "ConnectTimeout=5", "-o", "IdentitiesOnly=yes", "-o", "StrictHostKeyChecking=accept-new",
            "--", host]


def test_minecraft_on_the_mini_pc(tmp_home, fake_run):
    ssh = _remote(tmp_home)
    fake_run.on(ssh + ["status"], out="running\n")
    assert call("minecraft", {"action": "status"}) == "Minecraft server is running."
    assert fake_run.calls[-1] == ssh + ["status"]
    fake_run.on(ssh + ["status"], out="exited\n")
    assert call("minecraft", {"action": "status"}) == "Minecraft server is stopped."
    fake_run.on(ssh + ["start"])
    assert call("minecraft", {"action": "start"}) == "Starting the Minecraft server."
    fake_run.on(ssh + ["players"], out="There are 2 of a max of 20 players online: Alex, Sam\n")
    assert call("minecraft", {"action": "players"}) == "There are 2 of a max of 20 players online: Alex, Sam"
    fake_run.on(ssh + ["stop"])
    assert call("minecraft_stop", {}) == "Minecraft server stopped."
    assert fake_run.calls[-1] == ssh + ["stop"]
    fake_run.on(ssh + ["restart"])
    call("fix_restart_minecraft", {})
    assert fake_run.calls[-1] == ssh + ["restart"]


def test_minecraft_mini_pc_errors(tmp_home, fake_run):
    ssh = _remote(tmp_home)
    fake_run.on(ssh, code=255, err="ssh: connect to host minipc port 22: Connection timed out\n")
    assert call("minecraft", {"action": "status"}).startswith("Can't reach the mini PC: ssh: connect")
    fake_run.on(ssh + ["status"], out="missing\n")
    assert call("minecraft", {"action": "status"}) == "There's no Minecraft container on the mini PC."
    fake_run.on(ssh + ["players"], code=1, err="Error: No such container\n")
    assert call("minecraft", {"action": "players"}).startswith("Couldn't ask the server")


def test_minecraft_host_must_be_a_plain_login(tmp_home, fake_run):
    _remote(tmp_home, host="-oProxyCommand=touch /tmp/x")
    assert call("minecraft", {"action": "status"}).startswith("The Minecraft mini PC login in Nexus's settings")
    assert fake_run.calls == []


def test_minecraft_players_needs_the_mini_pc(tmp_home, fake_run):
    cfg = tmp_home / ".config" / "nexus" / "config.toml"
    cfg.parent.mkdir(parents=True)
    cfg.write_text('minecraft_script = "/srv/mc/start.sh"\n')
    assert "mini PC" in call("minecraft", {"action": "players"})
