# 🧠 Brain

A local-first second brain for you **and** your AI. Plain Markdown files in a folder — no server, no account, no lock-in. Sync it to any device, open it in any editor, and plug it into AI apps over MCP.

```
brain/
  inbox/     quick captures, sort later
  notes/     your real notes (make any subfolders you like)
  memory/    short facts the AI should always know about you
  journal/   one file per day, timestamped lines
  private/   (optional) notes no AI can ever see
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

## Named links and briefings

Put links in a note's header to say *how* notes are connected:

```yaml
---
company: "[[acme]]"
people:
  - "[[alice]]"
  - "[[bob]]"
---
```

Each one becomes a named link. Ask Brain Chat "who works at Acme?" and it can look up exactly the notes whose `company` is Acme (the `linked` tool). "Brief me on Acme" gathers the Acme note, everything that names it or links to it, and search hits, newest first, into one cited summary (the `briefing` tool).

Answers cite the exact notes they use and say what the notes don't cover. When the newest note on a subject is more than 60 days old, the answer says so with its date.

## Skills

A skill is a set of written instructions for one kind of task, like Claude's skills. Keep them in `skills/` in your vault, either as `skills/<name>/SKILL.md` (with any extra `.md` files it points to) or as a single `skills/<name>.md`. Give each one a header:

```yaml
---
name: humanizer
description: Rewrite AI-sounding text so it reads like a person wrote it.
---
```

Brain Chat sees the list of skills and loads one when you ask for it by name ("humanize this") or when the task matches. The AI can read skills but never change them. Private skills (`private: true`) stay hidden like private notes.

The brain comes with these starter skills (in `starter-skills/`, the ones from others with their license):

| Skill | What it does | From | License |
|---|---|---|---|
| `help-desk-study` | Explains help desk topics step by step and quizzes you, one question at a time | written for Brain | |
| `humanizer` | Rewrites AI-sounding text so it reads like you wrote it | [blader/humanizer](https://github.com/blader/humanizer) | MIT |
| `discernment-nudge` | After advice, a plan or a draft, adds 2–3 questions that help you check it before acting | [anthropics/skills](https://github.com/anthropics/skills) | Apache 2.0 |
| `systematic-debugging` | Finds the real cause of a problem (a container that won't start, a broken update) before trying fixes | [obra/superpowers](https://github.com/obra/superpowers) | MIT |
| `content-research-writer` | Helps write an article or post: outline, research with citations, feedback section by section | [ComposioHQ/awesome-claude-skills](https://github.com/ComposioHQ/awesome-claude-skills) | Apache 2.0 |
| `bro` | Says the last answer (or any text you paste) again in plain words | [luchasarie/bro-skill](https://github.com/luchasarie/bro-skill) | MIT |
| `summarize` | TL;DR, key points, quotes and "is it worth it?" for a video, article or thread | [SerhiiKorniienko/bullshit-detector](https://github.com/SerhiiKorniienko/bullshit-detector) | MIT |
| `unblock-action` | Turns a stuck to-do into the one concrete thing to do today | [michalparkola/tapestry-skills](https://github.com/michalparkola/tapestry-skills) | MIT |
| `ship-learn-next` | Turns a video, article or tutorial into a plan of small things to actually do | [michalparkola/tapestry-skills](https://github.com/michalparkola/tapestry-skills) | MIT |

Each one is copied into `skills/` once (new ones arrive with updates). A skill you change is never overwritten, and one you delete doesn't come back.

Skills made by [Book-to-skill](https://github.com/virgiliojr94/book-to-skill) work too: copy the folder it makes (the one with `SKILL.md`) into `skills/`. Skills that run scripts only work in Claude Code; the brain uses just their written instructions.

## Connect your AI (MCP)

`brain.py mcp` is an MCP server. The AI gets these tools: `search_brain`, `read_note`, `write_note`, `append_note`, `remember`, `connections`, `linked`, `briefing`, `use_skill`, `list_recent`, `add_task`, `list_tasks`, `build_wiki`, `journal`.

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

**Android app:** there's a Brain app for Android, with Share to Brain for links, text and photos. See [android/README.md](../android/README.md).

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
