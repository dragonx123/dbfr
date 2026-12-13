#!/bin/sh
# Brain installer for a UGREEN NAS (UGOS Pro), or any Linux machine with Docker.
#
#   1. Copy the whole `brain` folder into a shared folder on the NAS (e.g. /volume1/brain).
#   2. SSH into the NAS and run:   sudo sh /volume1/brain/nas/install.sh
#
# Safe to run again: it keeps your token and settings, and only asks again if you want to.
#   sudo sh install.sh --update      download newer versions of the containers and restart
#   sudo sh install.sh --uninstall   stop and remove the containers (your notes are NOT touched)
#   sudo sh install.sh --yes         no questions, use defaults / saved settings
set -eu

YES=0 ACTION=install DATA=""
while [ $# -gt 0 ]; do
  case "$1" in
    --yes|-y) YES=1 ;;
    --update) ACTION=update ;;
    --uninstall) ACTION=uninstall ;;
    --data) shift; DATA=${1:-} ;;
    -h|--help) sed -n '2,12p' "$0"; exit 0 ;;
    *) echo "Unknown option: $1 (try --help)"; exit 1 ;;
  esac
  shift
done

say()  { printf '%s\n' "$*"; }
ok()   { printf '  \033[32m✔\033[0m %s\n' "$*"; }
warn() { printf '  \033[33m!\033[0m %s\n' "$*"; }
die()  { printf '\n\033[31m✘ %s\033[0m\n' "$*"; exit 1; }
ask() {  # ask VAR "Question" "default"
  _var=$1 _q=$2 _def=${3-}
  if [ "$YES" = 1 ] || [ ! -r /dev/tty ]; then eval "$_var=\$_def"; return; fi
  if [ -n "$_def" ]; then printf '\n%s\n  [%s] > ' "$_q" "$_def"; else printf '\n%s\n  > ' "$_q"; fi
  read -r _ans </dev/tty || _ans=""
  [ -n "$_ans" ] || _ans=$_def
  eval "$_var=\$_ans"
}

say ""
say "🧠  Brain installer"
say "------------------"

[ "$(id -u)" = 0 ] || die "Please run it with sudo:   sudo sh $0"

SCRIPT_DIR=$(cd "$(dirname "$0")" && pwd)
BRAIN_PATH=$(cd "$SCRIPT_DIR/.." && pwd)
[ -f "$BRAIN_PATH/brain.py" ] && [ -f "$BRAIN_PATH/web/index.html" ] || \
  die "Can't find brain.py and web/ next to the nas/ folder. Copy the whole 'brain' folder to the NAS first."
ok "Brain folder: $BRAIN_PATH"

command -v docker >/dev/null 2>&1 || die "Docker isn't installed. Install 'Docker' from the UGOS App Center, then run this again."
if docker compose version >/dev/null 2>&1; then DC="docker compose"
elif command -v docker-compose >/dev/null 2>&1; then DC="docker-compose"
else die "Docker Compose is missing. Update the Docker app in the UGOS App Center, then run this again."; fi
docker info >/dev/null 2>&1 || die "Docker is installed but not running. Open the Docker app in UGOS once, then run this again."
ok "Docker: $($DC version --short 2>/dev/null || echo ok)"

# Where the AI models and Syncthing settings live: outside the synced brain folder.
if [ -z "$DATA" ]; then
  VOL=$(dirname "$BRAIN_PATH")
  if [ -d "$VOL/docker" ]; then DATA="$VOL/docker/brain"; else DATA="$VOL/brain-data"; fi
fi
case "$DATA/" in "$BRAIN_PATH"/*) die "The data folder can't be inside the brain folder (it would sync AI models to your phone).";; esac
mkdir -p "$DATA"
ENV="$DATA/.env"

# Optional containers (voice notes, web search, reminders, your own VPN) only run when turned on.
dc() {
  _prof=""
  [ "${BRAIN_VOICE:-no}" = yes ] && _prof="$_prof --profile voice"
  [ "${BRAIN_WEB_SEARCH:-no}" = yes ] && _prof="$_prof --profile search"
  [ "${BRAIN_REMINDERS:-no}" = yes ] && _prof="$_prof --profile notify"
  [ "${BRAIN_VPN:-no}" = yes ] && _prof="$_prof --profile vpn"
  [ "$1" = down ] && _prof="--profile voice --profile search --profile notify --profile vpn"   # remove everything on uninstall
  # shellcheck disable=SC2086
  (cd "$DATA" && $DC -p brain --env-file "$ENV" $_prof "$@")
}

if [ "$ACTION" = uninstall ]; then
  [ -f "$DATA/docker-compose.yml" ] || die "Nothing installed in $DATA."
  [ -f "$ENV" ] && . "$ENV"
  dc down
  say ""; ok "Stopped and removed the brain containers. Your notes in $BRAIN_PATH are untouched."
  say "    AI models and settings are still in $DATA (delete that folder to remove them)."
  exit 0
fi

# ------------------------------------------------------------------ settings
NAS_IP=$(ip -4 route get 1.1.1.1 2>/dev/null | sed -n 's/.* src \([0-9.]*\).*/\1/p' | head -n1)
[ -n "$NAS_IP" ] || NAS_IP=$(hostname -I 2>/dev/null | awk '{print $1}')
[ -n "$NAS_IP" ] || NAS_IP="<nas-ip>"

KEEP=no
if [ -f "$ENV" ]; then
  # shellcheck disable=SC1090
  . "$ENV"
  if [ "$ACTION" = update ]; then KEEP=yes; else ask KEEP "Found your saved settings. Keep them? (yes/no)" "yes"; fi
  case "$KEEP" in y|Y|yes|YES|Yes) KEEP=yes ;; *) KEEP=no ;; esac
fi

ask_secret() {  # like ask, but nothing is shown while typing
  _var=$1 _q=$2 _cur=${3-}
  if [ "$YES" = 1 ] || [ ! -r /dev/tty ]; then eval "$_var=\$_cur"; return; fi
  if [ -n "$_cur" ]; then printf '\n%s\n  (one is saved; press Enter to keep it, or type "none" to remove it) > ' "$_q"; else printf '\n%s\n  > ' "$_q"; fi
  stty -echo </dev/tty 2>/dev/null || true
  read -r _ans </dev/tty || _ans=""
  stty echo </dev/tty 2>/dev/null || true
  printf '\n'
  case "$_ans" in "") _ans=$_cur ;; none|NONE) _ans="" ;; esac
  eval "$_var=\$_ans"
}

newtoken() { head -c 32 /dev/urandom | od -An -tx1 | tr -d ' \n'; }

if [ "$KEEP" = no ]; then
  OWNER_UID=$(stat -c %u "$BRAIN_PATH") OWNER_GID=$(stat -c %g "$BRAIN_PATH")
  if [ "$OWNER_UID" = 0 ] && [ -n "${SUDO_UID:-}" ]; then OWNER_UID=$SUDO_UID OWNER_GID=${SUDO_GID:-$OWNER_GID}; fi
  PUID=${PUID:-$OWNER_UID} PGID=${PGID:-$OWNER_GID}
  BRAIN_TOKEN=${BRAIN_TOKEN:-$(newtoken)}
  BRAIN_LOCAL_AI_TOKEN=${BRAIN_LOCAL_AI_TOKEN:-$(newtoken)}
  TZ=${TZ:-$(cat /etc/timezone 2>/dev/null || readlink /etc/localtime 2>/dev/null | sed 's|.*/zoneinfo/||' || echo Etc/UTC)}
  [ -n "$TZ" ] || TZ=Etc/UTC

  say ""
  say "A few questions (press Enter to accept the suggestion in [brackets]):"

  PC_DEFAULT=$(printf '%s' "${BRAIN_CHAT_PC_URL:-}" | sed -n 's|^http://\([^:/]*\).*|\1|p')
  ask PC_IP "Does a PC on your network run LM Studio or Ollama? Type its IP address (e.g. 192.168.1.50), or leave empty to skip." "$PC_DEFAULT"
  BRAIN_CHAT_PC_URL=""
  if [ -n "$PC_IP" ]; then
    case "$PC_IP" in *[!0-9.]*) warn "That doesn't look like an IP address; using it anyway." ;; esac
    ask PC_APP "Which app runs the AI on that PC?  1 = LM Studio   2 = Ollama" "1"
    if [ "$PC_APP" = 2 ]; then BRAIN_CHAT_PC_URL="http://$PC_IP:11434/v1"; else BRAIN_CHAT_PC_URL="http://$PC_IP:1234/v1"; fi
  fi

  LAPTOP_DEFAULT=$(printf '%s' "${BRAIN_CHAT_LAPTOP_URL:-}" | sed -n 's|^http://\([^:/]*\).*|\1|p')
  ask LAPTOP_IP "Optional: a second computer (e.g. a laptop) that also runs LM Studio or Ollama, used when the PC is off. Its IP address, or leave empty to skip." "$LAPTOP_DEFAULT"
  BRAIN_CHAT_LAPTOP_URL=""
  if [ -n "$LAPTOP_IP" ]; then
    case "$LAPTOP_IP" in *[!0-9.]*) warn "That doesn't look like an IP address; using it anyway." ;; esac
    ask LAPTOP_APP "Which app runs the AI on the laptop?  1 = LM Studio   2 = Ollama" "2"
    if [ "$LAPTOP_APP" = 1 ]; then BRAIN_CHAT_LAPTOP_URL="http://$LAPTOP_IP:1234/v1"; else BRAIN_CHAT_LAPTOP_URL="http://$LAPTOP_IP:11434/v1"; fi
  fi

  MEM_GB=$(awk '/MemTotal/ {printf "%d", $2/1048576}' /proc/meminfo 2>/dev/null || echo 0)
  if [ "${MEM_GB:-0}" -ge 6 ] 2>/dev/null; then NAS_DEF=${BRAIN_CHAT_NAS_MODEL-qwen3:1.7b}; else NAS_DEF=none; fi
  [ -n "$NAS_DEF" ] || NAS_DEF=none
  ask NAS_MODEL "Backup AI on the NAS for when your computers are off (slower). Model name, or 'none'. Your NAS has about ${MEM_GB} GB RAM." "$NAS_DEF"
  case "$NAS_MODEL" in none|no|NONE|"") BRAIN_CHAT_NAS_MODEL="" ;; *) BRAIN_CHAT_NAS_MODEL=$NAS_MODEL ;; esac

  BRAIN_WOL_MAC=${BRAIN_WOL_MAC:-}
  if [ -n "$PC_IP" ]; then
    ask BRAIN_WOL_MAC "Optional: the PC's MAC address, for the 'Wake PC' button (e.g. AA:BB:CC:DD:EE:FF). Leave empty to skip." "$BRAIN_WOL_MAC"
    if [ -n "$BRAIN_WOL_MAC" ] && ! printf '%s' "$BRAIN_WOL_MAC" | grep -Eq '^([0-9A-Fa-f]{2}[:-]){5}[0-9A-Fa-f]{2}$'; then
      warn "That isn't a valid MAC address; Wake PC is turned off. Run the installer again to fix it."
      BRAIN_WOL_MAC=""
    fi
  fi
  case "$NAS_IP" in *.*.*.*) BRAIN_WOL_BROADCAST="${NAS_IP%.*}.255" ;; *) BRAIN_WOL_BROADCAST=255.255.255.255 ;; esac

  BRAIN_VISION_MODEL=${BRAIN_VISION_MODEL:-}
  if [ -n "$BRAIN_CHAT_PC_URL" ]; then
    ask BRAIN_VISION_MODEL "Optional: a picture (vision) model on that PC, so Brain Chat can look at photos (e.g. thox-ai/thoxopen-vision-heretic:latest). Leave empty to skip." "$BRAIN_VISION_MODEL"
  fi
  ANTHROPIC_API_KEY=${ANTHROPIC_API_KEY:-}
  ask_secret ANTHROPIC_API_KEY "Optional: an Anthropic API key, to also pick Claude (cloud) in Brain Chat. Claude only ever sees your normal notes. Leave empty to skip." "$ANTHROPIC_API_KEY"

  if [ "${MEM_GB:-0}" -ge 6 ] 2>/dev/null; then VOICE_DEF=${BRAIN_VOICE:-yes}; else VOICE_DEF=${BRAIN_VOICE:-no}; fi
  ask VOICE "Turn voice recordings into text on the NAS (local Whisper, about 1 GB of RAM while working)? (yes/no)" "$VOICE_DEF"
  case "$VOICE" in y|Y|yes|YES|Yes) BRAIN_VOICE=yes; BRAIN_STT_URL="http://whisper:8000/v1" ;; *) BRAIN_VOICE=no; BRAIN_STT_URL="" ;; esac

  ask WEBQ "Let Brain Chat search the web when you press 🌐? (private search engine on the NAS, about 150 MB of RAM) (yes/no)" "${BRAIN_WEB_SEARCH:-yes}"
  case "$WEBQ" in y|Y|yes|YES|Yes) BRAIN_WEB_SEARCH=yes; BRAIN_SEARCH_URL="http://searxng:8080" ;; *) BRAIN_WEB_SEARCH=no; BRAIN_SEARCH_URL="" ;; esac

  ask REMQ "Send reminders and a morning briefing to your phones? (ntfy on the NAS; you install the free ntfy app) (yes/no)" "${BRAIN_REMINDERS:-yes}"
  case "$REMQ" in y|Y|yes|YES|Yes) BRAIN_REMINDERS=yes ;; *) BRAIN_REMINDERS=no ;; esac
  BRAIN_NTFY_URL="" BRAIN_NTFY_TOPIC=${BRAIN_NTFY_TOPIC:-}
  if [ "$BRAIN_REMINDERS" = yes ]; then
    BRAIN_NTFY_URL="http://ntfy"
    [ -n "$BRAIN_NTFY_TOPIC" ] || BRAIN_NTFY_TOPIC="brain-$(head -c 6 /dev/urandom | od -An -tx1 | tr -d ' \n')"
    ask BRAIN_BRIEFING_TIME "Morning briefing time (24-hour, e.g. 08:00), or 'off'." "${BRAIN_BRIEFING_TIME:-08:00}"
  fi
  ask VPNQ "Run your own private VPN (self-hosted, works with the official Tailscale app) so your phone, watch and other devices can reach the brain from anywhere? Needs a free hostname pointing at your home (e.g. from duckdns.org) and ports 80+443 forwarded to this NAS on your router. (yes/no)" "${BRAIN_VPN:-no}"
  case "$VPNQ" in y|Y|yes|YES|Yes) BRAIN_VPN=yes ;; *) BRAIN_VPN=no ;; esac
  BRAIN_VPN_HOST=${BRAIN_VPN_HOST:-}
  if [ "$BRAIN_VPN" = yes ]; then
    ask BRAIN_VPN_HOST "That hostname (just the name, e.g. yourname.duckdns.org — not a full URL)" "$BRAIN_VPN_HOST"
    BRAIN_VPN_HOST=$(printf '%s' "$BRAIN_VPN_HOST" | sed 's#^https\?://##; s#/.*##')
    [ -n "$BRAIN_VPN_HOST" ] || { warn "No hostname given, so the VPN is turned off. Run the installer again once you have one."; BRAIN_VPN=no; }
  fi

  ask BRAIN_PUBLIC_URL "The address you open the brain at (tapping a notification opens it). With Tailscale HTTPS use that, e.g. https://nas.tailnet.ts.net:8443" "${BRAIN_PUBLIC_URL:-http://$NAS_IP:${BRAIN_PORT:-8765}}"

  # Daily backups: best on a USB drive, so one broken disk can't take both your notes and the backups.
  USB=$(ls -d /mnt/@usb/* /volumeUSB*/usbshare* /media/* 2>/dev/null | head -n1 || true)
  case "${BRAIN_BACKUP_PATH:-}" in /*) ;; *) BRAIN_BACKUP_PATH="" ;; esac
  if [ -n "${BRAIN_BACKUP_PATH:-}" ]; then BK_DEF=$BRAIN_BACKUP_PATH; elif [ -n "$USB" ]; then BK_DEF="$USB/brain-backups"; else BK_DEF="$DATA/backups"; fi
  ask BRAIN_BACKUP_PATH "Where should the daily backups go? A USB drive is best${USB:+ (found one: $USB)}." "$BK_DEF"
  case "$BRAIN_BACKUP_PATH" in
    /*) ;;
    *) warn "\"$BRAIN_BACKUP_PATH\" isn't a folder path (it must start with /); using $DATA/backups."; BRAIN_BACKUP_PATH="$DATA/backups" ;;
  esac
  case "$BRAIN_BACKUP_PATH/" in "$BRAIN_PATH"/*) warn "Backups can't go inside the brain folder; using $DATA/backups."; BRAIN_BACKUP_PATH="$DATA/backups" ;; esac
  case "$BRAIN_BACKUP_PATH" in "$DATA"/*) warn "Backups are on the same disk as your notes. Plug in a USB drive and run this again when you can." ;; esac

  umask 077
  cat > "$ENV" <<EOF
# Brain settings, written by install.sh on $(date). Run the installer again to change them.
BRAIN_PATH="$BRAIN_PATH"
PUID="$PUID"
PGID="$PGID"
TZ="$TZ"
BRAIN_TOKEN="$BRAIN_TOKEN"
BRAIN_LOCAL_AI_TOKEN="$BRAIN_LOCAL_AI_TOKEN"
BRAIN_CHAT_PC_URL="$BRAIN_CHAT_PC_URL"
BRAIN_CHAT_LAPTOP_URL="$BRAIN_CHAT_LAPTOP_URL"
BRAIN_CHAT_NAS_MODEL="$BRAIN_CHAT_NAS_MODEL"
BRAIN_WOL_MAC="$BRAIN_WOL_MAC"
BRAIN_WOL_BROADCAST="$BRAIN_WOL_BROADCAST"
BRAIN_VOICE="$BRAIN_VOICE"
BRAIN_VISION_MODEL="$BRAIN_VISION_MODEL"
ANTHROPIC_API_KEY="$ANTHROPIC_API_KEY"
BRAIN_STT_URL="$BRAIN_STT_URL"
BRAIN_BACKUP_PATH="$BRAIN_BACKUP_PATH"
BRAIN_PORT="${BRAIN_PORT:-8765}"
BRAIN_PUBLIC_URL="$BRAIN_PUBLIC_URL"
BRAIN_WEB_SEARCH="$BRAIN_WEB_SEARCH"
BRAIN_SEARCH_URL="$BRAIN_SEARCH_URL"
BRAIN_REMINDERS="$BRAIN_REMINDERS"
BRAIN_NTFY_URL="$BRAIN_NTFY_URL"
BRAIN_NTFY_TOPIC="$BRAIN_NTFY_TOPIC"
BRAIN_BRIEFING_TIME="${BRAIN_BRIEFING_TIME:-08:00}"
BRAIN_NTFY_PORT="${BRAIN_NTFY_PORT:-8090}"
BRAIN_VPN="$BRAIN_VPN"
BRAIN_VPN_HOST="$BRAIN_VPN_HOST"
EOF
  umask 022
  ok "Settings saved to $ENV (only root can read it)"
fi

cp "$SCRIPT_DIR/docker-compose.yml" "$DATA/docker-compose.yml"
# Web search settings: JSON answers for the brain, a random secret, no rate limiter (only the brain uses it).
if [ ! -f "$DATA/searxng/settings.yml" ]; then
  mkdir -p "$DATA/searxng"
  printf 'use_default_settings: true\nserver:\n  secret_key: "%s"\n  limiter: false\n  image_proxy: false\nsearch:\n  safe_search: 0\n  formats:\n    - html\n    - json\n' \
    "$(newtoken)" > "$DATA/searxng/settings.yml"
fi
mkdir -p "$DATA/ntfy"
if [ "${BRAIN_VPN:-no}" = yes ]; then
  mkdir -p "$DATA/headscale/data" "$DATA/headscale/caddy-data"
  if [ ! -f "$DATA/headscale/config.yaml" ]; then
    say "Generating the Headscale config (asks the image itself, so it always matches its version)…"
    if docker run --rm "$(sed -n 's/^ *image: *\(headscale\/headscale.*\)/\1/p' "$SCRIPT_DIR/docker-compose.yml" | head -n1)" \
         headscale generate config > "$DATA/headscale/config.yaml.new" 2>/dev/null && [ -s "$DATA/headscale/config.yaml.new" ]; then
      mv "$DATA/headscale/config.yaml.new" "$DATA/headscale/config.yaml"
      # Two settings a generated config can't know in advance: the public address clients are told,
      # and binding to all interfaces (not just loopback) so the Caddy *container* can reach it.
      sed -i.bak \
        -e "s#^server_url:.*#server_url: https://$BRAIN_VPN_HOST#" \
        -e "s#^listen_addr:.*#listen_addr: 0.0.0.0:8080#" \
        "$DATA/headscale/config.yaml" && rm -f "$DATA/headscale/config.yaml.bak"
      ok "Headscale config written to $DATA/headscale/config.yaml"
    else
      rm -f "$DATA/headscale/config.yaml.new"
      warn "Couldn't generate the Headscale config automatically."
      warn "See 'Run your own VPN' in nas/README.md to create $DATA/headscale/config.yaml by hand, then run this installer again."
      BRAIN_VPN=no
    fi
  fi
  [ -f "$DATA/headscale/Caddyfile" ] || printf '%s {\n\treverse_proxy headscale:8080\n}\n' "$BRAIN_VPN_HOST" > "$DATA/headscale/Caddyfile"
fi
# Make sure Syncthing never syncs the search index or caches.
[ -f "$BRAIN_PATH/.stignore" ] || printf '.brain\n.brain-history\n.git\n.DS_Store\n__pycache__\n.obsidian/workspace*\n#recycle\n@eaDir\n#snapshot\n' > "$BRAIN_PATH/.stignore"
chown "$PUID:$PGID" "$BRAIN_PATH/.stignore" 2>/dev/null || true
# The brain server writes its index into .brain/ as your user.
mkdir -p "$BRAIN_PATH/.brain" && chown -R "$PUID:$PGID" "$BRAIN_PATH/.brain" 2>/dev/null || true

# ------------------------------------------------------------------ ports
# Is something other than the brain already using a port we need?
port_user() {  # prints "brain" if one of our containers has it, "other" if something else, nothing if free
  _who=$(docker ps --filter "publish=$1" --format '{{.Names}}' 2>/dev/null | head -n1)
  case "$_who" in brain-*) echo brain; return ;; "") ;; *) echo other; return ;; esac
  # Read the kernel's own port tables (always there, unlike ss/netstat): TCP listening = state 0A.
  _hex=$(printf '%04X' "$1")
  if cat /proc/net/tcp /proc/net/tcp6 2>/dev/null | awk -v p="$_hex" 'NR>0 && $4=="0A" {split($2,a,":"); if (a[2]==p) f=1} END {exit !f}' \
     || cat /proc/net/udp /proc/net/udp6 2>/dev/null | awk -v p="$_hex" '$2 ~ ":" {split($2,a,":"); if (a[2]==p) f=1} END {exit !f}'; then
    echo other
  fi
}
_NTFY_P=""; [ "${BRAIN_REMINDERS:-no}" = yes ] && _NTFY_P="${BRAIN_NTFY_PORT:-8090}"
_VPN_P=""; [ "${BRAIN_VPN:-no}" = yes ] && _VPN_P="80 443"
for P in "${BRAIN_PORT:-8765}" 8384 22000 $_NTFY_P $_VPN_P; do
  [ "$(port_user "$P")" = other ] || continue
  case "$P" in
    8384|22000) die "Port $P is already used on the NAS, probably by another Syncthing (e.g. from the App Center).
  Stop or uninstall that one first (the brain brings its own), then run this again." ;;
    "$_NTFY_P") die "Port $P (phone reminders) is already used by another app on the NAS.
  Pick another port: add  BRAIN_NTFY_PORT=\"8091\"  to $ENV  and run this again." ;;
    80|443) die "Port $P is already used on the NAS (maybe by UGOS's own Reverse Proxy or web server).
  Your own VPN needs ports 80 and 443 free, since that's where its HTTPS certificate comes from.
  Free them up (or turn its other use off) and run this again, or set BRAIN_VPN=no in $ENV to skip the VPN." ;;
    *) die "Port $P is already used by another app on the NAS.
  Pick another port: add  BRAIN_PORT=\"8766\"  to $ENV  and run this again." ;;
  esac
done

# ------------------------------------------------------------------ start
say ""
say "Starting the brain (the first time downloads about 1–2 GB, so it can take a few minutes)…"
# shellcheck disable=SC1090
. "$ENV"
mkdir -p "${BRAIN_BACKUP_PATH:-$DATA/backups}" && chown "$PUID:$PGID" "${BRAIN_BACKUP_PATH:-$DATA/backups}" 2>/dev/null || true
if [ "$ACTION" = update ]; then dc pull; fi
dc up -d --remove-orphans

PORT=${BRAIN_PORT:-8765}
printf '  Waiting for the brain to answer'
UP=no i=0
while [ $i -lt 90 ]; do
  if { command -v curl >/dev/null 2>&1 && curl -fs "http://127.0.0.1:$PORT/health" >/dev/null 2>&1; } || \
     { command -v wget >/dev/null 2>&1 && wget -qO- "http://127.0.0.1:$PORT/health" >/dev/null 2>&1; }; then UP=yes; break; fi
  printf '.'; sleep 2; i=$((i + 1))
done
say ""
[ "$UP" = yes ] || die "The brain didn't start. See what went wrong with:   sudo docker logs brain-server"
ok "Brain is running"

# shellcheck disable=SC1090
. "$ENV"
say ""
say "=================================================================="
say " 🧠  Your brain is ready"
say "=================================================================="
say ""
say " Open in any browser (PC, phone):   http://$NAS_IP:$PORT"
say " Your token (to unlock it):         $BRAIN_TOKEN"
say "   → Save the token in your password manager."
say ""
say " Sync to your devices (Syncthing):  http://$NAS_IP:8384"
say "   → Add the folder path /brain, then share it with your PC and phones."
say ""
say " Connect Claude Code on your PC:"
say "   claude mcp add --transport http brain http://$NAS_IP:$PORT/mcp --header \"Authorization: Bearer $BRAIN_TOKEN\""
say " For AI apps running on your own PC (they may also see 🏠 local notes), use this key instead:"
say "   $BRAIN_LOCAL_AI_TOKEN"
say ""
say " Daily backups go to: ${BRAIN_BACKUP_PATH:-$DATA/backups} (at 03:30)."
[ "${BRAIN_VOICE:-no}" = yes ] && say " Voice notes are on: record in Obsidian (Audio recorder) or in the web app."
[ "${BRAIN_WEB_SEARCH:-no}" = yes ] && say " Web search is on: press 🌐 in Brain Chat to let the AI look things up."
if [ "${BRAIN_REMINDERS:-no}" = yes ]; then
  say ""
  say " Phone reminders: install the ntfy app (Play Store / App Store), then"
  say "   ＋ → Use another server → http://$NAS_IP:${BRAIN_NTFY_PORT:-8090}  (or your Tailscale IP, to get them away from home)"
  say "   Topic: $BRAIN_NTFY_TOPIC"
  say "   Then press 'Test reminder' on the web app's Status page."
fi
if [ "${BRAIN_VPN:-no}" = yes ]; then
  say ""
  say " Your own VPN (Headscale) at https://$BRAIN_VPN_HOST — before it works:"
  say "   1. Point $BRAIN_VPN_HOST at your home's public IP (your DDNS provider does this, e.g. duckdns.org's updater)."
  say "   2. On your router, forward ports 80 and 443 to this NAS's address ($NAS_IP)."
  say "   3. Create yourself a device key:"
  say "        sudo docker exec brain-headscale headscale users create me"
  say "        sudo docker exec brain-headscale headscale preauthkeys create --user me --expiration 24h"
  say "      (copy the key it prints; it's a one-time password for adding a device)"
  say "   4. On your phone/watch/PC, install the official Tailscale app, open its settings for"
  say "      'use an alternate coordination server' (or run: tailscale up --login-server=https://$BRAIN_VPN_HOST --authkey=<the key>)"
  say "   Then put BRAIN_PUBLIC_URL and BRAIN_WEATHER/ntfy addresses behind it the same way you would with Tailscale's own cloud."
fi
say ""
say " The AI models download in the background. Watch progress on the"
say " Status page in the web app (side menu → ⚙ Status) or:  sudo docker logs -f brain-server"
say ""
say " Change settings:  sudo sh $SCRIPT_DIR/install.sh"
say " Update later:     sudo sh $SCRIPT_DIR/install.sh --update"
say "=================================================================="
