# Nexus, the PC assistant ("Hey Nexus") — design

## Intent

The user wants a movie-style assistant called **Nexus** that lives on their main PC: they talk to it (voice or a
shortcut), it answers questions, knows their brain notes, does a few things on the PC, checks the PC's
health, explains errors and crashes, and fixes common problems once they say yes. It is an
**assistant, not automation**: nothing happens unless the user asked for it.

Brain Chat stays as it is. This is a separate program that runs on the PC, next to `brain/` and `byte/`
in this repo.

## The PC

CachyOS (Arch-based), KDE Plasma, fish shell, RTX 4070 Super 12 GB, 32 GB RAM, Ollama already
installed. It reaches the NAS over the LAN or Tailscale. A Minecraft server runs on the PC and is
started with a script or command. Kokoro (text to speech) and possibly a GPU whisper server
(`BRAIN_STT_PC_URL`) already exist for the brain.

## Goals

1. **Two ways to talk to it**, built in this order:
   - a **shortcut key** (a KDE global shortcut, e.g. Meta+Space) that opens a small popup: type, or
     hold to talk; the answer shows in the popup and can be spoken;
   - a **"Hey Nexus" wake word** (openWakeWord, on the CPU), which listens, takes one request and
     answers out loud. There's no ready-made "hey nexus" model, so one is trained with openWakeWord's
     synthetic-voice training (no recordings needed; about an hour on the PC's GPU), and the trained
     model ships with the assistant.
2. **Answer questions** with the local AI (Ollama on the PC), and **about the user's notes** through
   the brain's MCP endpoint (`/mcp`) with the **agent key** (`BRAIN_AGENT_TOKEN`): normal notes only.
   It may read and search any normal note; it may **add a task** (`add_task`) or **save a memory**
   (`remember`) right away; **writing or changing a note** (`write_note`, `append_note`) needs a yes.
3. **PC actions** (run right away, they're harmless):
   - open an app (from the KDE menu's `.desktop` entries);
   - music: play/pause, next, previous, volume, "what's playing" (MPRIS, via `playerctl`, and
     PipeWire/`wpctl` for volume);
   - GPU status (`nvidia-smi`: temperature, load, VRAM, which processes use it);
   - Minecraft server: start, status; stop needs a yes. The server runs as a **user systemd service**
     wrapping the user's existing start script, with its console inside a `tmux` session, so a clean
     stop sends `stop` to the console (never a kill unless it hasn't exited after a timeout), and the
     user can still attach to the console. The installer sets this up; the user no longer starts it in a
     plain terminal.
4. **Health and diagnosis (read-only):**
   - "How's my PC?": CPU/GPU temps and load, RAM/VRAM, disk space, SMART drive health, failed
     systemd units (system and user), uptime;
   - "What errors happened today?": journal errors/warnings for a time window, repeats grouped,
     explained in plain words;
   - "Why did X crash?": coredumps (`coredumpctl`), the journal around that time, NVIDIA Xid errors,
     out-of-memory kills; then a likely cause and what to try.
5. **Known fixes, after a yes.** A fixed list of tested scripts. The AI may offer one; it runs only after
   the user confirms (click or "yes"). Starter list:
   - restart audio (PipeWire/WirePlumber, user services);
   - restart the KDE shell (`plasmashell`);
   - kill a frozen app (by name, after showing which process);
   - restart a failed service (user service directly; system service via the root helper);
   - clear old package cache (`paccache -rk2`) when the disk is full;
   - run a system update: first show what will change (official repos and AUR, e.g. `checkupdates`
     and `paru -Qua`), then on a yes **open a Konsole window running `paru -Syu`** so the user watches
     and answers its prompts. Nothing updates in the background; the root helper is not involved.
     (The user can also keep using CachyOS Hello for updates.)
   - restart / stop the Minecraft server.
6. **Anything not on the list:** the assistant writes the command for the user to run themselves, in
   **fish** syntax, with a one-line explanation of what it does. It never runs it.
7. **Local log** of each request: what was asked, which tools ran, what was suggested, whether the user
   said yes, how it ended. This is for the user to read and for a later fine-tune.

## Non-goals

- Running on its own: no schedules, no warnings it raises by itself, no background fixes (maybe later,
  one approved automation at a time).
- Clicking around the screen or controlling the mouse/keyboard.
- Replacing Brain Chat, Hermes or the morning brief.
- Reaching the PC from other machines (that's a separate thing; SSH on the PC is still off).
- Fine-tuning in v1 (see Phase 2).

## Anti-goals (a failure even if it works)

- The AI can run any command it makes up, or any command with admin rights.
- A fix runs without the user saying yes.
- The agent key or any other secret reaches the AI, the log or the repo.
- Local or private notes reach the assistant (the agent key already blocks them).
- It listens all the time and sends audio anywhere off the PC, or keeps recordings.
- It opens a port to the LAN or internet.
- The PC feels slower: the wake word listener must stay light while gaming.

## Constraints

- Repo is public: no IPs, hostnames, tokens or personal details in code or docs. Settings (brain URL,
  agent key, Ollama model, Minecraft command and folder, TTS/STT URLs, shortcut) live in a config file
  in the user's home folder, created by the installer, readable only by the user.
- Every command shown to the user is fish syntax; one copy-paste install command for the PC.
- Python, like the rest of the repo; no network in tests (fake Ollama/MCP/tools, as `brain/tests` do).
- Admin rights: only a small root helper with a fixed set of actions (SMART read, restart a named
  system service, package cache clean), allowed through one sudoers/polkit rule for
  that helper only. The AI only ever picks an action name and checked arguments.
- Every tool argument is checked against a list (app names from `.desktop` files, unit names from
  systemd, process names that exist) before anything runs; no shell strings built from AI text.
- Works if the NAS is down (no notes, everything else works) and if Ollama is down (a clear "the AI
  isn't running" instead of hanging).

## Approaches

- **A. Our own small assistant on the PC (picked).** Popup + wake word + Ollama tool calling + a fixed
  set of actions, fixes and read-only checks; notes through the brain's MCP with the agent key; voice
  through Whisper and Kokoro. Full control over safety and feel; the most to build.
- **B. An off-the-shelf AI desktop app with MCP plug-ins** (e.g. Goose). Less code, but no real wake
  word or popup, and most give the AI shell access by default.
- **C. OpenJarvis / Open Interpreter-style agents.** Real and runnable, but they're agent frameworks
  that run code, overlap with the brain and Hermes, and don't do the voice/popup/app-control part.

The user picked A because it's the only one with a wake word plus a popup while keeping the AI to
safe actions.

## Decided by the user

- Assistant, not automation: acts only when asked.
- Lives on the PC, not inside Brain Chat.
- Both the shortcut and the wake word, shortcut first.
- Knows the notes.
- Health checks and crash diagnosis.
- Fixes only from a known list, after a yes; anything else is written out for the user to run.
- Unsloth later, not now.
- Notes: read freely; add tasks and memories right away; writing or changing a note needs a yes.
- Minecraft runs as a background service with its console in tmux, so it can be stopped cleanly.
- System updates open a Konsole window running `paru` after showing what will change.

## My calls (correctable)

- The assistant is called **Nexus** (the user's choice); wake word "Hey Nexus", custom-trained as
  above. Folder name `nexus/`.
- Speech to text: reuse the GPU whisper server if `BRAIN_STT_PC_URL` is set up, otherwise run
  faster-whisper in the assistant itself on the GPU. Audio never leaves the PC.
- Speech: the existing Kokoro server.
- Default model: a tool-calling model that fits 12 GB next to a game (e.g. Qwen 3 8B); the installer
  lets the user pick from what's in Ollama.
- Runs as a user systemd service started at login, so it lives in the KDE session (needed for apps,
  music, popup).
- The popup is a small Qt window (PySide6), matching KDE.
- The log is a local JSON-lines file in the user's data folder; the user can turn it off.

## Phase 2 (not now)

Optional Unsloth fine-tune of a small model from the local log, if the stock model keeps picking the
wrong tool or misreading logs.

## Left to the builder

Package layout and folder name; the exact tool schemas; how journal/coredump output is trimmed before
it reaches the model; popup styling; how the wake word pauses while the user is talking; install and
uninstall details; how the Minecraft start script and folder are configured.

## Decided while building voice (Plan 2)

- "Hey Nexus" is trained with openWakeWord's official Colab notebook instead of on the PC: the training
  stack needs Python 3.10-era packages and ~17 GB of data, which CachyOS's Python can't install cleanly.
  Until it's trained, the ready-made "Hey Jarvis" model works.
- A talk shortcut (Meta+Shift+Space) opens Nexus and listens until you go quiet, because KDE global
  shortcuts can't tell when a key is let go; holding 🎙 in the window is the hold-to-talk.
- Only requests asked out loud are answered out loud; a yes/no question is followed by listening once more.
