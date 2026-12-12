#!/usr/bin/env bash
# Nexus installer for the PC (CachyOS / Arch, KDE). Run it with bash, from any shell:
#   bash ~/.local/share/nexus/repo/nexus/install.sh             install or update (safe to re-run)
#   bash ~/.local/share/nexus/repo/nexus/install.sh --uninstall  remove (keeps settings and log)
#   bash ~/.local/share/nexus/repo/nexus/install.sh --purge      remove everything
set -euo pipefail

REPO_URL="https://github.com/dragonx123/dbfr"
DATA="$HOME/.local/share/nexus"
REPO="$DATA/repo"
VENV="$DATA/venv"
CONF="${XDG_CONFIG_HOME:-$HOME/.config}/nexus/config.toml"
UNITS="${XDG_CONFIG_HOME:-$HOME/.config}/systemd/user"
HELPER=/usr/local/lib/nexus/nexus-root
SUDOERS=/etc/sudoers.d/nexus
LAUNCHER="$HOME/.local/bin/nexus"
DESKTOP="$HOME/.local/share/applications/nexus-show.desktop"

say() { printf '\n== %s\n' "$*"; }

uninstall() {
    say "Removing Nexus"
    systemctl --user disable --now nexus.service nexus-minecraft.service 2>/dev/null || true
    rm -f "$UNITS/nexus.service" "$UNITS/nexus-minecraft.service" "$DESKTOP" "$LAUNCHER"
    systemctl --user daemon-reload || true
    sudo rm -f "$SUDOERS" "$HELPER"
    sudo rmdir /usr/local/lib/nexus 2>/dev/null || true
    if [ "${1:-}" = "--purge" ]; then
        rm -rf "$DATA" "$(dirname "$CONF")"
        echo "Removed Nexus, its settings and its log."
    else
        echo "Removed Nexus. Settings ($CONF) and the log ($DATA/log.jsonl) were kept."
    fi
}

case "${1:-}" in
    --uninstall|--purge) uninstall "${1:-}"; exit 0 ;;
    "") ;;
    *) echo "usage: bash install.sh [--uninstall|--purge]"; exit 64 ;;
esac

say "Installing the programs Nexus uses"
sudo pacman -S --needed --noconfirm git python python-pyside6 tmux playerctl lm_sensors smartmontools \
    pacman-contrib konsole kde-cli-tools

say "Getting the code"
mkdir -p "$DATA"
if [ -d "$REPO/.git" ]; then git -C "$REPO" pull --ff-only --quiet; else git clone --quiet "$REPO_URL" "$REPO"; fi
[ -d "$VENV" ] || python -m venv --system-site-packages "$VENV"
mkdir -p "$(dirname "$LAUNCHER")"
printf '#!/bin/sh\nexport PYTHONPATH="%s"\nexec "%s" -m nexus "$@"\n' "$REPO/nexus" "$VENV/bin/python" > "$LAUNCHER"
chmod 755 "$LAUNCHER"

say "Settings (press Enter to keep what's in brackets)"
current() {  # print one current setting, never the agent key
    [ -f "$CONF" ] || return 0
    python - "$CONF" "$1" <<'PY'
import sys, tomllib
print(tomllib.load(open(sys.argv[1], "rb")).get(sys.argv[2], ""))
PY
}
ask() {  # ask NAME "question" -> sets REPLY_VALUE
    local now; now="$(current "$1")"
    read -r -p "$2 [${now}]: " REPLY_VALUE
    REPLY_VALUE="${REPLY_VALUE:-$now}"
}
ask brain_url "Brain address (the one you open in the browser, e.g. https://…:8443)"; brain_url="$REPLY_VALUE"
had_key=no; [ -n "$(current agent_key)" ] && had_key=yes
read -rs -p "Agent key (BRAIN_AGENT_TOKEN from the NAS; Enter keeps the saved one; hidden): " key; echo
if command -v ollama >/dev/null; then echo "Models you have:"; ollama list 2>/dev/null | awk 'NR>1{print "  " $1}' || true; fi
ask model "Ollama model"; model="${REPLY_VALUE:-qwen3:8b}"
ask minecraft_dir "Minecraft server folder (blank to skip)"; mc_dir="$REPLY_VALUE"
mc_script=""
if [ -n "$mc_dir" ]; then ask minecraft_script "Minecraft start script or command"; mc_script="$REPLY_VALUE"; fi
case "$mc_dir$mc_script" in *'"'*|*'%'*|*'$'*) echo "Please use a folder and script without \" % or \$ in them."; exit 1 ;; esac
ask shortcut "Shortcut key"; shortcut="${REPLY_VALUE:-Meta+Space}"

umask 077
mkdir -p "$(dirname "$CONF")"
NX_BRAIN="$brain_url" NX_KEY="$key" NX_MODEL="$model" NX_MCDIR="$mc_dir" NX_MCSCRIPT="$mc_script" \
NX_SHORTCUT="$shortcut" python - "$CONF" <<'PY'
import json, os, sys, tomllib
path = sys.argv[1]
old = tomllib.load(open(path, "rb")) if os.path.exists(path) else {}
new = {**old, "brain_url": os.environ["NX_BRAIN"], "model": os.environ["NX_MODEL"],
       "minecraft_dir": os.environ["NX_MCDIR"], "minecraft_script": os.environ["NX_MCSCRIPT"],
       "shortcut": os.environ["NX_SHORTCUT"]}
if os.environ["NX_KEY"]:
    new["agent_key"] = os.environ["NX_KEY"]
with open(path, "w") as f:
    for k, v in new.items():
        f.write(f"{k} = {json.dumps(v) if isinstance(v, str) else str(v).lower()}\n")
PY
chmod 600 "$CONF"
umask 022
[ -n "$key" ] || [ "$had_key" = yes ] || echo "(No agent key saved: Nexus works, but can't read your notes.)"

say "Admin helper (does only 3 things: drive health, restart a failed service, clean package cache)"
sudo install -d -m 755 -o root -g root /usr/local/lib/nexus
sudo install -m 755 -o root -g root "$REPO/nexus/root/nexus-root" "$HELPER"
tmp="$(mktemp)"
printf '%s ALL=(root) NOPASSWD: %s\n' "$(id -un)" "$HELPER" > "$tmp"
if sudo visudo -cf "$tmp" >/dev/null; then
    sudo install -m 440 -o root -g root "$tmp" "$SUDOERS"
else
    echo "The sudoers rule didn't check out, so it wasn't installed (drive health won't work)."
fi
rm -f "$tmp"

say "Background services and the shortcut"
mkdir -p "$UNITS" "$(dirname "$DESKTOP")"
cp "$REPO/nexus/systemd/nexus.service" "$UNITS/"
if [ -n "$mc_script" ]; then
    sed -e "s|@MC_DIR@|$mc_dir|g" -e "s|@MC_SCRIPT@|$mc_script|g" \
        "$REPO/nexus/systemd/nexus-minecraft.service" > "$UNITS/nexus-minecraft.service"
fi
sed "s|@HOME@|$HOME|g" "$REPO/nexus/nexus-show.desktop" > "$DESKTOP"
systemctl --user daemon-reload
systemctl --user enable --now nexus.service
systemctl --user restart nexus.service
kwriteconfig6 --file kglobalshortcutsrc --group services --group nexus-show.desktop --key _launch "$shortcut" || true

say "Checks"
id -nG | grep -qwE 'wheel|systemd-journal|adm' || \
    echo "Nexus can't read the system log yet. Run this, then log out and back in:  sudo usermod -aG wheel $(id -un)"
if command -v ollama >/dev/null; then
    ollama list | awk 'NR>1{print $1}' | grep -qxF "$model" || echo "Get the AI model first:  ollama pull $model"
else
    echo "Ollama isn't installed: sudo pacman -S ollama-cuda; and sudo systemctl enable --now ollama"
fi
[ -n "$mc_script" ] && echo "Minecraft now runs as a service. Its console:  tmux -L nexus-minecraft attach -t minecraft   (leave with Ctrl+B then D)"

say "Nexus is ready: press $shortcut"
echo "If the shortcut does nothing, log out and back in, or set it in System Settings → Shortcuts → Nexus."
