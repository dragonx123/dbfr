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
TALK_DESKTOP="$HOME/.local/share/applications/nexus-talk.desktop"
WAKE_URL="https://github.com/dscripka/openWakeWord/releases/download/v0.5.1"

say() { printf '\n== %s\n' "$*"; }

uninstall() {
    say "Removing Nexus"
    systemctl --user disable --now nexus.service nexus-minecraft.service 2>/dev/null || true
    rm -f "$UNITS/nexus.service" "$UNITS/nexus-minecraft.service" "$DESKTOP" "$TALK_DESKTOP" "$LAUNCHER"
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
sudo pacman -S --needed --noconfirm git openssh python python-pyside6 tmux playerctl lm_sensors smartmontools \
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
ask minecraft_host "Minecraft on your mini PC (Docker): its SSH login, e.g. you@minipc (blank if it's on this PC or none)"
mc_host="$REPLY_VALUE"; mc_dir=""; mc_script=""
if [ -n "$mc_host" ]; then
    [[ "$mc_host" =~ ^([A-Za-z0-9._][A-Za-z0-9._-]*@)?[A-Za-z0-9][A-Za-z0-9.-]*$ ]] || \
        { echo "That doesn't look like an SSH login (you@minipc)."; exit 1; }
else
    ask minecraft_dir "Minecraft server folder on this PC (blank to skip)"; mc_dir="$REPLY_VALUE"
    if [ -n "$mc_dir" ]; then ask minecraft_script "Minecraft start script or command"; mc_script="$REPLY_VALUE"; fi
fi
case "$mc_dir$mc_script" in *'"'*|*'%'*|*'$'*) echo "Please use a folder and script without \" % or \$ in them."; exit 1 ;; esac
ask shortcut "Shortcut key"; shortcut="${REPLY_VALUE:-Meta+Space}"
ask voice "Turn on voice: hold to talk, a talk shortcut, spoken answers and the wake word? (yes/no)"
case "$REPLY_VALUE" in [Yy]*|True|true) voice=yes ;; *) voice=no ;; esac
stt_url=""; tts_url=""; talk_key=""
if [ "$voice" = yes ]; then
    ask stt_url "Speech-to-text server, e.g. your Whisper server http://…:8000/v1 (blank: Whisper runs inside Nexus)"; stt_url="$REPLY_VALUE"
    ask tts_url "Kokoro voice server for spoken answers, e.g. http://…:8880/v1 (blank: answers are only shown)"; tts_url="$REPLY_VALUE"
    ask talk_shortcut "Talk shortcut (opens Nexus and listens)"; talk_key="${REPLY_VALUE:-Meta+Shift+Space}"
    sat_now="$(current satellite_port)"; case "$sat_now" in ""|0) sat_def=no ;; *) sat_def=yes ;; esac
    read -r -p "Let Byte (the desk cat) talk to Nexus over your home network? (yes/no) [$sat_def]: " sat
    case "${sat:-$sat_def}" in [Yy]*) sat=yes ;; *) sat=no ;; esac
fi
[ "$voice" = yes ] || sat=no

umask 077
mkdir -p "$(dirname "$CONF")"
NX_BRAIN="$brain_url" NX_KEY="$key" NX_MODEL="$model" NX_MCDIR="$mc_dir" NX_MCSCRIPT="$mc_script" NX_MCHOST="$mc_host" \
NX_SHORTCUT="$shortcut" NX_VOICE="$voice" NX_STT="$stt_url" NX_TTS="$tts_url" NX_TALK="$talk_key" NX_SAT="$sat" \
python - "$CONF" <<'PY'
import json, os, sys, tomllib
path = sys.argv[1]
old = tomllib.load(open(path, "rb")) if os.path.exists(path) else {}
new = {**old, "brain_url": os.environ["NX_BRAIN"], "model": os.environ["NX_MODEL"],
       "minecraft_dir": os.environ["NX_MCDIR"], "minecraft_script": os.environ["NX_MCSCRIPT"],
       "minecraft_host": os.environ["NX_MCHOST"],
       "shortcut": os.environ["NX_SHORTCUT"], "voice": os.environ["NX_VOICE"] == "yes"}
if new["voice"]:
    new.update(stt_url=os.environ["NX_STT"], tts_url=os.environ["NX_TTS"], talk_shortcut=os.environ["NX_TALK"])
new["satellite_port"] = 8790 if os.environ["NX_SAT"] == "yes" else 0
if new["satellite_port"] and len(str(new.get("satellite_key", ""))) < 16:
    import secrets
    new["satellite_key"] = secrets.token_urlsafe(24)   # Byte's own key, separate from the agent key
if os.environ["NX_KEY"]:
    new["agent_key"] = os.environ["NX_KEY"]
with open(path, "w") as f:
    for k, v in new.items():
        f.write(f"{k} = {json.dumps(v) if isinstance(v, str) else str(v).lower()}\n")
PY
chmod 600 "$CONF"
umask 022
[ -n "$key" ] || [ "$had_key" = yes ] || echo "(No agent key saved: Nexus works, but can't read your notes.)"

if [ "$voice" = yes ]; then
    say "Voice: microphone, wake word and speech to text"
    sudo pacman -S --needed --noconfirm alsa-utils pipewire python-numpy python-requests python-tqdm || true
    sudo pacman -S --needed --noconfirm python-onnxruntime || "$VENV/bin/pip" install -q onnxruntime || \
        echo "Couldn't install onnxruntime: the wake word won't work (hold to talk still does)."
    "$VENV/bin/pip" install -q --no-deps "openwakeword==0.6.0" || echo "Couldn't install openWakeWord: no wake word."
    if [ -z "$stt_url" ]; then
        "$VENV/bin/pip" install -q faster-whisper || \
            echo "Couldn't install Whisper here. Set a speech-to-text server instead (re-run this installer)."
    fi
    mkdir -p "$DATA/models"
    while read -r sum name; do
        f="$DATA/models/$name"
        printf '%s  %s\n' "$sum" "$f" | sha256sum -c --status 2>/dev/null && continue
        if curl -fsSL -o "$f.part" "$WAKE_URL/$name" && printf '%s  %s\n' "$sum" "$f.part" | sha256sum -c --status; then
            mv "$f.part" "$f"
        else
            rm -f "$f.part"; echo "Couldn't download $name (or it didn't match): no wake word."
        fi
    done <<'SUMS'
ba2b0e0f8b7b875369a2c89cb13360ff53bac436f2895cced9f479fa65eb176f melspectrogram.onnx
70d164290c1d095d1d4ee149bc5e00543250a7316b59f31d056cff7bd3075c1f embedding_model.onnx
94a13cfe60075b132f6a472e7e462e8123ee70861bc3fb58434a73712ee0d2cb hey_jarvis_v0.1.onnx
SUMS
fi

if [ -n "$mc_host" ]; then
    say "Minecraft on the mini PC"
    mc_key="$(dirname "$CONF")/minecraft_key"
    [ -f "$mc_key" ] || ssh-keygen -q -t ed25519 -N "" -C nexus-minecraft -f "$mc_key"
    read -r -p "Set up the mini PC now? It may ask for your password there a few times. (yes/no) [yes]: " mc_now
    case "${mc_now:-yes}" in
        [Yy]*)
            ssh "$mc_host" 'rm -rf nexus-minipc' && scp -q -r "$REPO/nexus/minipc" "$mc_host:nexus-minipc" && \
            scp -q "$mc_key.pub" "$mc_host:nexus-minipc/minecraft_key.pub" && \
            ssh -t "$mc_host" 'sudo bash nexus-minipc/setup-minecraft.sh nexus-minipc/minecraft_key.pub; rm -rf nexus-minipc' || \
                echo "Couldn't set up the mini PC. Re-run this installer when it's on, or see Minecraft in the Nexus README." ;;
        *) echo "Later: re-run this installer, or follow \"Minecraft on the mini PC\" in the Nexus README." ;;
    esac
fi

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
if [ "$voice" = yes ]; then sed "s|@HOME@|$HOME|g" "$REPO/nexus/nexus-talk.desktop" > "$TALK_DESKTOP"; else rm -f "$TALK_DESKTOP"; fi
systemctl --user daemon-reload
systemctl --user enable --now nexus.service
systemctl --user restart nexus.service
kwriteconfig6 --file kglobalshortcutsrc --group services --group nexus-show.desktop --key _launch "$shortcut" || true
[ "$voice" = yes ] && { kwriteconfig6 --file kglobalshortcutsrc --group services --group nexus-talk.desktop --key _launch "$talk_key" || true; }

say "Checks"
id -nG | grep -qwE 'wheel|systemd-journal|adm' || \
    echo "Nexus can't read the system log yet. Run this, then log out and back in:  sudo usermod -aG wheel $(id -un)"
if command -v ollama >/dev/null; then
    ollama list | awk 'NR>1{print $1}' | grep -qxF "$model" || echo "Get the AI model first:  ollama pull $model"
else
    echo "Ollama isn't installed: sudo pacman -S ollama-cuda; and sudo systemctl enable --now ollama"
fi
[ -n "$mc_script" ] && echo "Minecraft now runs as a service. Its console:  tmux -L nexus-minecraft attach -t minecraft   (leave with Ctrl+B then D)"

if [ "$voice" = yes ]; then
    [ -f "$DATA/models/hey_nexus.onnx" ] && phrase="Hey Nexus" || phrase="Hey Jarvis"
    echo "Voice: hold 🎙 in the window, press $talk_key, or say \"$phrase\"."
    [ "$phrase" = "Hey Jarvis" ] && echo "To make it \"Hey Nexus\", train the wake word once: see \"Hey Nexus\" in the Nexus README."
fi

if [ "$sat" = yes ]; then
    say "Byte"
    dev="$(ip route show default | awk '{print $5; exit}')"
    pc_ip="$(ip -4 -o addr show dev "$dev" | awk '{split($4, a, "/"); print a[1]; exit}')"
    lan="$(ip -4 -o route show dev "$dev" scope link | awk '{print $1; exit}')"
    if command -v ufw >/dev/null && sudo ufw status | grep -q "Status: active"; then
        [ -n "$lan" ] && sudo ufw allow proto tcp from "$lan" to any port 8790 comment "Nexus satellites" >/dev/null
        echo "Firewall: port 8790 is open to your home network ($lan) only."
    fi
    echo "Put these 3 lines in byte/byte/secrets.h, then upload the sketch to Byte again:"
    echo "  #define NEXUS_HOST \"$pc_ip\""
    echo "  #define NEXUS_PORT 8790"
    echo "  #define NEXUS_KEY  \"$(current satellite_key)\""
    echo "(The key is only for Byte. Keep it out of chats and GitHub; secrets.h isn't uploaded.)"
fi

say "Nexus is ready: press $shortcut"
echo "If the shortcut does nothing, log out and back in, or set it in System Settings → Shortcuts → Nexus."
