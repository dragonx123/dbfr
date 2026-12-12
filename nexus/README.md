# Nexus

An assistant on your PC. Press the shortcut (Meta+Space by default), type, and Nexus:

- answers questions with your local AI (Ollama) and searches your brain notes (normal notes only)
- opens apps, controls music and volume, shows what your graphics card is doing
- starts, checks and stops the Minecraft server
- checks the PC's health, explains today's errors, and works out why something crashed
- fixes common problems, **only after you say yes**

Voice and "Hey Nexus" come next (Plan 2).

## Install (on the PC, in fish)

```fish
git clone https://github.com/dragonx123/dbfr ~/.local/share/nexus/repo; and bash ~/.local/share/nexus/repo/nexus/install.sh
```

It asks for:
- your brain address;
- the **agent key** (`BRAIN_AGENT_TOKEN` from the NAS, typed hidden);
- the AI model;
- your Minecraft folder and start script.

Re-run the same `bash …/install.sh` to update; Enter keeps every saved answer.

Remove it: `bash ~/.local/share/nexus/repo/nexus/install.sh --uninstall`. That keeps your settings and log; use `--purge` to remove them too.

## The fixes it can do (each asks first)

| Fix | What it runs |
|-----|--------------|
| Restart audio | restarts PipeWire and WirePlumber |
| Restart the desktop shell | restarts `plasmashell` (windows stay open) |
| Close a frozen app | closes your own program by name (never desktop parts, never Nexus) |
| Restart a failed service | only a service that's listed as failed |
| Clean the package cache | `paccache -rk2` (keeps the last 2 versions of each package) |
| System update | shows what will change, then opens `paru -Syu` in a terminal you watch |
| Restart / stop Minecraft | sends `stop` to the console, so the world saves |

Anything else, Nexus explains and writes the commands out for you to run yourself.

## Good to know

- **Minecraft** runs as a background service now. To see its console, run `tmux -L nexus-minecraft attach -t minecraft`; to leave without stopping it, press Ctrl+B, then D. To start it yourself: `systemctl --user start nexus-minecraft`.
- **Log:** every request is saved locally in `~/.local/share/nexus/log.jsonl` and never leaves the PC. To turn it off, put `log = false` in `~/.config/nexus/config.toml`.
- **Command line:** `~/.local/bin/nexus ask "how's my pc"` or `~/.local/bin/nexus chat`.
- **Not responding:** run `systemctl --user status nexus` and `journalctl --user -u nexus -n 30`.
