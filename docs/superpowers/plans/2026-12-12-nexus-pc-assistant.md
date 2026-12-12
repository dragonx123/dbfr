# Nexus (text assistant) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Nexus on the user's PC: a shortcut popup where they type to a local AI that answers questions,
knows their brain notes, does a few PC actions, checks PC health, explains errors and crashes, and runs
fixes from a known list only after a yes.

**Architecture:** A Python package `nexus/nexus/` that runs as a user systemd service in the KDE
session. A tool registry holds every action the AI may call. Each tool's arguments are checked before
it runs, and some tools are marked "needs a yes". An assistant loop talks to Ollama
(`/api/chat` with tools). When the AI calls a tool that needs a yes, the loop stops and asks the user.
The tool runs only when the user confirms, and that happens in code, not in the model. A PySide6 popup
listens on a local socket; `nexus show` (bound to a KDE shortcut) raises it. A tiny root helper does the
three things that need admin rights. **Voice and the "Hey Nexus" wake word are Plan 2** and are not
in this plan. This plan builds what Plan 2 plugs into: `Assistant.ask()` and the popup service.

**Tech Stack:** Python ≥ 3.11 (stdlib only in the core: `urllib`, `json`, `subprocess`, `tomllib`),
PySide6 (popup only), Ollama, brain MCP over HTTP, systemd user units, tmux, playerctl, wpctl,
nvidia-smi, lm_sensors, smartctl, pacman-contrib, paru, konsole. Tests: pytest + unittest.mock.

**Spec:** `docs/superpowers/specs/2026-12-12-pc-assistant-design.md`

## Global Constraints

- Repo is public: no IPs, hostnames, tokens or personal details in code, tests or docs. Tests use
  `example.invalid` / `127.0.0.1` fakes.
- Settings live in `~/.config/nexus/config.toml` (mode 600), created by the installer, never in the
  repo. If the config is readable by others, `load_config` resets it to 600.
- The agent key never reaches the AI, the log, any error text, or the repo.
- Never `shell=True`, and never a command string built from AI text. Every command is an argv list,
  and every AI-supplied argument is checked against a list of real values (apps, units, processes)
  first.
- There is no tool that runs a free-form command. For problems not on the fix list, the AI writes
  **fish** commands for the user to run themselves.
- Only these tools need a yes: `minecraft_stop`, `write_note`, `append_note`, and every `fix_*`.
- Admin rights only through `/usr/local/lib/nexus/nexus-root`, with exactly three actions: `smart`,
  `restart-failed <unit>`, `clean-cache`.
- Works when the NAS is down (no notes; everything else works) and when Ollama is down: you get
  "The AI isn't running (Ollama). Start it with: systemctl start ollama" within 5 s.
- No network in tests: fake Ollama and fake MCP servers in-process, fake command runner.
- User-facing commands in docs and installer output are fish syntax.
- Tests: `cd nexus && python3 -m pytest -q tests`. The brain suite must stay green:
  `cd brain && python3 -m pytest -q tests`.

## Review Focus

1. The AI calls an unknown tool, gives bad or missing arguments, or sends arguments as a JSON string. The
   error goes back to the model as text, the loop continues, and nothing crashes.
2. An app name that is ambiguous or doesn't match ("open steam" with two Steam entries, "open
   blender" when it's not installed) lists the choices or says "not found". It never launches a guess.
3. A "yes" when nothing is pending, a "yes" after a new question replaced the pending action, or a
   pending action older than 5 minutes: nothing runs.
4. A huge journal (thousands of lines) or non-UTF-8 bytes in logs: output is trimmed to the stated
   limits and decoded with replacement, with no crash.
5. Ollama or the NAS is down or slow: there's a clear message within the timeout, and the popup doesn't
   freeze. AI calls run off the UI thread.

---

### Task 1: Package, config, command runner, local log

**Files:**
- Create: `nexus/nexus/__init__.py` (`VERSION = "0.1.0"`), `nexus/nexus/config.py`, `nexus/nexus/run.py`,
  `nexus/nexus/log.py`, `nexus/tests/conftest.py`, `nexus/tests/test_core.py`

**Interfaces:**
- Produces:
  - `Config` (frozen dataclass) with these fields:
    - `ollama_url="http://127.0.0.1:11434"`
    - `model="qwen3:8b"`
    - `brain_url=""`
    - `agent_key=""`
    - `minecraft_dir=""`
    - `minecraft_script=""`
    - `log=True`
    - `shortcut="Meta+Space"`
    - `tts_url=""`
    - `stt_url=""`
  - `load_config(path: Path | None = None) -> Config`. The default path is
    `$XDG_CONFIG_HOME/nexus/config.toml` (falling back to `~/.config/...`). A missing file gives the
    defaults. Unknown keys are ignored.
  - `run.cmd(argv: list[str], timeout: float = 20, input: str | None = None) -> run.Result`, where
    `Result` is a dataclass with `code: int, out: str, err: str`.
    - It decodes with `errors="replace"`.
    - On timeout, it returns code 124 and `err="timed out"`.
    - If the program is missing, it returns code 127 and `err="<name> isn't installed"`.
    - Tests replace it through the `fake_run` fixture.
  - `log.write(entry: dict) -> None` appends JSON lines to `$XDG_DATA_HOME/nexus/log.jsonl`, or does
    nothing when `Config.log` is false.
  - `conftest.py`:
    - `fake_run` fixture: an object whose `.on(prefix: list[str], out="", code=0, err="")` registers
      answers by argv prefix, longest prefix wins. It records `.calls: list[list[str]]` and monkeypatches
      `nexus.run.cmd`. An argv with no registered prefix returns `Result(127, "", "not faked")`.
    - `tmp_home` fixture: sets `HOME`, `XDG_CONFIG_HOME` and `XDG_DATA_HOME` to temporary folders.

- [ ] **Step 1: Write the failing tests** in `nexus/tests/test_core.py`:
  - `test_config_defaults_and_file`:
    - with no file, `load_config(p).model == "qwen3:8b"`;
    - after writing `model = "gemma3:12b"\nagent_key = "k"\nbogus = 1`, it gives `model == "gemma3:12b"`
      and `agent_key == "k"`;
    - a file with mode 0o644 is mode 0o600 after loading.
  - `test_run_missing_program_and_timeout`:
    - `cmd(["nexus-no-such-prog"]).code == 127` and its `err` contains "isn't installed";
    - `cmd(["sleep","5"], timeout=0.2).code == 124`.
  - `test_run_bad_bytes`: `cmd(["printf", "\\377ok"]).out.endswith("ok")`, with no exception.
  - `test_log_writes_and_can_be_off`:
    - two `log.write` calls give two JSON lines in `tmp_home`'s `log.jsonl`;
    - with `log=False` in the config, no file is written.
  - `test_fake_run_prefix`:
    - after `fake_run.on(["systemctl","--user"], out="a")` and
      `fake_run.on(["systemctl","--user","restart"], out="b")`, restart returns "b", status returns
      "a", and `calls` records both.
- [ ] **Step 2: Run** `cd nexus && python3 -m pytest -q tests`. Expected: FAIL (`ModuleNotFoundError: nexus`).
- [ ] **Step 3: Implement** `config.py`, `run.py` and `log.py` with the signatures above. `log.write`
  reads the config through `load_config()` each call. Entries get a `ts` added (ISO local time).
- [ ] **Step 4: Run** the same command. Expected: 5 passed.
- [ ] **Step 5: Commit** `git add nexus && git commit -m "Nexus: package, config, safe command runner, local log"`

### Task 2: Tool registry and PC actions (apps, music, GPU, Minecraft)

**Files:**
- Create: `nexus/nexus/registry.py`, `nexus/nexus/actions.py`, `nexus/tests/test_actions.py`

**Interfaces:**
- Consumes: `run.cmd`, `Config`, `fake_run`.
- Produces:
  - `ToolError(Exception)`.
  - `Tool` dataclass, with these fields:
    - `name: str`
    - `description: str`
    - `params: dict` (JSON-schema `properties`)
    - `required: list[str]`
    - `func: Callable[..., str]`
    - `confirm: bool = False`
    - `describe: Callable[..., str] | None = None`, which writes the yes/no question from the args.
  - The `@tool(name, description, params=None, required=(), confirm=False, describe=None)` decorator
    registers into `REGISTRY: dict[str, Tool]`.
  - `schemas() -> list[dict]` returns the Ollama `tools` format
    (`{"type":"function","function":{name,description,parameters}}`).
  - `call(name: str, args: dict | str) -> str`:
    - it accepts a JSON-string `args` too;
    - it raises `ToolError` for an unknown tool, a missing required arg, an unknown arg, or a
      non-string where a string is expected;
    - it calls `func(**args)`.
  - Tools defined in `actions.py`:
    - **`open_app(name)`:**
      - It finds apps in `.desktop` files under `$XDG_DATA_HOME/applications` and each
        `$XDG_DATA_DIRS/applications` (default `/usr/local/share:/usr/share`).
      - It skips `NoDisplay=true` and `Hidden=true`, and matches against `Name` and the file id.
      - Matching is case-insensitive: an exact name first, then substring, then
        `difflib.get_close_matches(cutoff=0.75)`.
      - One match: it launches with `["kioclient", "exec", path]`. If that returns 127, it falls back to
        `["gio", "launch", path]`. It returns `"Opened <Name>."`.
      - Several matches: it returns `"Which one? A, B, C"`, up to 5. No match: `"I can't find an app
        called <name>."`
    - **Music:**
      - `music(action)`: the action is one of `play_pause|next|previous|now_playing`. The commands are
        `playerctl play-pause|next|previous`, and `now_playing` uses
        `playerctl metadata --format "{{artist}} - {{title}} ({{status}})"`. An exit code ≠ 0 returns
        `"No music player is running."`
      - `volume(level=None)` takes a whole number from 0–150. `None` reads it with
        `wpctl get-volume @DEFAULT_AUDIO_SINK@`, giving `"Volume 40%"`. A number sets it with
        `wpctl set-volume @DEFAULT_AUDIO_SINK@ <n>%`. A number outside the range raises `ToolError`.
    - **`gpu_status()`:**
      - It runs `nvidia-smi --query-gpu=name,temperature.gpu,utilization.gpu,memory.used,memory.total
        --format=csv,noheader,nounits`.
      - It also runs `nvidia-smi --query-compute-apps=process_name,used_memory --format=csv,noheader,nounits`.
      - The answer looks like `"RTX 4070 SUPER: 61°C, 34% load, 9.1 of 12.0 GB VRAM. Using it: ollama
        7.9 GB"`. Process names are shown as their base name, and the list is limited to the top 5 by
        memory.
    - **Minecraft:**
      - `minecraft(action)` takes `start|status`, using `systemctl --user start|is-active
        nexus-minecraft`. Status returns `"Minecraft server is running."` or
        `"Minecraft server is stopped."`
      - `minecraft_stop()` needs a yes, with describe `"Stop the Minecraft server?"`. It runs
        `systemctl --user stop nexus-minecraft`.
      - If `minecraft_script` is empty in the config, every Minecraft tool returns
        `"Minecraft isn't set up yet: re-run the Nexus installer."`

- [ ] **Step 1: Write the failing tests** in `test_actions.py`. Use temporary `.desktop` files and
  `fake_run`.
  - `test_registry_validates`:
    - an unknown tool, a missing arg, an extra arg and `args='{"name": 3}'` each raise `ToolError`;
    - `call("music", '{"action":"next"}')` works;
    - `schemas()` lists `open_app` with `required == ["name"]`.
  - `test_open_app_exact_fuzzy_ambiguous_missing`:
    - the desktop files are `firefox.desktop` (Name=Firefox), `steam.desktop` (Name=Steam),
      `steam-beta.desktop` (Name=Steam (Beta)), and `hidden.desktop` (NoDisplay=true, Name=Secret);
    - "firefox" opens Firefox and the last call is `["kioclient","exec",<firefox path>]`;
    - "firefx" opens Firefox through the fuzzy match;
    - "steam" opens Steam, because an exact name beats substring;
    - "ste" returns "Which one? Steam, Steam (Beta)" and launches nothing;
    - "secret" and "blender" return "I can't find an app called …" and launch nothing.
  - `test_open_app_falls_back_to_gio`: kioclient is unfaked (127), so it calls `["gio","launch",path]`.
  - `test_music_and_volume`:
    - `now_playing` gives "Artist - Title (Playing)";
    - a playerctl exit code of 1 gives "No music player is running.";
    - `volume(40)` calls set-volume with "40%";
    - `volume(200)` raises `ToolError`.
  - `test_gpu_status`: faked csv lines give the exact string above, with ollama shown by base name and
    `7.9 GB`.
  - `test_minecraft`:
    - an empty script gives the "isn't set up yet" message;
    - with a script set, `status` maps `active` to running;
    - the `minecraft_stop` tool has `confirm=True`.
- [ ] **Step 2: Run** `cd nexus && python3 -m pytest -q tests`. Expected: FAIL (no `nexus.registry`).
- [ ] **Step 3: Implement** `registry.py` and `actions.py`. `actions.py` imports `registry` and is
  imported by `nexus/tools.py` (Task 5 creates it). For now, the tests import `nexus.actions` directly.
- [ ] **Step 4: Run** it again. Expected: all pass.
- [ ] **Step 5: Commit** `git commit -am "Nexus: tool registry, open apps, music, GPU, Minecraft"` (plus `git add`).

### Task 3: Health and diagnosis (read-only)

**Files:**
- Create: `nexus/nexus/health.py`, `nexus/tests/test_health.py`

**Interfaces:**
- Consumes: `registry.tool`, `run.cmd`, `fake_run`.
- Produces these tools (all `confirm=False`, all read-only):
  - **`pc_health()`** returns one line per item, in this order. Any part that fails shows
    `"<item>: couldn't check (<reason>)"` and the rest still appear.
    1. **CPU:** temperature from `sensors -j` (the first `k10temp` `Tctl` `temp1_input`, else the first
       `*_input` under a `coretemp`/`k10temp` chip), plus load average from `os.getloadavg()`.
    2. **GPU:** the first line of `gpu_status()`.
    3. **RAM:** used/total GB from `/proc/meminfo` (`MemTotal - MemAvailable`).
    4. **Disk:** free GB and % for `/` and `$HOME` (`shutil.disk_usage`; one line if they're on the same
       device). Below 10% free, the line ends with `" — low"`.
    5. **Drives:** `sudo -n /usr/local/lib/nexus/nexus-root smart` gives lines like
       `"nvme0n1 PASSED"`. If the exit code ≠ 0, the line is
       `"Drives: couldn't check (re-run the Nexus installer)"`.
    6. **Failed services:** `systemctl --failed --plain --no-legend` and the same with `--user`. Names
       only, or `"none"`.
    7. **Uptime:** from `/proc/uptime`, like `"3 h 12 min"`.
    - The file paths `/proc/meminfo` and `/proc/uptime` are module constants, so tests can point them
      at temporary files.
  - **`recent_errors(since="today")`:**
    - `since` must be one of `today|1h|6h|24h|boot`. These map to journalctl `-S today`, `-S -1h`,
      `-S -6h`, `-S -24h` and `-b`.
    - It runs `journalctl -p warning <since> -o short-iso --no-pager -q -n 3000`.
    - It groups lines by message after stripping the timestamp, host and `[pid]`, and counts repeats.
    - It returns the top 30 groups as `"<count>× <unit>: <message[:200]>"` (last time seen first),
      with a header `"<N> warnings/errors since <since> (<G> kinds):"`.
    - If journalctl says `No journal files were found` or exits with 1 and "permission", it returns
      `"I can't read the system log: add yourself to the wheel group, then log out and back in:
      sudo usermod -aG wheel $USER"`.
  - **`why_crashed(app="", since="24h")`** collects four sections, each limited to 40 lines and 4000
    characters, and returns them as text for the AI to explain:
    1. **Crashes:** `coredumpctl list --no-pager -q -S <since>`, filtered to rows whose executable
       contains `app` (case-insensitive) when `app` is given. For the newest match, it adds the first
       60 lines of `coredumpctl info --no-pager <PID>`.
    2. **Log around then:** if there's a crash, the journal within ±2 min of its time,
       `-p warning`, 40 lines.
    3. **NVIDIA errors:** `journalctl -k -S <since> -g "NVRM: Xid" --no-pager -q -o short-iso`.
    4. **Out of memory:** `journalctl -k -S <since> -g "Out of memory|oom-kill|Killed process"
       --no-pager -q -o short-iso`, plus `journalctl -u systemd-oomd -S <since> --no-pager -q`.
    - When all four are empty, it returns `"No crashes, GPU errors or out-of-memory kills since
      <since>."`

- [ ] **Step 1: Write the failing tests** (fake runner plus temporary /proc files):
  - `test_pc_health_all_parts`:
    - fake sensors JSON with k10temp Tctl at 55.0, the nvidia csv, and a meminfo of 32 GB total with
      20 GB available, so 12.0 of 32.0 GB is used;
    - smart gives "nvme0n1 PASSED";
    - system failed units give `bluetooth.service loaded failed failed X`, and user failed units give
      nothing;
    - an uptime of `11520.5`;
    - the output contains "55", "12.0 of 32.0 GB", "nvme0n1 PASSED", "bluetooth.service" and "3 h 12 min".
  - `test_pc_health_parts_fail_independently`:
    - sensors is unfaked (127) and smart exits with 1;
    - the output still has the RAM and uptime lines, "CPU: couldn't check", and "re-run the Nexus
      installer".
  - `test_recent_errors_groups_and_trims`:
    - 3,000 fake journal lines: one message repeated 2,500×, plus 500 distinct ones and a `\xff` byte;
    - the output has "2500×", at most 31 lines, and every line ≤ 260 characters;
    - the call used `-n 3000`.
  - `test_recent_errors_bad_since_and_no_access`:
    - `since="yesterday"` raises `ToolError`;
    - journalctl exiting 1 with "permission denied" gives the wheel message.
  - `test_why_crashed_sections`:
    - coredumpctl lists a `/usr/bin/java` crash with PID 4242;
    - an Xid line and an oom-kill line are faked;
    - `why_crashed("java")` contains "Crashes", "4242", "NVIDIA errors", "Xid 79" and
      "Out of memory";
    - `coredumpctl info --no-pager 4242` was called.
  - `test_why_crashed_nothing`: everything is empty, so it returns the "No crashes…" sentence.
- [ ] **Step 2: Run** `cd nexus && python3 -m pytest -q tests/test_health.py`. Expected: FAIL.
- [ ] **Step 3: Implement** `health.py`.
- [ ] **Step 4: Run** the full nexus suite. Expected: all pass.
- [ ] **Step 5: Commit** `"Nexus: PC health, recent errors, crash diagnosis"`.

### Task 4: Known fixes and the root helper

**Files:**
- Create: `nexus/nexus/fixes.py`, `nexus/root/nexus-root` (Python, run as root), `nexus/tests/test_fixes.py`

**Interfaces:**
- Consumes: `registry.tool`, `run.cmd`, `actions.minecraft*`.
- Produces: tools, all `confirm=True`, each with a `describe`:
  - **`fix_restart_audio()`**: "Restart audio (PipeWire)?" It runs
    `systemctl --user restart pipewire pipewire-pulse wireplumber`.
  - **`fix_restart_desktop()`**: "Restart the KDE desktop shell? Open windows stay open." It runs
    `systemctl --user restart plasma-plasmashell`.
  - **`fix_kill_app(name)`**:
    - It finds the user's own processes whose `/proc/<pid>/comm` or argv[0] base name matches `name`
      case-insensitively. `PROC` is a module constant for tests.
    - Describe: "Close <name> (PIDs 123, 456)? Unsaved work in it is lost." If nothing matches, describe
      says "Nothing called <name> is running", and running it returns the same text.
    - It sends SIGTERM, waits up to 5 s, then sends SIGKILL to the ones still alive.
      `os.kill` is behind `fixes._kill` for tests.
  - **`fix_restart_service(unit)`**:
    - `unit` must match `^[A-Za-z0-9@._:-]+\.(service|socket|timer)$`. A bare name gets `.service`
      added.
    - If it's in the failed list for `--user`, it runs `systemctl --user restart <unit>`.
    - If it's in the system failed list, it runs `sudo -n /usr/local/lib/nexus/nexus-root
      restart-failed <unit>`.
    - Otherwise it raises `ToolError("<unit> isn't a failed service")`.
  - **`fix_clean_package_cache()`**: "Delete old package downloads (keeps the last 2 of each)?" It runs
    `sudo -n /usr/local/lib/nexus/nexus-root clean-cache`.
  - **`fix_system_update()`**:
    - Describe lists the pending updates: `checkupdates` (exit code 2 = none) plus `paru -Qua` when
      `paru` exists. It shows a count and up to 15 names: "Update 23 packages (linux, mesa, …)? A
      terminal opens; answer its questions there." With none pending, describe is
      "Everything is up to date."
    - Running it calls `["konsole", "--hold", "-e", "paru", "-Syu"]`, or
      `["konsole","--hold","-e","sudo","pacman","-Syu"]` without paru. It does not wait for the
      terminal and returns "Opened the update in a terminal."
  - **`fix_restart_minecraft()`**: "Restart the Minecraft server? Players get disconnected." It runs
    `systemctl --user restart nexus-minecraft`.
  - **`nexus-root`** (argv only, no shell, `#!/usr/bin/python3 -I`):
    - `smart`: for each disk from `lsblk -dno NAME,TYPE` with TYPE `disk`, run
      `smartctl -H -j /dev/<name>` and print `<name> PASSED|FAILED|unknown`.
    - `restart-failed <unit>`: same regex; it runs `systemctl restart <unit>` only if
      `systemctl is-failed <unit>` prints `failed`, and exits 2 otherwise.
    - `clean-cache`: runs `paccache -rk2`.
    - Anything else: usage on stderr, exit 64.
    - `nexus-root` exposes a `main(argv, run=subprocess.run)`, so it can be tested by importing it as a
      file (`importlib.machinery.SourceFileLoader`).

- [ ] **Step 1: Write the failing tests**:
  - `test_fix_tools_all_need_yes`: every `REGISTRY` name starting with `fix_` has `confirm=True` and a
    `describe`. The only `confirm=True` tools outside `fix_` are `minecraft_stop`, `write_note` and
    `append_note`. Check `write_note` and `append_note` after Task 5, using
    `set(...) <= {"minecraft_stop","write_note","append_note"}`.
  - `test_kill_app`:
    - fake PROC entries: comm `steam` with PID 11, comm `steamwebhelper` with PID 12, and comm
      `firefox` with PID 13;
    - the describe of "steam" names 11 only;
    - running it calls `_kill(11, SIGTERM)`;
    - "blender" says nothing is running and kills nothing.
  - `test_restart_service_rules`:
    - a user failed unit uses `systemctl --user restart`;
    - a system failed unit uses `sudo -n … restart-failed bluetooth.service`;
    - a unit that isn't failed raises;
    - `"x; rm -rf ~"` raises `ToolError`, and nothing is run.
  - `test_system_update_preview_and_run`:
    - checkupdates lists 3 packages and paru exists, so describe contains "Update 3 packages";
    - running it calls the konsole paru argv;
    - checkupdates exiting 2 with no AUR updates gives "Everything is up to date."
  - `test_root_helper`:
    - `main(["restart-failed","sshd.service"])` with is-failed printing `active` exits 2 and never
      restarts;
    - with `failed`, it restarts;
    - `main(["rm","-rf","/"])` exits 64;
    - `smart` prints "nvme0n1 PASSED" from faked lsblk and smartctl (`{"smart_status":{"passed":true}}`).
- [ ] **Step 2: Run** `cd nexus && python3 -m pytest -q tests/test_fixes.py`. Expected: FAIL.
- [ ] **Step 3: Implement** `fixes.py` and `root/nexus-root`.
- [ ] **Step 4: Run** the full nexus suite. Expected: all pass, with the confirm-set test passing on the
  subset check.
- [ ] **Step 5: Commit** `"Nexus: known fixes after a yes, tiny root helper"`.
- [ ] **Step 6: Halfway review.** Dispatch a fresh reviewer on the branch range from Task 1's BASE to
  HEAD, focused on the safety rules: no free-form commands, the root helper's three actions, argument
  checks, and which tools need a yes. Fix Critical and Important findings test-first before Task 5.

### Task 5: Brain notes over MCP

**Files:**
- Create: `nexus/nexus/notes.py`, `nexus/nexus/tools.py`, `nexus/tests/test_notes.py`

**Interfaces:**
- Consumes: `Config.brain_url`, `Config.agent_key`, `registry.tool`.
- Produces:
  - **`mcp_call(name: str, args: dict) -> str`**:
    - It POSTs `{"jsonrpc":"2.0","id":1,"method":"tools/call","params":{"name":…,"arguments":…}}`
      to `<brain_url>/mcp` with `Authorization: Bearer <agent_key>`, with a timeout of 15.
    - It returns the joined text content. With `isError`, it returns `"The brain said: <text>"`.
    - A network error, timeout or HTTP status ≥ 400 gives `"Your brain (NAS) isn't reachable right
      now."`, or for 401/403 `"The brain rejected the agent key: re-run the Nexus installer."`.
    - The key never appears in any returned or raised text.
  - Tools:
    - `search_notes(query)` calls `search_brain`;
    - `read_note(path)` calls `read_note`;
    - `add_task(text)` calls `add_task`;
    - `remember(fact)` calls `remember`;
    - `write_note(path, content)` needs a yes, with describe `"Write the note <path> (<n> characters)?"`;
    - `append_note(path, content)` needs a yes, with describe `"Add to the note <path>?"`.
    - An empty `brain_url` or `agent_key` gives "Notes aren't set up: re-run the Nexus installer."
  - `nexus/nexus/tools.py` imports `actions, health, fixes, notes` and re-exports `registry.REGISTRY`,
    `schemas` and `call`. This is the one import later tasks use.

- [ ] **Step 1: Write the failing tests** with an in-process `ThreadingHTTPServer` fake brain. It records
  requests, answers `tools/call`, returns 401 for a wrong key, and has a `/slow` mode that sleeps past
  the timeout. Monkeypatch the timeout to 0.5 for that test.
  - `test_search_and_add_task`: the request body has `"name": "search_brain"`, the header is
    `Bearer k`, and the result text comes back.
  - `test_brain_down_and_bad_key`:
    - with the port closed, the result is "isn't reachable";
    - a wrong key gives "rejected the agent key";
    - in both, `"k"` (a distinctive key like `"agent-key-xyz"`) is not in the text.
  - `test_write_needs_yes`: `REGISTRY["write_note"].confirm` and `append_note`'s are True, while
    `add_task`'s and `remember`'s are False.
  - `test_not_configured`: an empty `brain_url` gives the "aren't set up" message without network.
- [ ] **Step 2: Run**. Expected: FAIL.
- [ ] **Step 3: Implement** `notes.py` and `tools.py`.
- [ ] **Step 4: Run** the full nexus suite. Expected: all pass, including Task 4's confirm-set test.
- [ ] **Step 5: Commit** `"Nexus: brain notes through the agent key"`.

### Task 6: Assistant loop with yes/no, and the `nexus` command

**Files:**
- Create: `nexus/nexus/assistant.py`, `nexus/nexus/__main__.py`, `nexus/tests/test_assistant.py`

**Interfaces:**
- Consumes: `tools.schemas()`, `tools.call()`, `REGISTRY`, `Config`, `log.write`.
- Produces:
  - `Reply` dataclass:
    - `text: str`
    - `pending: str | None` (the question, when a yes is needed)
    - `tools_used: list[str]`
  - `Assistant(config: Config | None = None)` with these methods:
    - **`ask(text: str) -> Reply`**:
      - It keeps the last 12 messages of history.
      - A message matching `^\s*(yes|yeah|yep|do it|ok(ay)?|sure|y)\W*$`, typed while something is
        pending and less than 5 minutes old, counts as `confirm(True)`. `^\s*(no|nope|cancel|n)\W*$`
        counts as `confirm(False)`. When nothing is pending, these are normal messages.
      - Any other message drops the pending action.
    - **`confirm(yes: bool) -> Reply`**:
      - Yes runs the pending tool through `tools.call` and returns its result text. No returns
        "Okay, I won't."
      - Either way, it clears the pending action and records the outcome in the history as a tool
        result.
      - With nothing pending, it returns "There's nothing waiting for a yes."
  - Loop details:
    - It POSTs `<ollama_url>/api/chat`, `{"model", "messages", "tools": schemas(), "stream": false}`,
      with a timeout of 120. A connection refusal is reported within 5 s: the first connect is tried
      with a 5 s timeout.
    - It takes up to 6 tool rounds per `ask`.
    - Each tool call runs through `tools.call`. A `ToolError` or any exception becomes the tool result
      `"Error: <msg>"` and the loop goes on.
    - The first tool call with `confirm=True` is not run. It becomes the pending action: the question
      is `describe(**args)`, the reply text is `"<question> (yes/no)"`, and the loop stops.
    - After 6 rounds it answers "I couldn't finish that; try asking more simply."
    - If Ollama is down: "The AI isn't running (Ollama). Start it with: systemctl start ollama".
    - If the model isn't installed (404 or `model … not found`): `"The model <m> isn't installed: ollama
      pull <m>"`.
  - System prompt (exact copy, a constant `SYSTEM`):
    "You are Nexus, an assistant on the user's Linux PC (CachyOS, KDE, fish shell). Answer briefly. Use
    the tools to act on the PC, check its health, read logs, and search the user's notes. Only use the
    fix_ tools for problems you found. For any problem no tool can fix, explain it and give the exact
    commands for the user to run themselves, in fish shell syntax, in a code block. When you explain an
    error or a crash, quote the 1 to 3 log lines you based it on. Never claim you ran something you
    didn't."
  - Each `ask` and `confirm` calls `log.write({"asked", "tools": [{"name","args","result": first 300
    chars}], "pending", "confirmed", "answer"})`.
  - `python3 -m nexus` has these commands:
    - `ask "<text>"`: prints the reply and asks yes/no on the terminal if something is pending;
    - `chat`: a REPL;
    - `show`: connects to `$XDG_RUNTIME_DIR/nexus.sock` and sends `show\n`. If it can't connect, it
      prints "Nexus isn't running: systemctl --user start nexus" and exits 1;
    - `serve`: starts the popup (Task 7);
    - `version`.

- [ ] **Step 1: Write the failing tests** with an in-process fake Ollama. It replays a queue of scripted
  responses and records each request body.
  - `test_plain_answer`: the fake returns content "Hi" and no tool calls, so `ask("hello").text == "Hi"`;
    the request contains `tools` and `SYSTEM`.
  - `test_tool_round`:
    - the fake first returns a tool call `gpu_status {}`, then content "Your GPU is cool";
    - `fake_run` answers nvidia-smi;
    - the second request contains a `tool` message with "RTX";
    - `reply.tools_used == ["gpu_status"]`.
  - `test_bad_tool_call_goes_back_as_error`:
    - the fake returns a call to `rm_rf {}`, then `open_app` with `arguments` as a JSON string missing
      `name`, then content "Sorry";
    - the final text is "Sorry";
    - the tool messages contain "Error:";
    - nothing ran (`fake_run.calls == []`).
  - `test_confirm_flow`:
    - the fake returns a call to `fix_restart_audio {}`;
    - `ask("audio broke")` gives text "Restart audio (PipeWire)? (yes/no)" with `pending` set, and
      nothing has run yet;
    - `ask("yes")` runs the restart argv and does not call Ollama again (the fake's request count
      doesn't change);
    - a second `ask("yes")` goes to Ollama as a normal message.
  - `test_pending_dropped_and_expired`:
    - pending, then `ask("what's my gpu temp")` drops it, and a later "yes" doesn't run the fix;
    - pending with its time moved back 6 minutes (monkeypatch `assistant.time.monotonic`), then "yes",
      runs nothing;
    - `confirm(True)` with nothing pending gives "There's nothing waiting for a yes."
  - `test_no_means_no`: pending, then "no" gives "Okay, I won't." and nothing runs.
  - `test_ollama_down_and_missing_model`:
    - with the port closed, it returns the Ollama message in under 6 s;
    - a fake 404 `{"error":"model \"qwen3:8b\" not found"}` gives "ollama pull qwen3:8b".
  - `test_round_limit`: the fake always returns a `gpu_status` call, so the reply is "I couldn't finish
    that…" after exactly 7 requests.
  - `test_log_has_no_key`: with `agent_key="agent-key-xyz"` and a `search_notes` round, the log file
    doesn't contain "agent-key-xyz".
  - `test_show_not_running`: `python3 -m nexus show`, run with a temporary `XDG_RUNTIME_DIR`, exits 1
    and prints "isn't running".
- [ ] **Step 2: Run**. Expected: FAIL.
- [ ] **Step 3: Implement** `assistant.py` and `__main__.py`.
- [ ] **Step 4: Run** the full nexus suite. Expected: all pass.
- [ ] **Step 5: Commit** `"Nexus: assistant loop with yes/no, nexus command"`.

### Task 7: Popup, installer, services, docs

**Files:**
- Create:
  - `nexus/nexus/popup.py`
  - `nexus/install.sh`
  - `nexus/systemd/nexus.service`
  - `nexus/systemd/nexus-minecraft.service`
  - `nexus/nexus-show.desktop`
  - `nexus/README.md`
  - `nexus/CLAUDE.md`
  - `nexus/tests/test_popup.py`
  - `nexus/tests/test_install.py`
- Modify: `CLAUDE.md` (root): add one line saying `nexus/` is the PC assistant (see `nexus/CLAUDE.md`).

**Interfaces:**
- Consumes: `Assistant`, `Reply`, `Config`.
- Produces:
  - **`popup.main() -> int`**, a PySide6 app:
    - **Window:** frameless, always on top, centred, 560 px wide. It has a text input, an answer area
      (read-only `QTextBrowser` with Markdown), and Yes/No buttons that show only while a reply has
      `pending`.
    - **Keys:** Enter sends. Esc hides. Ctrl+Y means yes and Ctrl+N means no.
    - **Background thread:** `ask`/`confirm` run in a `QThread` worker, the input is disabled while
      waiting, and the label says "Thinking…".
    - **Socket:** a `QLocalServer` listens on the absolute path `$XDG_RUNTIME_DIR/nexus.sock`, removing a
      stale socket first. The `show` command shows, raises and focuses the window.
    - **Start-up:** it starts hidden.
  - **`systemd/nexus.service`** (user unit):
    - `ExecStart=%h/.local/share/nexus/venv/bin/python -m nexus serve`
    - `WorkingDirectory=%h/.local/share/nexus/repo/nexus`
    - `Restart=on-failure`
    - `After=graphical-session.target`, `PartOf=graphical-session.target`,
      `WantedBy=graphical-session.target`
  - **`systemd/nexus-minecraft.service`** (user unit, templated by the installer):
    - `Type=forking`
    - `WorkingDirectory=<minecraft_dir>`
    - `ExecStart=/usr/bin/tmux new-session -d -s minecraft <minecraft_script>`
    - `ExecStop=/usr/bin/tmux send-keys -t minecraft stop Enter`, then a loop that waits up to 60 s
      for the session to end, then `tmux kill-session`
    - `TimeoutStopSec=90`
  - **`install.sh`** (bash, run with `bash`; idempotent; never echoes the key):
    1. **Packages:** `sudo pacman -S --needed git python python-pyside6 tmux playerctl lm_sensors
       smartmontools pacman-contrib konsole kde-cli-tools`.
    2. **Code:** clone or pull `https://github.com/dragonx123/dbfr` into
       `~/.local/share/nexus/repo`. Create `~/.local/share/nexus/venv` with
       `--system-site-packages`, so it uses the system PySide6.
    3. **Settings:** ask for the brain URL, the agent key (read with `read -rs`), the Ollama model
       (list `ollama list` names), and the Minecraft folder and start script (skip if blank). Write
       `~/.config/nexus/config.toml` with `umask 077`, and keep existing values when re-run (Enter
       keeps).
    4. **Root helper:** install `root/nexus-root` to `/usr/local/lib/nexus/nexus-root`
       (root:root 755). Write `/etc/sudoers.d/nexus` with exactly
       `<user> ALL=(root) NOPASSWD: /usr/local/lib/nexus/nexus-root`, checked with `visudo -cf` before
       moving it into place, mode 440.
    5. **Services:**
       - copy the units to `~/.config/systemd/user/`, filling in the Minecraft unit;
       - run `systemctl --user daemon-reload` and `enable --now nexus`;
       - install `nexus-show.desktop` to `~/.local/share/applications/`;
       - set the shortcut with `kwriteconfig6 --file kglobalshortcutsrc --group
         services --group nexus-show.desktop --key _launch "<shortcut>"`.
    6. **Checks:** run `journalctl -q -n1 --system` and print the wheel tip if it fails. Run
       `ollama list` and print "ollama pull <model>" if the model is missing.
    7. **Finish:** print "Nexus is ready: press <shortcut>" and how to change the shortcut (System
       Settings → Shortcuts → Nexus).
    - It also supports `bash install.sh --uninstall`. This disables the units and removes the sudoers
      file, the helper and the desktop file. It keeps the config and log unless `--purge` is given.
  - **`README.md`:**
    - install, update and uninstall commands for the PC, in fish;
    - what Nexus can do, and the fix list;
    - where the log is and how to turn it off;
    - the Minecraft console: `tmux attach -t minecraft`, then Ctrl+B D to leave.
  - **`nexus/CLAUDE.md`:**
    - tests command;
    - the rules: no free-form commands, a yes only through code, new fixes go in `fixes.py` with
      `confirm=True` and a test, and admin actions only in `nexus-root`.

- [ ] **Step 1: Write the failing tests**:
  - `test_popup.py` (with `pytest.importorskip("PySide6")` and `QT_QPA_PLATFORM=offscreen`):
    - build the window with a stub assistant whose `ask` returns `Reply("Restart audio? (yes/no)",
      "Restart audio?", [])`;
    - after send, the Yes button is visible;
    - clicking Yes calls the stub's `confirm(True)`;
    - after a `show` message on the socket (connect with a stdlib `socket.AF_UNIX`), the window is
      visible.
  - `test_install.py`:
    - `bash -n nexus/install.sh` exits 0;
    - the script contains `visudo -cf`, `read -rs`, `umask 077` and `--needed`;
    - it never contains `echo "$key"`, `echo $key` or `set -x`;
    - `nexus-minecraft.service`'s stop line uses `send-keys -t minecraft stop`;
    - grepping `nexus/` for IPv4 patterns other than `127.0.0.1` finds nothing.
- [ ] **Step 2: Run** `cd nexus && python3 -m pip install --quiet PySide6 && python3 -m pytest -q tests`.
  Expected: FAIL.
- [ ] **Step 3: Implement** the popup, units, desktop file, installer and docs.
- [ ] **Step 4: Run** the full nexus suite, and `cd brain && python3 -m pytest -q tests`. Expected: all
  pass in both.
- [ ] **Step 5: Commit** `"Nexus: popup, installer, user services, docs"`.

## After this plan

Plan 2 (separate): voice and the "Hey Nexus" wake word. It covers hold-to-talk speech to text through the
PC's whisper server, spoken replies through Kokoro, training the openWakeWord "hey nexus" model, and a
listener in the `serve` process that pauses while the user talks. Phase 2 of the spec (Unsloth) comes
after that.
