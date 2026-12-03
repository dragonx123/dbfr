# 🧠 Brain

A local-first second brain for you **and** your AI. Plain Markdown files in a folder — no server, no account, no lock-in. Sync it to any device, open it in any editor, and plug it into AI apps over MCP.

```
brain/
  inbox/     quick captures, sort later
  notes/     your real notes (make any subfolders you like)
  memory/    short facts the AI should always know about you
  journal/   one file per day, timestamped lines
  private/   (optional) notes no AI can ever see
  skills/    (optional) your own Brain Chat tools, one .py file each
  brain.py   the tool (Python 3.9+, zero dependencies)
  web/       the web app served by `brain.py serve`
  obsidian/  the Brain plugin for Obsidian (copied into .obsidian/plugins automatically)
  Today.md   your day at a glance, rewritten by the brain (for Obsidian)
```

**Installing?** Follow [`INSTALL.md`](INSTALL.md) step by step (PC, NAS, then your devices).

**Use it in Obsidian:** see [`OBSIDIAN.md`](OBSIDIAN.md). The folder is set up for Obsidian automatically, with a Brain plugin for chat and meaning search.

## Quick start

```bash
cd brain
python3 brain.py init
python3 brain.py add "Idea: solar-powered bird feeder" --tags ideas
python3 brain.py remember "I prefer short answers with code examples"
python3 brain.py journal "Set up my brain today"
python3 brain.py search bird              # keyword + meaning search (if Ollama is set up)
python3 brain.py recent
python3 brain.py doctor                   # check that everything works
python3 brain.py history notes/x.md       # saved versions of a note (restore with --restore ID)
python3 brain.py history --deleted        # deleted notes you can bring back
python3 brain.py backup --to /mnt/usb     # make a backup archive now
python3 brain.py digest                   # write this week's digest now
python3 brain.py ask "what's on my plate this week?"   # one-off Brain Chat from the command line
```

Tip: add an alias, e.g. `alias brain="python3 ~/brain/brain.py"`. To keep the vault somewhere else, set `BRAIN_DIR=~/path/to/vault`.

## Meaning search

Point the brain at any Ollama server and search works by meaning too, not just keywords:
```bash
export BRAIN_OLLAMA=http://localhost:11434   # or your NAS / PC
python3 brain.py embed                       # index notes (only changed ones after the first run)
python3 brain.py search money stuff          # finds your "budget" note
python3 brain.py search budget -m keyword    # modes: auto (default), meaning, keyword
```
Notes can also link themselves: `brain link` adds a **Related** section to each note pointing at its most similar notes, which fills Obsidian's graph view. `brain links <note>` shows a note's links, backlinks and similar notes. The NAS setup does all of this automatically; see `nas/README.md`.

## Web app

`python3 brain.py serve` also serves a web app: a **Today** page (due tasks, inbox to sort, what's new, on this day), tasks, notes, search, graph and **Brain Chat** (talk to a local AI that reads your notes; see `nas/README.md`) at `http://localhost:8765` (or your NAS address): browse, edit, search, quick capture and an interactive graph of your notes, from any browser. Keep the `web/` folder next to `brain.py`.

## Tasks

Any checkbox line in any note is a task: `- [ ] Call the vet 📅 2026-12-05` (`due:2026-12-05` works too). Tick them off in the web app, on the Today page, or in Obsidian.

```bash
python3 brain.py task "Renew NAS backup drive" --due 2026-12-20   # goes to inbox/tasks.md
python3 brain.py tasks                                            # open tasks, soonest first
```

AI apps get `add_task` and `list_tasks` tools, so "remind me to…" in Brain Chat just works.

## Import your old notes

In the web app: **📥 Import** → pick a folder or drop it on the page → check the preview → **Import**. Or from the command line:

```bash
python3 brain.py import ~/Downloads/Takeout          # Google Keep (from takeout.google.com) → notes/keep/
python3 brain.py import ~/Documents/OldVault         # any folder of .md/.txt notes → notes/imported/OldVault/
python3 brain.py import ~/Notes --into notes/work    # choose where it goes
```

- **Google Keep**: checklists become tasks, labels become tags, and dates are kept. Trashed notes are skipped.
- **Obsidian / other Markdown**: subfolders and dates are kept, and `.obsidian` settings are skipped.
- **Apple Notes**: export to Markdown first (e.g. with the free "Exporter" app on a Mac), then import that folder.

## Private notes

Mark a note `private: true` (no AI can see it) or `private: local` (only AI on your own hardware), or keep it in the `private/` folder. `brain add --private` / `--local` does it from the command line, and the web app has a menu on every note. See `nas/README.md` for exactly what's enforced.

## Agents: different lenses on Brain Chat

Pick an agent to change how Brain Chat answers, in the web app's agent picker (next to the AI picker) or with `--agent` on the command line:

| Agent | What it does |
|---|---|
| `simple` (default) | A plain assistant over your notes. |
| `research` | Searches the web and reads pages before answering, checks more than one source, and lists them. Turns 🌐 on even if you left it off. |
| `monitor` | Short status-report answers (what's due, what's new) using only read-only tools — no `remember`, no web. |

```bash
python3 brain.py agents                                  # list them
python3 brain.py ask --agent research "best espresso machine under $500 in 2026?"
python3 brain.py ask --agent monitor "what needs my attention today?"
```

## Skills: add your own Brain Chat tools

A skill is one `.py` file in `skills/` (next to `brain.py`, created the first time you need it) that gives the AI a new tool — no edits to `brain.py`, and no restart needed; files are reloaded whenever they change:

```bash
python3 brain.py skill new lookup_word   # writes skills/lookup_word.py from a template
python3 brain.py skills                  # list what's loaded, and any that failed to load
```

A skill file looks like this:

```python
SKILL = {
    "name": "lookup_word",
    "description": "Look up a word's definition.",
    "inputSchema": {"type": "object", "properties": {"word": {"type": "string"}}, "required": ["word"]},
}


def run(word: str) -> str:
    return f"TODO: look up {word!r} and return a short definition"
```

Edit `run()` to call whatever API or logic you like (it runs with full Python, so be as careful with it as with any code you run yourself); it can raise on error, and Brain Chat sees the message. Skills show up in Brain Chat (subject to the agent you picked), in `brain skills`, in `brain doctor`, and over MCP for other AI apps.

## Presets: ready-made setups

`brain preset list` shows named combinations of an agent plus what to configure, so you don't have to design the setup yourself:

```bash
python3 brain.py preset list                 # chat-simple, deep-research, monitor, morning-digest, weekly-digest
python3 brain.py preset run morning-digest    # preview what it would send, right now
```

The scheduled ones (`morning-digest`, `weekly-digest`) already run on their own inside `brain serve` once their env vars are set (`BRAIN_BRIEFING_TIME`, `BRAIN_DIGEST_DAY`/`BRAIN_DIGEST_TIME`) — see `nas/README.md`. The others are just a quick way to get the right `--agent` for what you're doing.

## Connect your AI (MCP)

`brain.py mcp` is an MCP server. The AI gets these tools: `search_brain`, `read_note`, `write_note`, `append_note`, `remember`, `list_recent`, `journal`, plus any [skills](#skills-add-your-own-brain-chat-tools) you've added.

**Claude Code**
```bash
claude mcp add brain -- python3 /full/path/to/brain/brain.py mcp
```

**Claude Desktop / LM Studio / other MCP apps** — add to the app's MCP config (`claude_desktop_config.json`, `mcp.json`, …):
```json
{
  "mcpServers": {
    "brain": { "command": "python3", "args": ["/full/path/to/brain/brain.py", "mcp"] }
  }
}
```
(On Windows use `"python"` and a path like `C:\\Users\\you\\brain\\brain.py`.)

Fully-local option: LM Studio or any MCP-capable client running a local model (via Ollama, llama.cpp, etc.) can use the same config, so nothing ever leaves your machine.

## Sync across devices

**Have a NAS?** Copy this folder to it and run `sudo sh nas/install.sh` over SSH. See [`nas/README.md`](nas/README.md) (written for UGREEN NAS).

Pick one — the brain is just a folder, so they all work:

| Method | Good for | Setup |
|---|---|---|
| **Git** (built in) | PCs/laptops, full history | Make a **private** repo, then `git init && git remote add origin <url>` in the vault; run `brain sync` whenever (or on a timer). |
| **Syncthing** | Fully local, no cloud, phone ↔ PC | Share the folder between devices in Syncthing. |
| **iCloud / Dropbox / OneDrive** | Easiest | Put the vault inside the synced folder and set `BRAIN_DIR`. |

On your phone, open the folder with **Obsidian** (or any Markdown app) to read and write notes; the search index rebuilds automatically on each device.

`brain sync` commits, pulls (rebase), and pushes. If two devices edit the same line it stops and leaves everything intact instead of guessing. Memories and notes are one-file-each to keep conflicts rare.

Auto-sync every 15 min (Linux/macOS cron):
```
*/15 * * * * python3 /full/path/to/brain/brain.py sync >/dev/null 2>&1
```

## Privacy

- Everything is plain text on your disk. The search index (`.brain/`) is local and git-ignored.
- The MCP server can only read/write inside the vault folder.
- If you use git, keep the repo **private** — it's your brain.

## Tests

```bash
cd brain && python3 -m unittest discover -s tests -v
```

The tests use a fake AI server, so nothing else is needed. They cover the privacy rules, automatic links, tasks, import, the web API and Brain Chat. Run them after changing `brain.py`.
