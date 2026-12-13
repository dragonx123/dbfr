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
#   sudo sh install.sh --set 'NAME=value'   change one setting (no text editor needed), then apply it
set -eu

YES=0 ACTION=install DATA="" SETS=""
while [ $# -gt 0 ]; do
  case "$1" in
    --yes|-y) YES=1 ;;
    --update) ACTION=update ;;
    --uninstall) ACTION=uninstall ;;
    --data) shift; DATA=${1:-} ;;
    --set)
      shift
      case "${1:-}" in
        [A-Z_]*=*) _k=${1%%=*}
          case "$_k" in *[!A-Z0-9_]*) echo "\"$_k\" isn't a setting name (use capitals, digits and _)"; exit 1 ;; esac
          SETS="$SETS
$1" ;;
        *) echo "Use it like:  --set 'BRAIN_CHAT_LAPTOP_URL=http://192.168.0.30:11434/v1'"; exit 1 ;;
      esac ;;
    -h|--help) sed -n '2,11p' "$0"; exit 0 ;;
    *) echo "Unknown option: $1 (try --help)"; exit 1 ;;
  esac
  shift
done

say()  { printf '%s\n' "$*"; }
ok()   { printf '  \033[32m✔\033[0m %s\n' "$*"; }
warn() { printf '  \033[33m!\033[0m %s\n' "$*"; }
die()  { printf '\n\033[31m✘ %s\033[0m\n' "$*"; exit 1; }
known() {  # is this setting already in your saved settings (and you chose to keep them, and not to change it)?
  [ "${KEEP:-no}" = yes ] && [ -n "${1-}" ] || return 1
  case " ${CHANGE_KEYS:-} " in *" $1 "*) return 1 ;; esac
  grep -q "^$1=" "$ENV" 2>/dev/null
}
ask() {  # ask VAR "Question" "default" [SAVED_KEY]: skipped when SAVED_KEY is already saved and kept
  _var=$1 _q=$2 _def=${3-}
  if [ "$YES" = 1 ] || [ "${ACTION:-}" = update ] || [ ! -r /dev/tty ] || known "${4-}"; then eval "$_var=\$_def"; return; fi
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

# --set NAME=value: write it into the saved settings, then carry on with no questions (the rest stays as saved).
set_setting() {  # set_setting NAME VALUE: replace the line, or add it; the value is quoted safely
  _v=$(printf '%s' "$2" | sed 's/[\\"$`]/\\&/g')
  _new="$1=\"$_v\""
  touch "$ENV"; chmod 600 "$ENV"
  if grep -q "^$1=" "$ENV"; then
    _tmp="$ENV.tmp.$$"
    NEWLINE=$_new awk -v k="$1" 'index($0, k "=") == 1 { if (!done) print ENVIRON["NEWLINE"]; done = 1; next } { print }' "$ENV" > "$_tmp"
    chmod 600 "$_tmp"; mv "$_tmp" "$ENV"
  else
    printf '%s\n' "$_new" >> "$ENV"
  fi
}
if [ -n "$SETS" ]; then
  printf '%s\n' "$SETS" | while IFS= read -r _s; do
    [ -n "$_s" ] || continue
    set_setting "${_s%%=*}" "${_s#*=}"
    ok "Saved ${_s%%=*}"
  done
  YES=1
fi

# Optional containers (voice notes, web search, reminders) only run when they're turned on.
dc() {
  _prof=""
  [ "${BRAIN_OLLAMA:-http://ollama:11434}" = "http://ollama:11434" ] && _prof="$_prof --profile ollama"   # unless search runs on another computer
  [ "${BRAIN_VOICE:-no}" = yes ] && _prof="$_prof --profile voice"
  [ "${BRAIN_SEARCH_URL:-}" = "http://searxng:8080" ] && _prof="$_prof --profile search"   # only when they run on the NAS
  [ "${BRAIN_BROWSER_URL:-}" = "http://browser:3000" ] && _prof="$_prof --profile browser"
  [ "${BRAIN_REMINDERS:-no}" = yes ] && _prof="$_prof --profile notify"
  [ "$1" = down ] && _prof="--profile ollama --profile voice --profile search --profile browser --profile notify"   # always remove everything on uninstall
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
  _HERE=$BRAIN_PATH
  # shellcheck disable=SC1090
  . "$ENV"
  BRAIN_PATH=$_HERE   # the folder this installer is in wins over an old saved one
  if [ "$ACTION" = update ]; then KEEP=yes; else ask KEEP "Found your saved settings. Keep them? (yes = only ask about new options, no = go through every question)" "yes"; fi
  case "$KEEP" in y|Y|yes|YES|Yes) KEEP=yes ;; *) KEEP=no ;; esac
  if [ "$KEEP" = yes ] && [ "$ACTION" != update ]; then
    ask CHANGE "Change anything? Type one or more of:  pc  pictures  voice  web  address  backups  offsite  token
  or press Enter to change nothing." ""
    CHANGE_KEYS=""
    for w in $(printf '%s' "$CHANGE" | tr ',A-Z' ' a-z'); do
      case "$w" in
        pc) CHANGE_KEYS="$CHANGE_KEYS BRAIN_CHAT_PC_URL" ;;
        pictures|picture|vision) CHANGE_KEYS="$CHANGE_KEYS BRAIN_VISION_MODEL" ;;
        voice) CHANGE_KEYS="$CHANGE_KEYS BRAIN_VOICE" ;;
        web|search) CHANGE_KEYS="$CHANGE_KEYS BRAIN_WEB_SEARCH" ;;
        address|url) CHANGE_KEYS="$CHANGE_KEYS BRAIN_PUBLIC_URL" ;;
        backups|backup) CHANGE_KEYS="$CHANGE_KEYS BRAIN_BACKUP_PATH" ;;
        offsite|off-site|cloud) CHANGE_KEYS="$CHANGE_KEYS BRAIN_OFFSITE_PATH" ;;
        token|tokens)
          ask SURE "Make a NEW token? Your current one stops working in the web app, Obsidian and your phones. (yes/no)" "no"
          case "$SURE" in y|Y|yes|YES|Yes) BRAIN_TOKEN="" BRAIN_LOCAL_AI_TOKEN="" BRAIN_AGENT_TOKEN="" NEW_TOKEN=yes ;; *) say "Keeping your token." ;; esac ;;
        *) warn "\"$w\" isn't one of the choices; ignored." ;;
      esac
    done
  fi
fi

ask_secret() {  # like ask, but nothing is shown while typing
  _var=$1 _q=$2 _cur=${3-}
  if [ "$YES" = 1 ] || [ "${ACTION:-}" = update ] || [ ! -r /dev/tty ] || known "${4-}"; then eval "$_var=\$_cur"; return; fi
  if [ -n "$_cur" ]; then printf '\n%s\n  (one is saved; press Enter to keep it, or type "none" to remove it) > ' "$_q"; else printf '\n%s\n  > ' "$_q"; fi
  stty -echo </dev/tty 2>/dev/null || true
  read -r _ans </dev/tty || _ans=""
  stty echo </dev/tty 2>/dev/null || true
  printf '\n'
  case "$_ans" in "") _ans=$_cur ;; none|NONE) _ans="" ;; esac
  eval "$_var=\$_ans"
}

newtoken() { head -c 32 /dev/urandom | od -An -tx1 | tr -d ' \n'; }

# Every setting is worked out here. With saved settings kept, only questions about new options are asked.
if true; then
  OWNER_UID=$(stat -c %u "$BRAIN_PATH" 2>/dev/null || echo 1000) OWNER_GID=$(stat -c %g "$BRAIN_PATH" 2>/dev/null || echo 100)
  if [ "$OWNER_UID" = 0 ] && [ -n "${SUDO_UID:-}" ]; then OWNER_UID=$SUDO_UID OWNER_GID=${SUDO_GID:-$OWNER_GID}; fi
  PUID=${PUID:-$OWNER_UID} PGID=${PGID:-$OWNER_GID}
  BRAIN_TOKEN=${BRAIN_TOKEN:-$(newtoken)}
  BRAIN_LOCAL_AI_TOKEN=${BRAIN_LOCAL_AI_TOKEN:-$(newtoken)}
  BRAIN_AGENT_TOKEN=${BRAIN_AGENT_TOKEN:-$(newtoken)}
  TZ=${TZ:-$(cat /etc/timezone 2>/dev/null || readlink /etc/localtime 2>/dev/null | sed 's|.*/zoneinfo/||' || echo Etc/UTC)}
  [ -n "$TZ" ] || TZ=Etc/UTC

  say ""
  if [ "$KEEP" = yes ]; then say "Using your saved settings. Any new options are asked below (press Enter for the suggestion in [brackets])."
  else say "A few questions (press Enter to accept the suggestion in [brackets]):"; fi

  PC_DEFAULT=$(printf '%s' "${BRAIN_CHAT_PC_URL:-}" | sed -n 's|^http://\([^:/]*\).*|\1|p')
  ask PC_IP "Does a PC on your network run LM Studio or Ollama? Type its IP address (e.g. 192.168.1.50), or leave empty to skip." "$PC_DEFAULT" BRAIN_CHAT_PC_URL
  case "${BRAIN_CHAT_PC_URL:-}" in *:11434*) PC_APP_DEF=2 ;; *) PC_APP_DEF=1 ;; esac
  BRAIN_CHAT_PC_URL=""
  if [ -n "$PC_IP" ]; then
    case "$PC_IP" in *[!0-9.]*) warn "That doesn't look like an IP address; using it anyway." ;; esac
    ask PC_APP "Which app runs the AI on that PC?  1 = LM Studio   2 = Ollama" "$PC_APP_DEF" BRAIN_CHAT_PC_URL
    if [ "$PC_APP" = 2 ]; then BRAIN_CHAT_PC_URL="http://$PC_IP:11434/v1"; else BRAIN_CHAT_PC_URL="http://$PC_IP:1234/v1"; fi
  fi

  # A second computer (laptop): not asked. Set BRAIN_CHAT_LAPTOP_URL in the settings file, e.g. http://192.168.0.30:11434/v1
  BRAIN_CHAT_LAPTOP_URL=${BRAIN_CHAT_LAPTOP_URL:-}

  MEM_GB=$(awk '/MemTotal/ {printf "%d", $2/1048576}' /proc/meminfo 2>/dev/null || echo 0)
  if [ "${MEM_GB:-0}" -ge 6 ] 2>/dev/null; then NAS_DEF=${BRAIN_CHAT_NAS_MODEL-qwen3:1.7b}; else NAS_DEF=none; fi
  [ -n "$NAS_DEF" ] || NAS_DEF=none
  # Backup AI on the NAS: not asked. Keeps a saved model; set BRAIN_CHAT_NAS_MODEL in the settings file to add one.
  if grep -q '^BRAIN_CHAT_NAS_MODEL=' "$ENV" 2>/dev/null; then NAS_MODEL=$NAS_DEF; else NAS_MODEL=none; fi
  case "$NAS_MODEL" in none|no|NONE|"") BRAIN_CHAT_NAS_MODEL="" ;; *) BRAIN_CHAT_NAS_MODEL=$NAS_MODEL ;; esac

  BRAIN_WOL_MAC=${BRAIN_WOL_MAC:-}   # Wake PC: not asked; set BRAIN_WOL_MAC in the settings file to use it
  case "$NAS_IP" in *.*.*.*) BRAIN_WOL_BROADCAST="${NAS_IP%.*}.255" ;; *) BRAIN_WOL_BROADCAST=255.255.255.255 ;; esac

  BRAIN_VISION_MODEL=${BRAIN_VISION_MODEL:-}
  if [ -n "$BRAIN_CHAT_PC_URL" ]; then
    ask BRAIN_VISION_MODEL "Optional: a picture (vision) model on that PC, so Brain Chat can look at photos (e.g. thox-ai/thoxopen-vision-heretic:latest). Leave empty to skip." "$BRAIN_VISION_MODEL" BRAIN_VISION_MODEL
  fi
  ANTHROPIC_API_KEY=${ANTHROPIC_API_KEY:-}   # Claude in Brain Chat: not asked; set ANTHROPIC_API_KEY in the settings file to use it

  if [ "${MEM_GB:-0}" -ge 6 ] 2>/dev/null; then VOICE_DEF=${BRAIN_VOICE:-yes}; else VOICE_DEF=${BRAIN_VOICE:-no}; fi
  ask VOICE "Turn voice recordings into text on the NAS (local NVIDIA Parakeet, about 2 GB of RAM while working)? (yes/no)" "$VOICE_DEF" BRAIN_VOICE
  case "$VOICE" in y|Y|yes|YES|Yes) BRAIN_VOICE=yes; BRAIN_STT_URL="http://parakeet:5092/v1" ;; *) BRAIN_VOICE=no; BRAIN_STT_URL="" ;; esac

  ask WEBQ "Let Brain Chat search the web when you press 🌐? (private search engine on the NAS, about 150 MB of RAM) (yes/no)" "${BRAIN_WEB_SEARCH:-yes}" BRAIN_WEB_SEARCH
  case "$WEBQ" in y|Y|yes|YES|Yes) BRAIN_WEB_SEARCH=yes; BRAIN_SEARCH_URL="http://searxng:8080" ;; *) BRAIN_WEB_SEARCH=no; BRAIN_SEARCH_URL="" ;; esac
  # The real web browser comes with web search (set BRAIN_BROWSER="no" in .env to keep it off).
  BRAIN_BROWSER_URL=""
  [ "$BRAIN_WEB_SEARCH" = yes ] && [ "${BRAIN_BROWSER:-yes}" != no ] && BRAIN_BROWSER_URL="http://browser:3000"
  # Web search and the browser can run on another computer instead (e.g. a mini PC), to save the NAS's memory:
  #   install.sh --set 'BRAIN_WEB_HOST=192.168.1.30'   (see "Web search in Brain Chat" in README.md; empty = on the NAS)
  case "${BRAIN_WEB_HOST:-}" in
    "") ;;
    *[!A-Za-z0-9.:-]*) warn "BRAIN_WEB_HOST must be a plain address like 192.168.1.30; running web search on the NAS."; BRAIN_WEB_HOST="" ;;
  esac
  if [ -n "${BRAIN_WEB_HOST:-}" ] && [ "$BRAIN_WEB_SEARCH" = yes ]; then
    BRAIN_SEARCH_URL="http://$BRAIN_WEB_HOST:8888"
    [ -n "$BRAIN_BROWSER_URL" ] && BRAIN_BROWSER_URL="http://$BRAIN_WEB_HOST:3000"
  fi

  REMQ=${BRAIN_REMINDERS:-no}   # phone reminders: not asked; set BRAIN_REMINDERS="yes" in the settings file to turn them on
  case "$REMQ" in y|Y|yes|YES|Yes) BRAIN_REMINDERS=yes ;; *) BRAIN_REMINDERS=no ;; esac
  BRAIN_NTFY_URL="" BRAIN_NTFY_TOPIC=${BRAIN_NTFY_TOPIC:-}
  if [ "$BRAIN_REMINDERS" = yes ]; then
    BRAIN_NTFY_URL="http://ntfy"
    [ -n "$BRAIN_NTFY_TOPIC" ] || BRAIN_NTFY_TOPIC="brain-$(head -c 6 /dev/urandom | od -An -tx1 | tr -d ' \n')"
    BRAIN_BRIEFING_TIME=${BRAIN_BRIEFING_TIME:-08:00}
  fi
  ask BRAIN_PUBLIC_URL "The address you open the brain at (used in links it sends you). With Tailscale HTTPS use that, e.g. https://nas.tailnet.ts.net:8443" "${BRAIN_PUBLIC_URL:-http://$NAS_IP:${BRAIN_PORT:-8765}}" BRAIN_PUBLIC_URL

  # Daily backups: best on a USB drive, so one broken disk can't take both your notes and the backups.
  USB=$(ls -d /mnt/@usb/* /volumeUSB*/usbshare* /media/* 2>/dev/null | head -n1 || true)
  case "${BRAIN_BACKUP_PATH:-}" in /*) ;; *) BRAIN_BACKUP_PATH="" ;; esac
  if [ -n "${BRAIN_BACKUP_PATH:-}" ]; then BK_DEF=$BRAIN_BACKUP_PATH; elif [ -n "$USB" ]; then BK_DEF="$USB/brain-backups"; else BK_DEF="$DATA/backups"; fi
  ask BRAIN_BACKUP_PATH "Where should the daily backups go? A USB drive is best${USB:+ (found one: $USB)}." "$BK_DEF" BRAIN_BACKUP_PATH
  case "$BRAIN_BACKUP_PATH" in
    /*) ;;
    *) warn "\"$BRAIN_BACKUP_PATH\" isn't a folder path (it must start with /); using $DATA/backups."; BRAIN_BACKUP_PATH="$DATA/backups" ;;
  esac
  case "$BRAIN_BACKUP_PATH/" in "$BRAIN_PATH"/*) warn "Backups can't go inside the brain folder; using $DATA/backups."; BRAIN_BACKUP_PATH="$DATA/backups" ;; esac
  case "$BRAIN_BACKUP_PATH" in "$DATA"/*) warn "Backups are on the same disk as your notes. Plug in a USB drive and run this again when you can." ;; esac

  # Off-site: a locked (encrypted) copy of each backup somewhere else: a second USB drive, or a folder
  # that a cloud sync app on the NAS uploads (Google Drive, OneDrive…). Only you can open it, with the backup password.
  ask BRAIN_OFFSITE_PATH "Also keep a LOCKED copy of each backup somewhere else, so a dead or stolen NAS can't take everything?
  Type a folder: a second USB drive, or a folder your NAS's cloud sync uploads (e.g. $DATA/offsite and sync that to Google Drive).
  Type none to skip." "${BRAIN_OFFSITE_PATH:-none}" BRAIN_OFFSITE_PATH
  case "$BRAIN_OFFSITE_PATH" in
    ""|none|no|NONE|No) BRAIN_OFFSITE_PATH="" ;;
    /*) ;;
    *) warn "\"$BRAIN_OFFSITE_PATH\" isn't a folder path (it must start with /); no off-site copy for now."; BRAIN_OFFSITE_PATH="" ;;
  esac
  case "$BRAIN_OFFSITE_PATH/" in "$BRAIN_PATH"/*) warn "The off-site copy can't go inside the brain folder; skipped."; BRAIN_OFFSITE_PATH="" ;; esac
  [ -n "$BRAIN_OFFSITE_PATH" ] && [ "$BRAIN_OFFSITE_PATH" = "$BRAIN_BACKUP_PATH" ] && { warn "That's the backup folder itself; pick another place. Skipped."; BRAIN_OFFSITE_PATH=""; }
  BRAIN_OFFSITE_DIR=""
  if [ -n "$BRAIN_OFFSITE_PATH" ]; then
    BRAIN_OFFSITE_DIR="/offsite"
    [ -n "${BRAIN_BACKUP_PASSWORD:-}" ] || { BRAIN_BACKUP_PASSWORD=$(head -c 18 /dev/urandom | od -An -tx1 | tr -d ' \n'); NEW_BACKUP_PW=yes; }
  fi

  umask 077
  _OLD_ENV=$(cat "$ENV" 2>/dev/null || true)
  cat > "$ENV" <<EOF
# Brain settings, written by install.sh on $(date). Run the installer again to change them.
BRAIN_PATH="$BRAIN_PATH"
PUID="$PUID"
PGID="$PGID"
TZ="$TZ"
BRAIN_TOKEN="$BRAIN_TOKEN"
BRAIN_LOCAL_AI_TOKEN="$BRAIN_LOCAL_AI_TOKEN"
BRAIN_AGENT_TOKEN="$BRAIN_AGENT_TOKEN"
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
BRAIN_OFFSITE_PATH="$BRAIN_OFFSITE_PATH"
BRAIN_OFFSITE_DIR="$BRAIN_OFFSITE_DIR"
BRAIN_BACKUP_PASSWORD="${BRAIN_BACKUP_PASSWORD:-}"
BRAIN_PORT="${BRAIN_PORT:-8765}"
BRAIN_PUBLIC_URL="$BRAIN_PUBLIC_URL"
BRAIN_WEB_SEARCH="$BRAIN_WEB_SEARCH"
BRAIN_SEARCH_URL="$BRAIN_SEARCH_URL"
BRAIN_BROWSER="${BRAIN_BROWSER:-yes}"
BRAIN_BROWSER_URL="$BRAIN_BROWSER_URL"
BRAIN_WEB_HOST="${BRAIN_WEB_HOST:-}"
BRAIN_REMINDERS="$BRAIN_REMINDERS"
BRAIN_NTFY_URL="$BRAIN_NTFY_URL"
BRAIN_NTFY_TOPIC="$BRAIN_NTFY_TOPIC"
BRAIN_BRIEFING_TIME="${BRAIN_BRIEFING_TIME:-08:00}"
BRAIN_NTFY_PORT="${BRAIN_NTFY_PORT:-8090}"
BRAIN_AUTO_UPDATE="${BRAIN_AUTO_UPDATE:-1}"
EOF
  # Keep settings this installer doesn't ask about (e.g. BRAIN_LINK_MIN), so running it again never loses them.
  printf '%s\n' "$_OLD_ENV" | while IFS= read -r _l; do
    case "$_l" in [A-Z_]*=*) grep -q "^${_l%%=*}=" "$ENV" || printf '%s\n' "$_l" >> "$ENV" ;; esac
  done
  umask 022
  ok "Settings saved to $ENV (only root can read it)"
fi

cp "$SCRIPT_DIR/docker-compose.yml" "$DATA/docker-compose.yml"
# The web browser's script lives next to the settings, not in the synced folder (a file Syncthing replaces
# can't be read through a single-file mount on some NAS systems).
mkdir -p "$DATA/browser" && cp "$SCRIPT_DIR/browser.py" "$DATA/browser/browser.py" && chmod 755 "$DATA/browser" && chmod 644 "$DATA/browser/browser.py"
# Web search settings: JSON answers for the brain, a random secret, no rate limiter (only the brain uses it).
if [ ! -f "$DATA/searxng/settings.yml" ]; then
  mkdir -p "$DATA/searxng"
  printf 'use_default_settings: true\nserver:\n  secret_key: "%s"\n  limiter: false\n  image_proxy: false\nsearch:\n  safe_search: 0\n  formats:\n    - html\n    - json\n' \
    "$(newtoken)" > "$DATA/searxng/settings.yml"
fi
mkdir -p "$DATA/ntfy"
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
for P in "${BRAIN_PORT:-8765}" 8384 22000 $_NTFY_P; do
  [ "$(port_user "$P")" = other ] || continue
  case "$P" in
    8384|22000) die "Port $P is already used on the NAS, probably by another Syncthing (e.g. from the App Center).
  Stop or uninstall that one first (the brain brings its own), then run this again." ;;
    "$_NTFY_P") die "Port $P (phone reminders) is already used by another app on the NAS.
  Pick another port: add  BRAIN_NTFY_PORT=\"8091\"  to $ENV  and run this again." ;;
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
mkdir -p "${BRAIN_OFFSITE_PATH:-$DATA/offsite}" && chown "$PUID:$PGID" "${BRAIN_OFFSITE_PATH:-$DATA/offsite}" 2>/dev/null || true
if [ "$ACTION" = update ]; then dc pull; fi
# The brain compares this with its own copy of the file after updating itself, to know when to ask for this installer.
BRAIN_COMPOSE_HASH=$( (sha256sum "$DATA/docker-compose.yml" 2>/dev/null || openssl dgst -sha256 -r "$DATA/docker-compose.yml" 2>/dev/null) | cut -c1-64)
export BRAIN_COMPOSE_HASH
dc up -d --remove-orphans
# Containers that are switched off, or moved to another computer, are stopped so they free their memory.
[ "${BRAIN_SEARCH_URL:-}" = "http://searxng:8080" ] || docker rm -f brain-searxng >/dev/null 2>&1 || true
[ "${BRAIN_BROWSER_URL:-}" = "http://browser:3000" ] || docker rm -f brain-browser >/dev/null 2>&1 || true
[ "${BRAIN_OLLAMA:-http://ollama:11434}" = "http://ollama:11434" ] || docker rm -f brain-ollama >/dev/null 2>&1 || true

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
[ "${NEW_TOKEN:-}" = yes ] && say "   ⚠ This is a NEW token: the old one stops working. Enter the new one in the web app, Obsidian and your phones."
say ""
say " Sync to your devices (Syncthing):  http://$NAS_IP:8384"
say "   → Add the folder path /brain, then share it with your PC and phones."
say ""
say " Connect Claude Code on your PC:"
say "   claude mcp add --transport http brain http://$NAS_IP:$PORT/mcp --header \"Authorization: Bearer $BRAIN_TOKEN\""
say " For AI apps running on your own PC (they may also see 🏠 local notes), use this key instead:"
say "   $BRAIN_LOCAL_AI_TOKEN"
say " For always-on agents like Hermes (normal notes only, can't open the web app):"
say "   $BRAIN_AGENT_TOKEN"
say ""
say " Daily backups go to: ${BRAIN_BACKUP_PATH:-$DATA/backups} (at 03:30)."
if [ -n "${BRAIN_OFFSITE_PATH:-}" ]; then
  say " A locked copy of each one goes to: $BRAIN_OFFSITE_PATH"
  say " Backup password (opens those copies):  $BRAIN_BACKUP_PASSWORD"
  [ "${NEW_BACKUP_PW:-}" = yes ] && say "   ⚠ Save it in your password manager NOW. Without it the locked copies can't be opened by anyone, including you."
fi
[ "${BRAIN_VOICE:-no}" = yes ] && say " Voice notes are on: record in Obsidian (Audio recorder) or in the web app."
[ "${BRAIN_WEB_SEARCH:-no}" = yes ] && say " Web search is on: press 🌐 in Brain Chat to let the AI look things up."
[ -n "${BRAIN_WEB_HOST:-}" ] && [ "${BRAIN_WEB_SEARCH:-no}" = yes ] && say " Web search and the browser run on $BRAIN_WEB_HOST, not the NAS."
[ -n "${BRAIN_BROWSER_URL:-}" ] && say " Brain Chat reads web pages in a real browser (JavaScript works, it can follow links)."
if [ "${BRAIN_REMINDERS:-no}" = yes ]; then
  say ""
  say " Phone reminders: install the ntfy app (Play Store / App Store), then"
  say "   ＋ → Use another server → http://$NAS_IP:${BRAIN_NTFY_PORT:-8090}  (or your Tailscale IP, to get them away from home)"
  say "   Topic: $BRAIN_NTFY_TOPIC"
  say "   Then press 'Test reminder' on the web app's Status page."
fi
say ""
say " The AI models download in the background. Watch progress on the"
say " Status page in the web app (side menu → ⚙ Status) or:  sudo docker logs -f brain-server"
say ""
say " Change settings:  sudo sh $SCRIPT_DIR/install.sh"
say " Updates:          automatic, daily (see ⚙ Status). Containers: sudo sh $SCRIPT_DIR/install.sh --update"
say "=================================================================="
