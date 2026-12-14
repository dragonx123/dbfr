# Nexus

An assistant on your PC. Press the shortcut (Meta+Space by default), type, and Nexus:

- answers questions with your local AI (Ollama) and searches your brain notes (normal notes only)
- opens apps, controls music and volume, shows what your graphics card is doing
- starts, checks and stops the Minecraft server
- checks the PC's health, explains today's errors, and works out why something crashed
- fixes common problems, **only after you say yes**

- with voice on: listens when you hold 🎙, press the talk shortcut, or say the wake word, and says its answers out loud

## Install (on the PC, in fish)

```fish
git clone https://github.com/dragonx123/dbfr ~/.local/share/nexus/repo; and bash ~/.local/share/nexus/repo/nexus/install.sh
```

It asks for:
- your brain address;
- the **agent key** (`BRAIN_AGENT_TOKEN` from the NAS, typed hidden);
- the AI model;
- your Minecraft folder and start script;
- whether to turn on **voice** (see below).

Re-run the same `bash …/install.sh` to update; Enter keeps every saved answer.

Remove it: `bash ~/.local/share/nexus/repo/nexus/install.sh --uninstall`. That keeps your settings and log; use `--purge` to remove them too.

## 🎙 Voice

Turn it on in the installer (re-run it; Enter keeps your other answers). Then:

- **Hold 🎙** in the window and talk; let go when you're done.
- **Talk shortcut** (Meta+Shift+Space by default): Nexus opens and listens for one request. It stops when you go quiet.
- **Wake word:** say "Hey Nexus" (or "Hey Jarvis" until you've trained "Hey Nexus", below), then your request.

Anything you asked out loud is answered out loud, through your **Kokoro** voice server (the installer asks for its
address, e.g. `http://…:8880/v1`; without one, answers are only shown). Commands are never read out, they stay in the
window. If Nexus asks "yes/no", just say yes or no: your yes is checked by Nexus's own code, not the AI.

Speech to text uses your Whisper server if you give the installer its address (the brain's `BRAIN_STT_PC_URL` one
works), otherwise Whisper runs inside Nexus on your graphics card (or the CPU). Audio never goes to the cloud,
recordings aren't saved, and the wake word listener pauses while Nexus is thinking or talking. It's light: a few
milliseconds of CPU per 80 ms of sound.

### Byte as Nexus's ears

Byte, the desk cat (`byte/`), can listen and answer for Nexus from anywhere in the house. Re-run the
installer, say yes to voice and to "Let Byte talk to Nexus", then follow `byte/README.md`, section 3.
Nexus then opens port 8790, to your home network only (it also refuses anyone else in code), and only
for Byte's key. Byte has his own conversation, separate from the window's.

### "Hey Nexus" (train it once, about an hour, free)

There's no ready-made "Hey Nexus", so you make one with openWakeWord's official training notebook on Google's free
GPUs (it makes thousands of fake voices saying it, so you don't record anything):

1. Open <https://colab.research.google.com/github/dscripka/openWakeWord/blob/main/notebooks/automatic_model_training.ipynb>
   and sign in with Google.
2. **Runtime → Change runtime type → T4 GPU → Save.**
3. Find the cell with `config["target_phrase"] = ["hey sebastian"]` and change it to `["hey nexus"]`. For a better
   model, also change `n_samples` to `5000` and `steps` to `20000` in that cell.
4. **Runtime → Run all.** Allow it when it asks. It takes about an hour (an error in the last, "optional" cell is fine).
5. In the 📁 **Files** panel on the left, open `my_custom_model`, then ⋮ next to `hey_nexus.onnx` → **Download**.
6. On the PC (fish):
   ```fish
   ~/.local/bin/nexus wakeword ~/Downloads/hey_nexus.onnx; and systemctl --user restart nexus
   ```

Wakes up when it shouldn't, or misses you? Set `wake_threshold` in `~/.config/nexus/config.toml` higher (e.g. `0.7`)
or lower (e.g. `0.35`), then restart it as above. `wake_word = false` turns the wake word off and keeps hold to talk.

## The fixes it can do (each asks first)

| Fix | What it runs |
|-----|--------------|
| Restart audio | restarts PipeWire and WirePlumber |
| Restart the desktop shell | restarts `plasmashell` (windows stay open) |
| Close a frozen app | closes your own program by name (never desktop parts, never Nexus) |
| Restart a failed service | only a service that's listed as failed |
| Clean the package cache | `paccache -rk2` (keeps the last 2 versions of each package) |
| System update | shows what will change, then opens `paru -Syu` in a terminal you watch |
| Restart / stop Minecraft | sends `stop` to the console (or stops the Docker container on the mini PC), so the world saves |

Anything else, Nexus explains and writes the commands out for you to run yourself.

## Good to know

- **Minecraft on the mini PC** (Docker): give the installer its SSH login (`you@minipc`) and say yes to setting it up.
  Nexus gets its own SSH key that can only do five things there: check, start, stop, restart, and see who's playing.
  To set it up by hand, from the repo folder on this PC (fish):
  `scp -r nexus/minipc you@minipc:nexus-minipc; and scp ~/.config/nexus/minecraft_key.pub you@minipc:nexus-minipc/`
  then on the mini PC (bash): `sudo bash nexus-minipc/setup-minecraft.sh nexus-minipc/minecraft_key.pub`.
  A different container name or compose folder goes after the key file (defaults: `minecraft`, `~/apps/minecraft`).
- **Minecraft on this PC** runs as a background service. To see its console, run `tmux -L nexus-minecraft attach -t minecraft`; to leave without stopping it, press Ctrl+B, then D. To start it yourself: `systemctl --user start nexus-minecraft`.
- **Log:** every request is saved locally in `~/.local/share/nexus/log.jsonl` and never leaves the PC. To turn it off, put `log = false` in `~/.config/nexus/config.toml`.
- **Command line:** `~/.local/bin/nexus ask "how's my pc"` or `~/.local/bin/nexus chat`.
- **Voice not working:** check the microphone isn't muted in the volume applet, then `journalctl --user -u nexus -n 30`.
- **Not responding:** run `systemctl --user status nexus` and `journalctl --user -u nexus -n 30`.
