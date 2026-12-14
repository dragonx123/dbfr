# Notes for Claude: Nexus (the PC assistant)

- Tests: `cd nexus && python3 -m pytest -q tests` (fake Ollama, fake brain, fake commands: no network).
- The PC is CachyOS + KDE + fish: commands shown to the user are fish syntax.
- Safety rules, don't break them:
  - No tool may run a free-form command or take a command string. Every program runs through `run.cmd` with an argv list, and every AI-supplied argument is checked first.
  - The only long-running programs (microphone `arecord`, speaker `pw-play`) start through `run.stream` with fixed argv lists in `voice.py`; the AI never reaches them.
  - A yes is handled in code (`Assistant.confirm`), never by the model. Anything that changes the PC is `confirm=True` with a `describe`.
  - New fixes go in `nexus/fixes.py` as `fix_*` with `confirm=True` and a test.
  - Admin actions live only in `root/nexus-root`, which has exactly three: smart, restart-failed, clean-cache. Don't add a free-form one.
  - Minecraft on the mini PC: Nexus's SSH key is locked to `minipc/nexus-mc-ssh`, which allows exactly five words (status, start, stop, restart, players). Same rule: no free-form ones.
  - The agent key stays in `~/.config/nexus/config.toml` (mode 600). It must never reach the AI, the log or an error message.
- Repo is public: no IPs, hostnames or keys (a test checks for IPs).
