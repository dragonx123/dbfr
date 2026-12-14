#!/bin/bash
# Run on the mini PC, from your own account:  sudo bash setup-minecraft.sh KEY.pub [container] [compose folder]
# Lets Nexus's key (and only it) start, stop, restart and check the Minecraft container, nothing else.
# Undo: sudo rm /usr/local/bin/nexus-mc /usr/local/bin/nexus-mc-ssh /etc/sudoers.d/nexus-minecraft
#       and delete the line ending in "nexus-minecraft" from ~/.ssh/authorized_keys.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
pub="${1:?usage: sudo bash setup-minecraft.sh KEY.pub [container] [compose folder]}"
[ "$(id -u)" = 0 ] || { echo "Run it with sudo."; exit 1; }
user="${SUDO_USER:?Run it with sudo from your own account, not as root.}"
home="$(getent passwd "$user" | cut -d: -f6)"
group="$(id -gn "$user")"
container="${2:-minecraft}"
dir="${3:-$home/apps/minecraft}"
[[ "$container" =~ ^[A-Za-z0-9][A-Za-z0-9_.-]*$ ]] || { echo "That container name looks wrong."; exit 1; }
[[ "$dir" =~ ^/[A-Za-z0-9_./-]+$ ]] || { echo "Please use a folder without spaces or odd characters."; exit 1; }
key="$(head -n 1 "$pub")"
[[ "$key" =~ ^ssh-ed25519\ [A-Za-z0-9+/]+=*(\ .*)?$ ]] || { echo "$pub isn't an ed25519 public key."; exit 1; }
key="$(printf '%s\n' "$key" | awk '{print $1 " " $2}') nexus-minecraft"

command -v docker >/dev/null || echo "Note: Docker isn't installed here."
docker inspect "$container" >/dev/null 2>&1 || echo "Note: there's no container called $container (yet)."

tmp="$(mktemp)"; trap 'rm -f "$tmp"' EXIT
sed -e "s|@CONTAINER@|$container|g" -e "s|@DIR@|$dir|g" "$here/nexus-mc" > "$tmp"
install -m 755 -o root -g root "$tmp" /usr/local/bin/nexus-mc
install -m 755 -o root -g root "$here/nexus-mc-ssh" /usr/local/bin/nexus-mc-ssh

: > "$tmp"
for w in status start stop restart players; do
    printf '%s ALL=(root) NOPASSWD: /usr/local/bin/nexus-mc %s\n' "$user" "$w" >> "$tmp"
done
visudo -cf "$tmp" >/dev/null || { echo "The sudo rule didn't check out; nothing was changed in sudo."; exit 1; }
install -m 440 -o root -g root "$tmp" /etc/sudoers.d/nexus-minecraft

install -d -m 700 -o "$user" -g "$group" "$home/.ssh"
ak="$home/.ssh/authorized_keys"
{ grep -v ' nexus-minecraft$' "$ak" 2>/dev/null || true
  printf 'restrict,command="/usr/local/bin/nexus-mc-ssh" %s\n' "$key"; } > "$tmp"
install -m 600 -o "$user" -g "$group" "$tmp" "$ak"

echo "Done. The server is: $(/usr/local/bin/nexus-mc status)"
echo "Nexus's key can only run: status, start, stop, restart, players."
