# Brain on a UGREEN NAS

The NAS is the hub: it **stores** the brain, **syncs** it to your devices (Syncthing), **understands** it (meaning search with a small Ollama model), and **serves** it to your AI apps over the network.

```
   PC / mini PC ─┐                      ┌── AI apps on any device
   phone ────────┼── Syncthing ──▶  NAS  ◀── http://<nas-ip>:8765/mcp
   tablet ───────┘   (local copies)   /volume1/brain
```

Every device keeps its own copy, so notes still work offline and sync when you're back home.

## 1. Copy the brain to the NAS

1. Make sure **Docker** is installed (UGOS **App Center** → Docker) and opened once.
2. UGOS **Files** → create a shared folder named **`brain`**. It usually ends up at `/volume1/brain`.
3. Copy this whole `brain` folder into it (`brain.py`, `web/`, `nas/`, …), e.g. from your PC over the network share.

## 2. Run the installer

Turn on SSH (UGOS **Control Panel → Terminal → SSH**), then from your PC (PowerShell on Windows, Terminal on Linux):

```bash
ssh youruser@<nas-ip>
sudo sh /volume1/brain/nas/install.sh
```

It will:
- work out your user ids and folders by itself
- create a secure token
- ask a few plain questions: your PC's IP (for Brain Chat), pictures, voice notes, web search, the address you use, and where backups go
- download and start everything (1–2 GB the first time)
- print the address to open, your token, and the command to connect Claude Code

It keeps the AI models and its settings in `/volume1/docker/brain` (or `/volume1/brain-data`), **outside** the synced folder, so your phone never downloads AI models.

Run it again any time. Say **yes** to keep your settings and it only asks about options it hasn't asked before. To change something, type its name at *"Change anything?"* (e.g. `pc` or `web`), or say **no** to go through every question. It always keeps your token.

A few rarely used options aren't asked. Set them with `--set`, which saves the setting and applies it straight away (no text editor needed; the NAS doesn't have one):

```bash
sudo sh /volume1/brain/nas/install.sh --set 'BRAIN_REMINDERS=yes'
```

Use single quotes around `NAME=value`, and repeat `--set` to change several at once. Settings you add this way are kept when you run the installer again. Options:
- `BRAIN_REMINDERS="yes"`: phone reminders and the morning briefing (see below)
- `BRAIN_WOL_MAC="AA:BB:CC:DD:EE:FF"`: the Wake PC button
- `BRAIN_CHAT_LAPTOP_URL="http://<mini-pc-ip>:11434/v1"`: a mini PC (or laptop) as a backup computer (see below)
- `BRAIN_CHAT_NAS_MODEL="qwen3:1.7b"`: a backup AI on the NAS itself (needs about 6 GB of RAM)
- `ANTHROPIC_API_KEY="..."`: Claude in Brain Chat

- `BRAIN_AUTO_UPDATE="0"`: turn automatic updates off (see below)

```bash
sudo sh /volume1/brain/nas/install.sh --update      # download the container versions named in docker-compose.yml
sudo sh /volume1/brain/nas/install.sh --uninstall   # remove the containers (notes are kept)
```

**Automatic updates.** Every day at 04:15 the brain checks GitHub (`BRAIN_UPDATE_REPO`, branch `main`) for a new version.
If there is one, it downloads it, checks that it starts, keeps a copy of the files it replaces in
`.brain/update/previous/`, swaps the new files in and restarts itself. The Obsidian plugin updates with it (Syncthing
brings it to every device; restart Obsidian to load it). If an update changes the container settings, **⚙ Status**
asks you to run the installer once. Update right now: `sudo docker exec brain-server python3 /brain/brain.py update`,
then `sudo docker restart brain-server`. Anyone who can change that GitHub repository can change what runs on your
NAS, so keep it yours (or set `BRAIN_AUTO_UPDATE="0"`).

**Pinned versions.** Every container (Ollama, Syncthing, SearXNG, …) and the Python packages are fixed to one
version and its fingerprint in `docker-compose.yml`, never "latest". So a broken or tampered release can't reach the
NAS by itself: new versions only arrive when that file is changed on purpose. When it is, ⚙ Status asks you to run
`sudo sh /volume1/brain/nas/install.sh --update` once.

## 3. Check it works

Open `http://<nas-ip>:8765`, unlock with your token, and open **⚙ Status** in the side menu. It checks every part and says how to fix anything that's wrong. The AI models download in the background after the first start, so ⚠️ "not downloaded yet" is normal for a few minutes.

The same check from SSH: `sudo docker exec brain-server python3 /brain/brain.py doctor`

<details><summary><b>Without the installer (UGOS Docker app, by hand)</b></summary>

1. SSH in and run `id` to get your user id and group id, e.g. `uid=1000 gid=10`.
2. UGOS **Docker** → **Project** → **Create**, with the project folder **outside** the brain share (e.g. `/volume1/docker/brain`).
3. Paste `docker-compose.yml` and set these environment variables (see `.env.example`): `BRAIN_TOKEN` (a long random string), `PUID`, `PGID`, `BRAIN_PATH` (e.g. `/volume1/brain`), and optionally `BRAIN_CHAT_PC_URL`, `BRAIN_CHAT_NAS_MODEL`, `BRAIN_WOL_MAC`, `BRAIN_WOL_BROADCAST`.
4. Deploy, then open `http://<nas-ip>:8765/health`. You should see `{"ok": true, ...}`.
</details>

## Obsidian

Use Obsidian on all your devices to read and write the brain. Everything is set up automatically: see **[`OBSIDIAN.md`](../OBSIDIAN.md)** for the steps for each device, and the Brain plugin (chat, meaning search, status).

## 4. Sync your devices (Syncthing)

1. Open `http://<nas-ip>:8384`. Set a GUI username and password when it asks.
2. **Add Folder** → path `/brain`, label `brain`.
3. On each device, install Syncthing (Windows: **SyncTrayzor**, macOS: Syncthing app, Android: **Syncthing-Fork**; iPhone: **Möbius Sync**).
4. Add the NAS as a remote device on each one and share the `brain` folder with it.
5. On your phone, open the synced folder in **Obsidian** to read and write notes.

The `.stignore` file keeps each device's search index local, so only your notes travel.

## 5. Connect your AI

**Over the network (uses the NAS server, nothing to install on the device):**

Claude Code:
```bash
claude mcp add --transport http brain http://<nas-ip>:8765/mcp \
  --header "Authorization: Bearer YOUR_TOKEN"
```
Cloud AIs like this only ever see 🌐 normal notes; see **Private notes** below.

Claude Desktop, LM Studio, and other apps that only start local servers can reach it through the `mcp-remote` bridge (needs Node.js):
```json
{
  "mcpServers": {
    "brain": {
      "command": "npx",
      "args": ["-y", "mcp-remote", "http://<nas-ip>:8765/mcp", "--allow-http",
               "--header", "Authorization: Bearer YOUR_TOKEN"]
    }
  }
}
```

**Hermes Agent** (an AI agent you run yourself, e.g. in Docker on another computer):
```sh
docker exec -it hermes hermes mcp add brain --url http://<nas-ip>:8765/mcp
docker restart hermes
```
Answer **yes** when it asks if the server needs authentication and paste your `BRAIN_AGENT_TOKEN` (the installer prints it; `sudo grep AGENT /volume1/docker/brain/.env` shows it again). It works only for MCP, so Hermes can't use it to open the web app. Hermes keeps it in its own `.env`. At the tool list, `select` lets you leave out `write_note` and `append_note` if Hermes should only read. With this token Hermes sees 🌐 normal notes only, which is right if it ever uses a cloud model. Every change it makes can be undone from History.

**Or on the device itself (works offline):** because Syncthing puts a copy on each device, you can also run the brain locally:
```json
{ "mcpServers": { "brain": { "command": "python3", "args": ["/path/to/synced/brain/brain.py", "mcp"] } } }
```

## Web app

Open **`http://<nas-ip>:8765`** in any browser — Windows, Linux, phone — and enter your `BRAIN_TOKEN` once per device. **Another device:** on one that's logged in, open **Status → 📱 Add a device** and scan the QR code with the new one (or type the short code). It works once, for 5 minutes.

- **Browse and edit** notes (Markdown, with `[[links]]`, checklists, tables, code). Ctrl+S saves.
- **Search** by meaning or exact words.
- **Graph** of all your notes and how they connect. Drag to move, scroll or pinch to zoom, click a dot to open it. Dashed lines are automatic links; solid lines are ones you wrote.
- **Quick capture** (⚡ button or Ctrl+K): a note to your inbox, a memory for your AI, or a journal line.
- A **connections** panel on every note: links, backlinks and similar notes.
- If a note changed on another device while you were editing, it tells you and lets you pick which version to keep. Deleted notes go to the `.trash` folder, so nothing is lost by accident.

On your phone, use the browser's **Add to Home Screen** to get an app icon.

## Today page and tasks

The web app opens on **Today**:
- **Due:** tasks due today or overdue, plus the next 7 days, with a box to add one
- **Inbox to sort:** open a note and use **📁 Move…** to file it
- **Journal:** add a line, or ask the AI to plan your day
- **New in the last day**, **On this day** in past years, and a **forgotten note** from the archive

**☑ Tasks** (in the note list) gathers every `- [ ]` checkbox from all your notes, grouped by due date. Checkboxes inside notes can be ticked directly too.

## Importing old notes

**Easiest:** in the web app, open **📥 Import** (side menu), pick a folder (for example an old Obsidian vault) or drop it on the page, check the preview, and press **Import**. Notes, pictures and PDFs come in; `.obsidian` settings and trash are skipped, and nothing is ever overwritten.

From the command line instead: copy the folder to the NAS's `brain` share (e.g. into an `import` folder next to your notes), then:
```bash
docker exec brain-server python3 /brain/brain.py import /brain/import/Takeout
```
See the main README for what's supported (Google Keep, Obsidian, any Markdown or text folder, Apple Notes via export). Delete the `import` folder afterwards.

## Brain Chat

Web app → **Chat**. Ask anything; it searches your notes first, answers word by word, and shows the notes it used as clickable chips. It works on your phones too (iPhone 11 and Android).

```
Phone / any browser ──▶ NAS ──▶ PC with 4070 Super   (when the PC is on: fast and smart)
                             ├─▶ mini PC (optional)   (when the PC is off)
                             └─▶ small model on NAS   (when both are off: slower, always there)
```

- **Auto** uses your own AI from 🔌 Connections when it's on (untick **Let Auto use it** there to skip it), else the PC, else the mini PC, else the NAS. You can pick any one of them, or a single model on it, from the menu.
- On the PC or mini PC it can also *use* your brain: search more, open notes, and save memories when you say "remember that…".
- **🔑 AI with a key:** use an AI company's models: **🔌 Connections → Add an AI**, pick the company (Nvidia, Google Gemini, OpenRouter, Groq, OpenAI, DeepSeek, Mistral or xAI), paste its key and tick the models you want in the chat menu. Brain then asks the first one a tiny question to check the key. These are cloud AIs: what you ask goes to that company, some cost money, and free tiers may use what you send to improve their products. They see only 🌐 normal notes (never 🏠 local or 🔒 private), Auto never picks them, and they can't be marked as your own computer. The key stays on the NAS. A cloud AI has no limits from Brain: it can look things up as often as it likes, and gets whole pages and the whole chat (as much as the model can hold). Only privacy limits stay: never 🏠 local or 🔒 private notes. On a paid service a long search costs more; **Stop** ends it.
- **🔌 Another AI server:** add any OpenAI-style AI server in **🔌 Connections → Your APIs** with an address ending in `/v1` (and its key, if it needs one). Its models then show up in the chat menu with a 🔌. It uses your brain's tools like the PC does, but since Brain can't tell whose computer it is, it only sees 🌐 normal notes (never 🏠 local or 🔒 private), and Auto never picks it. If it runs on your own computer, tick **🏠 This AI runs on my own computer** when you edit it: then it also sees 🏠 local notes, like your PC (🔒 private notes never). A local server like llama.cpp's `llama-server` usually speaks plain `http://`, not `https://`.
- **💾 Save** stores the conversation as a note in `notes/chats/`. Saved chats aren't fed back into new chats.
- Each device keeps its current conversation until you press **+ New chat**.

### Set up the PC (once per OS, since you dual-boot)

**LM Studio:** load your model (e.g. Qwen3 14B) → **Developer** tab → turn on **Start server** and **Serve on Local Network**. It listens on port **1234**.
**Or Ollama:** set `OLLAMA_HOST=0.0.0.0` and it listens on port **11434**.

Then:
1. Give the PC a **fixed IP** in your router (DHCP reservation). Both Windows and Linux use the same network card, so they usually get the same IP.
2. Allow that port through the firewall: on Windows, accept the prompt or add an inbound rule; on Linux, e.g. `sudo ufw allow 1234/tcp`.
3. Put the address in `docker-compose.yml`: `BRAIN_CHAT_PC_URL=http://<pc-ip>:1234/v1` (use `:11434/v1` for Ollama).

The status pills at the top of the chat show 🟢 for whichever is reachable.

**Give the model room to read (Ollama).** Ollama sometimes runs a model with a small memory window (4,096 tokens). Brain
Chat's notes alone can fill that, and the rest is cut off without a warning, which looks like the AI forgetting. While
Brain Chat is answering, run `ollama ps` on the PC: if **CONTEXT** shows 4096, raise it (Linux):
```bash
sudo mkdir -p /etc/systemd/system/ollama.service.d
printf '[Service]\nEnvironment="OLLAMA_CONTEXT_LENGTH=16384"\n' | sudo tee /etc/systemd/system/ollama.service.d/context.conf
sudo systemctl daemon-reload && sudo systemctl restart ollama
```
Then check `ollama ps` again: it should show 16384 and still **100% GPU**. If part of it moved to the CPU (slow), use 12288.

### A mini PC as a backup computer (optional)

When the PC is off, Brain Chat uses the mini PC instead (any always-on small computer works, a laptop too). It answers with tools and web search like the PC, and pictures if its model can see, and the NAS model stays as the last resort. Its models show up in the menu with 💻 **Mini PC**.

For a mini PC with **8 GB of RAM and no graphics card** (e.g. a Lenovo M710q), on Linux:
1. Install Ollama: `curl -fsSL https://ollama.com/install.sh | sh`
2. Let it listen on your network: `sudo systemctl edit ollama`, and under `[Service]` add `Environment="OLLAMA_HOST=0.0.0.0"`, `Environment="OLLAMA_MAX_LOADED_MODELS=1"` and `Environment="OLLAMA_CONTEXT_LENGTH=8192"`. Then `sudo systemctl restart ollama`, and open port 11434 in its firewall if it has one.
3. Pull a model that fits (about 4 GB of RAM while answering): `ollama pull qwen3:4b`, or a newer one that can also read pictures. Check with `ollama show <model>` that its capabilities include `tools` (needed to search your notes; `vision` means it can read pictures too).
4. Give it a **fixed IP** in your router (DHCP reservation), like the PC.
5. On the NAS, check it can reach it: `curl http://<mini-pc-ip>:11434/api/tags` should list your models. Then connect it:
   `sudo sh /volume1/brain/nas/install.sh --set 'BRAIN_CHAT_LAPTOP_URL=http://<mini-pc-ip>:11434/v1'`
   (The setting keeps its old "laptop" name.) **⚙ Status** shows a green **Mini PC chat** line when it works.

On **Windows** instead: install Ollama from ollama.com, add the user environment variable `OLLAMA_HOST` = `0.0.0.0`, restart Ollama, and allow port 11434 in the firewall (PowerShell as administrator: `New-NetFirewallRule -DisplayName "Ollama" -Direction Inbound -Protocol TCP -LocalPort 11434 -Action Allow -Profile Private`). LM Studio works too (port 1234, **Serve on Local Network**).

Without a graphics card it answers at a few words a second, which is fine for notes and quick questions; the PC is faster when it's on. Wake PC doesn't apply to it.

### The NAS fallback

`BRAIN_CHAT_NAS_MODEL=qwen3:1.7b` (about 1.4 GB) downloads automatically. On an Intel N100 expect very roughly 10 words per second; it's good for "what did I write about X" but not deep thinking. With 8 GB+ of RAM free you can try `qwen3:4b`, which is smarter and slower. Leave it empty to turn the fallback off.

### On/off button for an AI on your computer (optional)

Brain Chat shows a **⏻ On/Off** button for an AI server on your own computer when a small switch answers one port above it
(model on `:8181`, switch on `:8182`) with the same API key: `GET /switch` returns `{"on": true}`, and `POST /switch` with
`{"on": false}` turns it off. It works for the PC, and for an AI in 🔌 Connections with **this is my own computer** ticked.
Without a key there's no button.

### Wake PC (optional)

A **⏻** button appears when the PC is off.
- Turn on **Wake-on-LAN** in your PC's BIOS.
- **Windows:** Device Manager → network adapter → Power Management / Advanced → enable **Wake on Magic Packet**, and keep Fast Startup off.
- **Linux:** `sudo ethtool -s <interface> wol g` (make it permanent with your distro's network settings).
- It needs a **wired** (Ethernet) connection; Wi-Fi wake rarely works.
- Set `BRAIN_WOL_MAC` to the PC's MAC address and `BRAIN_WOL_BROADCAST` to your network's broadcast address.
- The PC boots whichever OS is the default in your boot menu, so make that the OS where your AI app starts automatically.
- If the button does nothing: Docker's default networking can block the wake signal on some setups. Add `network_mode: host` to the `brain` service and remove its `ports:` lines.

### On your phones

- **iPhone 11 (Safari):** open `http://<nas-ip>:8765` → Share → **Add to Home Screen**.
- **Android (Chrome):** ⋮ menu → **Add to Home screen**.
- Away from home, use Tailscale (see below).
- For AI with **no internet at all**, install **PocketPal AI** on either phone. On the iPhone 11 (4 GB RAM), stick to small models around 1–2B, like Qwen3 1.7B. That runs on the phone itself and doesn't use your brain.

## Private notes

Every note has one of three levels. Pick it from the menu at the top of a note in the web app, or set it yourself in Obsidian:

| Level | How | Who can see it |
|---|---|---|
| 🌐 Normal | (default) | You and any AI |
| 🏠 Local AI only | `private: local` in the frontmatter | You, Brain Chat, and AI apps using `BRAIN_LOCAL_AI_TOKEN`. Never cloud AIs. |
| 🔒 Private | `private: true`, a `private` tag, or any note in the `private/` folder | Only you. No AI at all. |

```markdown
---
private: true
---
# My diary
```

What the brain guarantees:
- **AI can't find it.** Search, recent notes, connections and Brain Chat skip notes above the AI's level, as if they don't exist.
- **AI can't touch it.** Reading, overwriting or appending to a hidden note fails with "not found", even if the AI guesses the file name. AI can't write into `private/`.
- **No leaks through links.** Automatic links never point from a less private note to a more private one, so a normal note's Related list can't reveal a private note's title. If *you* link a normal note to a private one, the AI sees `[[(private note)]]` in place of the title.
- **You see everything** in the web app and Obsidian, marked 🔒 or 🏠. The graph has a 🔒 switch to hide private notes, e.g. when sharing your screen.

Which AI gets which level:
- **Brain Chat** (your PC / NAS models): local level. If you ever point Brain Chat at a cloud API, set `BRAIN_CHAT_CLOUD=1` and it drops to normal only.
- **MCP with `BRAIN_TOKEN`** (Claude, ChatGPT, anything): normal notes only.
- **MCP with `BRAIN_AGENT_TOKEN`** (Hermes and other always-on agents): normal notes only. This key can't open the web app.
- **MCP with `BRAIN_LOCAL_AI_TOKEN`** (LM Studio on your PC): normal + local. This key can't open the web app.
- **`brain.py mcp` on a device**: normal only, unless you set `BRAIN_MCP_LEVEL=local`.

Good to know:
- Private notes still **sync to all your devices** and sit there as plain files, so anyone who can open your PC or phone can read them. For notes that need real protection, use device encryption (BitLocker on Windows, LUKS on Linux) and a phone passcode.
- Private notes are indexed by Ollama **on your NAS** for your own search. That never leaves your network.
- If you use `brain sync` with GitHub, private notes are pushed too. Keep that repo private, or add `private/` to `.gitignore`.

## Version history and backups

- **History:** the NAS saves a version of every note each time it changes, from any device, Obsidian, the web app or an AI. In the web app, open a note and press **🕘** to see versions, what changed and **Restore**. **🗑** in the side menu lists recently deleted notes to bring back. In Obsidian, use the Brain plugin's commands. History is kept in `.brain-history` on the NAS only (it never syncs to phones): every version for 30 days, then one a day for a year, then one a week.
- **Backups:** every night at 03:30 the NAS writes `brain-<date>.tar.gz` (notes, attachments, Obsidian settings, history, 🎓 study progress, chats and watched pages) to the backup folder you chose in the installer. A USB drive is best, so one broken disk can't take both. It keeps 14 daily and 8 weekly copies. **⚙ Status → 💾 Back up now** makes one immediately. After each one Brain reads it all back to check that your notes can be restored; if not, Today and Status say so.
- **Changed on two devices:** if a note was changed on two devices before they could sync, Syncthing keeps a second copy. Today and Status tell you, and **Compare them** shows the two next to each other so you can keep one or both.
- **Brain folder on an encrypted share:** it locks when the NAS restarts. `brain-server` and `brain-syncthing` then wait and say so in their logs, without syncing or changing anything. Unlock the folder (UGREEN: **Files → Management → Shared folder management → ··· → Mount**, with its key) and both start by themselves within a minute or two.
- **🔌 Connections** hold your API keys, so they're only in the locked off-site copies (`brain-<date>.connections.json.enc`). Without an off-site folder they aren't backed up: keep your keys in your password manager.
- **Restore from a backup:** stop the brain (`sudo docker stop brain-server brain-syncthing`), unpack the archive over the brain folder (`tar -xzf brain-<date>.tar.gz -C /volume1/`), and start them again.
- For a copy outside your home, also point UGOS **Sync & Backup** at the backup folder.

## Share to brain from your phone

Shared links get the page title, an AI summary and tags, plus a **saved copy** of the page's text, so you can still read it if the site changes or disappears (untick "Keep a copy" in ✨ Capture → 🔗 Link to skip it). Text and photos are saved as they are and land in `inbox/`. Links kept with a saved copy go to `sources/pages/`, and video notes to `sources/transcripts/` (see **Sources, wiki and schema** below). In Brain Chat (🌐 on) you can also say "save this page: https://…".

**Video notes:** with TranscriptDock added in 🔌 Connections, a YouTube, TikTok or Instagram Reel link becomes a 🎬 note with a summary, key points, flashcards (in 🎓 Study) and the transcript. It uses the video's captions (1 TranscriptDock credit), and takes a minute or two. In Brain Chat: "make notes from this video: https://…".

**Android, the nicest way:** the web app can be installed and then appears in Android's normal **Share** menu as "Brain". Android only installs web apps over a secure (`https`) address. With **Tailscale** on the NAS, run `sudo tailscale serve --bg 8765` once; that gives the brain an `https://<nas-name>.<tailnet>.ts.net` address. Open that in Chrome, then ⋮ → **Install app**.

**Android without Tailscale:** the free app **HTTP Shortcuts** can add a "Save to Brain" entry to the share menu. Make a shortcut that sends a **POST** to `http://<nas-ip>:8765/api/share` with the header `Authorization: Bearer <your token>` and a JSON body `{"text": "<shared text>"}`, and turn on its "Share" trigger.

**iPhone 11 (Shortcuts app):**
1. New shortcut → **i** → turn on **Show in Share Sheet** (accept URLs and Text).
2. Add **Get Contents of URL**: URL `http://<nas-ip>:8765/api/share`, Method **POST**, Header `Authorization` = `Bearer <your token>`, Request Body **JSON** with the field `text` = *Shortcut Input*.
3. Name it "Save to Brain". It now appears when you share from Safari, YouTube, etc.
4. For photos, make a second one with **Base64 Encode** (Shortcut Input) and a JSON body with `title` and a `file` dictionary of `name` = `photo.jpg` and `data` = the Base64 result.

I couldn't test the Shortcut on a real iPhone; if a step looks different on yours, the important parts are the address, the `Authorization` header and the JSON body.

## Voice notes

If you turned voice notes on in the installer, a small **Whisper** speech-to-text server runs on the NAS (`brain-whisper`), and the first transcription downloads its model (about 0.5 GB). Record in **Obsidian** (Audio recorder, see `OBSIDIAN.md`) or the web app (**⚡ Capture → 🎙 Voice**). On a phone over plain `http`, the web app opens your phone's recorder or file picker instead of recording in the page.

A recording inside a note gets a **Transcript** under it. Others become an inbox note with a summary, and anything you say you need to do becomes a `- [ ]` task.

On a slow NAS, transcribing takes roughly as long as the recording itself or longer. To use your PC's graphics card instead, run a Whisper server there that understands the OpenAI speech-to-text API (for example speaches' GPU image) and set `BRAIN_STT_PC_URL=http://<pc-ip>:8000/v1`. The NAS is then the fallback.

## Choosing the AI, and Claude

At the top of Brain Chat (web app and Obsidian) a menu picks who answers:
- **Auto:** your PC if it's on, else the NAS model (if you have one)
- **🖥 any chat model on your PC:** every Ollama or LM Studio model it has, e.g. `qwen3-14b-abliterated:iq4_xs` or `qwen3-abliterated:8b`
- **☁️ Claude Opus 5.5 / Sonnet 5.5 / Haiku 5.5:** Anthropic's models, if you add an API key

**Claude is a cloud AI**, so the brain treats it that way. It sees only 🌐 normal notes, never 🏠 local-only or 🔒 private ones, and the chat shows a ☁️ notice while it's selected. What you type to it goes to Anthropic. It can search and read your normal notes with the same tools as your PC's model, and look at pictures you attach. If Opus or Sonnet declines a request, it's automatically retried on another Claude model ("refusal fallback").

To set it up: create an API key at console.anthropic.com (usage is billed by Anthropic), then save it on the NAS with `sudo sh /volume1/brain/nas/install.sh --set 'ANTHROPIC_API_KEY=<your key>'`. The settings file can only be read by the NAS's administrator. Change which Claude models are offered with `BRAIN_CLAUDE_MODELS` (a comma-separated list of model IDs).

## Pictures

- **In notes:** in Obsidian, paste or drag a picture into a note; it's saved in `attachments/` and syncs everywhere. In the web app, use **📎** while editing, or paste or drag a picture into the text. Notes show their pictures in both.
- **In Brain Chat:** attach with **📎** (or paste) and ask about it. Photos are shrunk to 1600 px on your device first.
- **PDFs in Brain Chat:** attach up to 5 with **📎** (28 MB each) and ask about them, get quizzed, or have flashcards made. Answers say which page they're from. A long one is sent in the parts that fit your question, and the AI can open other pages itself. The text stays with that chat on the NAS and is deleted with it. Scans without text can't be read: attach photos of the pages. With a ☁️ cloud AI, the PDF's text goes to that company. The first time, the NAS needs internet to fetch its PDF reader.
  - With a **🖥 PC** model selected, pictures go to the **vision model** on your PC (`BRAIN_VISION_MODEL`, asked by the installer). When the PC is off, the mini PC answers with that model if it has it, else with any picture model it has (e.g. `gemma3:4b`). Your 12 GB graphics card can't hold the chat model and a vision model at once, so the first picture answer waits a few seconds while Ollama swaps them.
  - With **☁️ Claude** selected, Claude looks at the picture itself.
- **Shared photos** (from your phone's share menu) get a short description and any text in them written into the note by the vision model, so you can find them by searching.

## Phone reminders and the morning briefing

Turn on **reminders** on the NAS with `sudo sh /volume1/brain/nas/install.sh --set 'BRAIN_REMINDERS=yes'`. It starts a small ntfy server on the NAS (port 8090) and picks a private topic name for you.

On each phone:
1. Install the free **ntfy** app (Play Store / App Store).
2. **＋** → **Use another server** → `http://<NAS Tailscale IP>:8090` (with Tailscale on, this works away from home too).
3. Topic: the one the installer printed (also shown on the web app's **Status** page).
4. Press **🔔 Test reminder** on the Status page.

Give a task a date **and a time** to be reminded: `- [ ] Call the vet 📅 2026-12-05 ⏰ 14:30`, or use the ⏰ box when adding a task, or tell Brain Chat "remind me tomorrow at 2 pm to call the vet". Every morning (08:00 by default, `BRAIN_BRIEFING_TIME`, or `off`) you get a briefing: what's due today, anything overdue, and how many notes wait in your inbox. Tasks from 🔒 private notes only say "a task in a private note".

**🌪️ Severe weather warnings (US):** every 2 minutes the NAS asks the National Weather Service for alerts at your home (set in 🔌 Connections). A tornado warning or tornado emergency is sent at top priority; a tornado watch, severe thunderstorm warning or flash flood warning at high priority. Each is sent once, with an all clear when it ends. While one is on, a red banner shows at the top of the web app (tap it for what to do), and you can ask Brain Chat "any weather warnings?". The Brain Android app gets them too, without ntfy (see `android/README.md`). Turn it off with `BRAIN_WEATHER_ALERTS="off"`. In ntfy, let the brain's topic override Do Not Disturb so a warning at night wakes you. Your phone's own emergency alerts are still the fastest and loudest; keep them on.

## Web search in Brain Chat

Turn on **web search** in the installer. It starts SearXNG on the NAS: a private search engine with no account or tracking. In Brain Chat, press **🌐** to let the AI look things up (news, people, prices, "who is this character?"). It cites the links it used. With 🌐 off, answers come only from your notes. Before searching, the chat's own model turns your message into a short search for its subject, using the chat so far: "give me a step by step guide for it" searches for what "it" is, and the answer still follows your whole request. The search line in the chat shows the words it used. If the model is slow or gives something odd, it searches your words instead. Replies like "1" or "yes" aren't searched. Your notes themselves are never sent anywhere.

With 🌐 on it can also **read whole pages** (📄 in the chat): a search result when the snippet isn't enough, or a link you paste in ("summarise this: https://…"). Pages open in a **real web browser** on the NAS (headless Chromium, the `brain-browser` container), so sites built with JavaScript work, and the AI sees the page's links and can open them to dig further ("find the release date on their site"). It reads text, not pictures.

**Paste a link in your message** and Brain opens that page itself (with 🌐 on or off) and gives the AI its text, instead of searching for your message. A long page is read in parts, and the AI is told when there's more. It remembers the page for your next few questions. With a cloud AI, the page's text goes to that company. For how-to questions with 🌐 on, Brain also opens the two best results, so the steps come from the pages and not only from the search's short previews. Text inside pictures, and pages behind a login, can't be read.

After an update that changes `browser.py`, run the installer once: the real web browser only gets its new version that way.
- The browser starts with web search. It downloads about 1 GB once, and uses up to about 1 GB of RAM only while reading a page (it closes after two idle minutes). It keeps no cookies or logins between pages.
- Don't want it? Run `sudo sh /volume1/brain/nas/install.sh --set 'BRAIN_BROWSER=no'`. Pages are then read without JavaScript.
- It only opens **public** websites. Anything on your home network or Tailscale (the NAS, your router, Vaultwarden, the PC) is blocked, even through redirects and from scripts or frames inside a page.
- Web pages can contain hidden text that tries to give the AI orders. The AI is told to treat page text as information only, but small models don't always listen, so turn 🌐 off for chats about private things.

### Web search on another computer (saves the NAS's memory)

SearXNG and the browser can run on another computer that's always on, like a mini PC, instead of the NAS. That frees
up to about 1.1 GB of the NAS's memory while you use 🌐. Steps for Ubuntu with Docker (`sudo apt install -y docker.io docker-compose-v2`):

1. On that computer, set them up (they use the same pinned versions as the NAS):
   ```bash
   mkdir -p ~/apps/brain-web/searxng ~/apps/brain-web/browser && cd ~/apps/brain-web
   curl -fsSLo docker-compose.yml https://raw.githubusercontent.com/dragonx123/dbfr/main/brain/nas/web-host/docker-compose.yml
   curl -fsSLo browser/browser.py https://raw.githubusercontent.com/dragonx123/dbfr/main/brain/nas/browser.py
   printf 'use_default_settings: true\nserver:\n  secret_key: "%s"\n  limiter: false\n  image_proxy: false\nsearch:\n  safe_search: 0\n  formats:\n    - html\n    - json\n' "$(openssl rand -hex 32)" > searxng/settings.yml
   sudo docker compose up -d
   ```
2. Let only the NAS reach them (they have no password of their own):
   ```bash
   sudo ufw allow from <nas-ip> to any port 8888 proto tcp
   sudo ufw allow from <nas-ip> to any port 3000 proto tcp
   ```
3. On the NAS, check they answer, then point the brain at them. The installer stops the NAS's own copies:
   ```bash
   curl -s 'http://<mini-pc-ip>:8888/search?q=test&format=json' | head -c 100; echo
   sudo sh /volume1/brain/nas/install.sh --set 'BRAIN_WEB_HOST=<mini-pc-ip>'
   ```

To move them back to the NAS: `install.sh --set 'BRAIN_WEB_HOST='`. If that computer is off, 🌐 searches fail until it's back;
your notes and chat keep working.

### The reranker (optional, on the same computer)

Brain Chat finds notes by meaning and keywords. A **reranker** then reads each one together with your question and keeps
only the ones that answer it, best first: fewer off-topic notes in answers, and the right note even when it shares no
word with the question. It's a small model (BAAI/bge-reranker-base, about 1.1 GB of memory) and adds a fraction of a
second per answer. On that computer, in `~/apps/brain-web` (get the newest `docker-compose.yml` with the `curl` line above):
```bash
sudo docker compose --profile rerank up -d
sudo ufw allow from <nas-ip> to any port 8881 proto tcp
```
The first start downloads the model (about 1 GB). Then on the NAS:
```bash
curl -s http://<mini-pc-ip>:8881/rerank -H 'Content-Type: application/json' -d '{"query":"test","texts":["a test"]}'; echo
sudo sh /volume1/brain/nas/install.sh --set 'BRAIN_RERANK_URL=http://<mini-pc-ip>:8881'
```
The first line should print a score. If the reranker is off or unreachable, Brain Chat works as before. Notes it scores
below `BRAIN_RERANK_MIN` (default 0.05, 0 to 1) aren't used.

#### On/off button for the reranker (optional)

The reranker uses about 1.3 GB of memory all the time. With a small switch next to it, Brain Chat shows a
**⏻ Reranker** button, and Brain turns it off by itself after `BRAIN_RERANK_IDLE` minutes unused (default 15, `0` = never).
While it's off, Brain Chat answers without it and new links wait until it's back. On the reranker's computer, in
`~/apps/brain-web` (get the newest `rerank-switch.py` next to `docker-compose.yml`, same `curl` line, `nas/web-host/rerank-switch.py`):
```bash
mkdir -p ~/.config/systemd/user
printf '[Unit]\nDescription=Brain reranker switch\n\n[Service]\nExecStart=/usr/bin/python3 %%h/apps/brain-web/rerank-switch.py\nRestart=on-failure\n\n[Install]\nWantedBy=default.target\n' > ~/.config/systemd/user/rerank-switch.service
systemctl --user daemon-reload && systemctl --user enable --now rerank-switch
sudo loginctl enable-linger "$USER"
sudo ufw allow from <nas-ip> to any port 8883 proto tcp
cat ~/.config/brain/rerank-switch.key
```
Your user must be able to run `docker` without `sudo` (in the `docker` group). The last line shows the key; on the NAS:
```bash
sudo sh /volume1/brain/nas/install.sh --set 'BRAIN_RERANK_SWITCH=http://<mini-pc-ip>:8883/switch'
sudo sh /volume1/brain/nas/install.sh --set 'BRAIN_RERANK_KEY=<the key>'
```

## Work mode (💼)

**💼 Work** in the side menu helps you learn work specs by recall, a few at a time:
- **Add a spec** for each defect or rule (saved in `work/specs/`). Other notes in `work/` can be added with **Use as a spec**.
- **Start a round** takes up to 4 specs, the ones you missed first. For each: read it (2 minutes), it's covered, you write what you
  remember, then you see both side by side with the numbers you left out in red. You decide if you got it. Then a 5-minute break.
- **Compare two** shows look-alike specs next to each other, with the numbers that differ in red.
- **Ask** opens Brain Chat in work mode: it answers from your work notes only and says so when they don't cover it.

Rounds and Compare don't use AI, so the numbers are exactly what your notes say. Notes in `work/` never go to a cloud AI, and work
mode has no web search. Your progress is in `.brain/study.json` and in the backups.

## Alert when Brain is down (optional)

A NAS that's off, or a folder that locked itself after a restart, can't tell you. `brain-watch.py` runs on another computer
that's always on (the mini PC), asks Brain every 2 minutes if it's there, and sends your phone an alert after 3 misses, a
reminder once a day, and a message when it's back. On that computer (Linux, no `sudo` needed for the first part):
```bash
mkdir -p ~/apps/brain-watch ~/.config/brain ~/.config/systemd/user
curl -fsSL https://raw.githubusercontent.com/dragonx123/dbfr/main/brain/nas/web-host/brain-watch.py -o ~/apps/brain-watch/brain-watch.py
(umask 077; printf 'BRAIN_WATCH_URL=http://<nas-ip>:8765\nBRAIN_WATCH_NTFY=https://ntfy.sh/brain-%s\n' "$(head -c 12 /dev/urandom | od -An -tx1 | tr -d ' \n')" > ~/.config/brain/watch.env)
grep NTFY ~/.config/brain/watch.env
```
In the **ntfy** app on your phone, add that topic (the part after `ntfy.sh/`) on the server `ntfy.sh`. Then test it and leave it on:
```bash
python3 ~/apps/brain-watch/brain-watch.py --test
printf '[Unit]\nDescription=Alert when Brain is down\n\n[Service]\nExecStart=/usr/bin/python3 %%h/apps/brain-watch/brain-watch.py\nRestart=always\nRestartSec=60\n\n[Install]\nWantedBy=default.target\n' > ~/.config/systemd/user/brain-watch.service
systemctl --user daemon-reload && systemctl --user enable --now brain-watch
sudo loginctl enable-linger "$USER"
```
It uses the public `ntfy.sh` on purpose: the ntfy on the NAS goes down with the NAS. The messages only say that Brain is
down and how to unlock it, never an address or anything from your notes, and the topic's long random name keeps it to yourself.

## Read answers aloud (🔊)

With a Kokoro voice server on another computer (the same one Byte uses works), each Brain Chat answer gets a 🔊 button.
It reads the answer a few sentences at a time, so it starts quickly; tap ⏹ Stop to stop it. Code blocks and links are skipped.
On the NAS:
```bash
curl -s http://<kokoro-ip>:8880/v1/audio/voices | head -c 100; echo
sudo sh /volume1/brain/nas/install.sh --set 'BRAIN_TTS_URL=http://<kokoro-ip>:8880/v1'
```
Pick the voice with `--set 'BRAIN_TTS_VOICE=af_heart'` (any Kokoro voice or mix, like `af_bella+af_sky`) and the speed with
`--set 'BRAIN_TTS_SPEED=1.1'`. Kokoro runs on your own computer, so nothing you read out leaves home.

## 🎙 Live mode: talk to Brain Chat

Tap 🎙 next to the chat box and just talk. When you stop (about a second of quiet), your words are written down by your
own Whisper server, sent to Brain Chat, and the answer is read aloud (with **Read answers aloud** set up), then it
listens again. Tap the circle to finish talking early or to interrupt the answer; **End live mode** stops it. It ends by
itself after 2 minutes of silence. Recordings aren't kept.

- **Needs https:** browsers only allow the microphone on an https address, so open the brain's Tailscale https address
  (not `http://<nas-ip>:8765`). 🎙 shows up once a speech-to-text server is set.
- **Speech to text on another computer** (a NAS without voice notes, or to keep it fast). In `~/apps/brain-web` on that
  computer (get the newest `docker-compose.yml` with the `curl` line in "Web search on another computer"):
  ```bash
  mkdir -p whisper    # make it yourself first: a folder Docker makes is owned by root, and Whisper can't save models in it
  sudo docker compose --profile voice up -d
  sudo ufw allow from <nas-ip> to any port 8882 proto tcp
  ```
  Then on the NAS (the small English model is quick on a CPU; the first request downloads it):
  ```bash
  sudo sh /volume1/brain/nas/install.sh --set 'BRAIN_STT_PC_URL=http://<mini-pc-ip>:8882/v1' --set 'BRAIN_STT_MODEL=Systran/faster-whisper-base.en'
  ```
  Voice notes use the same server.

## Live data and your own APIs (🔌 Connections)

Brain Chat can look things up while it answers. Open **🔌 Connections** in the side menu:

- **Built in, no key needed:** 🌦 weather and 7-day forecasts (Open-Meteo), 💱 exchange rates (European Central Bank), ₿ crypto prices (CoinGecko). Set your **home town** for "what's the weather?", and it's added to your morning briefing too.
- **Your APIs:** add any service with a key (presets for Home Assistant, NewsAPI, OpenWeatherMap, ContextFetch web search, CrawlBrûlée page reading and TranscriptDock video transcripts, or any JSON API). Describe what it's for, e.g. "Football scores: GET /matches?date=YYYY-MM-DD", and the AI uses it when it fits. **Test** checks it works.

Your keys stay on the NAS (`.brain/connections.json`, readable only by the brain): they're never shown again, never synced, and never given to the AI, which can only read (GET) from the address you entered. It can send data (POST) only to the paths you list under "How the key is sent" (the ContextFetch, CrawlBrûlée and TranscriptDock presets fill these in; their billing is never allowed). The AI only sends what it looks up (a city, "USD to EUR"), never your notes. Your home town is used on the NAS and isn't told to cloud AIs like Claude. Turn it all off with the switch at the top.

## Watched pages

The NAS can keep an eye on web pages for you (🔌 Connections → **👁 Watched pages**, or ask Brain Chat with 🌐 on: "watch this page and tell me when it's under £200"):
- **Price drops** below what you want to pay. If the page shows several prices, add the words just before the right one (like "Our price").
- **Words appear**, like "In stock" or "Episode 12".
- **Anything changes**: new lines on the page.

It checks every 3 hours to once a week (your choice) and tells you with a task due today on the Today page (and on your phone if reminders are on). **Check now** looks straight away. Only public websites can be watched, never anything on your home network.

Some sites show a "verify you are human" check (often Cloudflare's) instead of the page. The brain doesn't try to get past it: the watch says **This site blocks automatic visits**, and the check never counts as a change. Use the site's own email alerts or its RSS feed for those.

## Arduino projects

**New note → 🔌 Arduino project** makes a note in `projects/arduino/` with sections for the goal, parts (linked to your kit note), a wiring table, the code, steps (as tasks), what went wrong and how you fixed it, and flashcards. In Obsidian it's the **Arduino project** template.

## Keeping the web app safe

- Everything needs your token. After 10 wrong tokens from one place in 15 minutes, that place is locked out for 15 minutes, and **⚙ Status** shows a "Wrong logins" warning (with where they came from) for a day.
- **🌙 Night shift** (in **⚙ Status**, off until you turn it on): for a shift that ends the next morning. Today, tasks, the journal and study cards stay on the same day until the shift ends, a task at 02:00 belongs to the evening before, and the brief is written at the time you pick. Each brief stays until the next one. Tap the nights you work this week and next week, and the two weeks repeat; a night off is a normal day, with the brief in the morning.
- **🧹 Clean up** (in **⚙ Status**): lists empty notes, exact copies, and notes not changed for 6 months that no other note links to. You tick what to delete; it goes to **Recently deleted**, where you can restore it. No AI is used. Journal, chats, skills, pinned notes, flashcards, AI memories (except exact copies) and notes with open tasks aren't suggested.
- **🏠 No login at home or on Tailscale** (off until you turn it on in **⚙ Status**, on a device that's logged in): devices on your home network or your Tailscale open Brain without a token. Anything that comes from the internet, or through Tailscale Funnel, still needs it. Know what it means: everyone on your Wi-Fi can read all your notes, private ones too, and so can programs on your computers. AI apps always need their own key, and a device that an agent (`BRAIN_AGENT_TOKEN`) connects from keeps needing the token. The brain remembers the address the agent used, so if that computer also has a Tailscale address, have the agent use the same way in every time. If it's on and a device is still asked, its real address doesn't reach Brain (some Docker and Tailscale setups hide it).
- Token leaked, or an old phone lost? Run the installer and type `token` at **Change anything?**: you get a new token and the old one stops working.
- The page only runs its own code (a strict Content Security Policy), so text in a note or a web page can never run as a script. Other sites can't show the brain inside theirs, links you open don't learn its address, and notes are never kept in the browser's cache.
- Reach it from outside only through Tailscale. Never `tailscale funnel` it or forward its port on the router.

## Your chats

Every Brain Chat is kept on the NAS after each answer, so you can reopen it on any device: **🕘 Chats** in the web app, or **Chats** / "Brain: Open a past chat" in Obsidian. Search them with the box at the top. Your own AIs can also look through them ("what did we decide about the NAS last week?"); Claude only sees chats that were entirely with Claude. **🗑** deletes a chat for good, though older backups can still hold it for about 10 weeks. Chats are not notes: they don't sync, and note search leaves them out. Use **Save to brain** to keep one as a note.

## Look, and home-screen shortcuts

The moving form on **Today** is drawn from your notes: each bright point is one of your newest notes, coloured by folder, and the lights between them
follow your links. It can be a reactor core, a black hole (newest notes closest in), a helix (your notes in order of time), a neon city (each note on a
roof), a hypercube or a brain. Tap its name to turn it into the next one, or pick one in **Appearance**; "Surprise me" changes it each time. Drag to
turn it, tap a point to see its title and tap again to open it. It stops when it's off screen, and stands still if you turn animations off in Appearance.

**🎨 Appearance** (side menu) picks the theme (match your device, light, dark, or AMOLED black) and the accent colour, per device. **Animations** are on unless you pick **Off**, or **Match device** to keep still when your device is set to less motion.

On Android, after **Add to Home screen**, long-press the Brain icon for shortcuts: **Quick capture**, **New task**, **Brain Chat** and **Journal**. Drag one onto your home screen to get a one-tap button.

## Study: flashcards and quizzes

Web app → **🎓 Study** (also the 🎓 button on any note, or `?go=study` as a home-screen link).

- **Flashcards live in your notes**, so they sync everywhere and you can edit them in Obsidian. Write them anywhere in a note:
  ```
  What is the capital of Japan? :: Tokyo

  A longer question,
  over several lines
  ?
  And its answer
  ```
  This is the same format as Obsidian's **Spaced Repetition** community plugin, so you can also review in Obsidian if you install it.
- **✨ Make flashcards:** your own AI (PC, mini PC or NAS, never Claude) reads a note, or your notes on a topic, and writes cards. You check and edit them, then they're added under a `## Flashcards` heading in that note.
- **▶ Start studying:** cards come back just before you'd forget them (spaced repetition). The screen goes into focus mode: just the card and the buttons (Esc or ✕ to leave). Tap the card (or space) to flip it, then press **Again / Hard / Good / Easy**: each button shows when you'll see the card again ("now", "3d", "2mo"). On a phone you can swipe the card instead: right for Good, left for Again. Keys on a PC: 1–4 to grade, Z to undo, R to read aloud. Up to 20 new cards a session. **All cards** goes through a whole deck, due or not.
- **↩ Undo** takes back your last grade if you tapped the wrong one.
- **🔊 Read aloud:** reads the card out. Japanese (and other text in another language) uses your phone's or PC's own voice for that language; English uses your Kokoro voice if you set one up.
- **❓ Quiz me:** multiple-choice questions written from a note or a topic. At the end, one tap turns the ones you missed into flashcards.
- **🎓 Teach mode in Brain Chat:** tap the mode button next to the message box and pick **🎓 Teach me** (in Obsidian: tap **🎓**), then say what you want to learn. The AI acts as a tutor. It asks what you already know, makes a short plan, then teaches one step at a time with an example and a question, and adapts when you get something wrong. At the end it saves flashcards into a new note in `notes/study`, ready in 🎓 Study. It uses your notes when they help, and the web too if 🌐 is on. Saving flashcards needs the PC, mini PC or Claude; the small NAS model can teach but can't save them.
- **🎧 Help desk practice in Brain Chat:** pick it with the mode button. The AI plays someone with a computer problem (34 tickets: easy, medium, hard). Ask questions and fix it; say "hint" or "I give up" when you're stuck. Afterwards you hear what you did well, what you missed and a good order to check things.
- **👥 Team of agents in Brain Chat:** for bigger questions, tap the mode button next to the message box and pick **Team of agents** (web app). A lead splits your question into 2 or 3 jobs, an agent does each one, a writer writes one answer and a checker compares it with what they found. You see each one work; tap one to read what it found. They take turns on the AI you picked, so it takes several times longer than a normal answer (with Claude it also costs several times more). They follow the same rules as Brain Chat for private and work notes, and they can only look things up, never save or change anything. Small questions get a normal answer.
- Your progress is kept on the NAS (`.brain/study.json`). It only has numbers, never the card text. The morning briefing tells you how many cards are due.

## Weekly digest

Every Sunday at 18:00 a note appears in `journal/` (`<year>-W<week>-digest.md`): what you worked on, open loops, notes that seem related but aren't linked, and a suggested focus. It's written by your PC's AI if it's on, otherwise the NAS model, otherwise a short version without AI. 🔒 private notes are never included. Change the day and time with `BRAIN_DIGEST_DAY` / `BRAIN_DIGEST_TIME`.

## Meaning search

The `ollama` service runs **nomic-embed-text**, a small embedding model (~300 MB, CPU only). On first start the brain server downloads it, then indexes every note in the background and re-checks for changes every 30 seconds, including notes synced in from your other devices.

- Searches combine **meaning** and **keywords**: "money stuff" finds your budget note, and exact words like a model number still match.
- Watch progress: Docker → `brain-server` → Logs. Look for `meaning search ready` and `embedded N/N notes`.
- First-time indexing on an N100 takes very roughly a few minutes per thousand notes. After that, only changed notes are re-done.
- If Ollama is stopped, search quietly falls back to keywords.
- RAM: about 0.5 GB while in use; the model unloads after 30 idle minutes.
- **A better model:** `sudo sh /volume1/brain/nas/install.sh --set 'BRAIN_EMBED_MODEL=qwen3-embedding:0.6b'` finds the
  right notes more often (about 640 MB, and indexing is a few times slower). `bge-m3` is the other good choice, and it's
  multilingual. The brain downloads it and re-reads every note in the background (search is weaker until it's done;
  Status shows the progress). Then it adjusts its "is this related?" cut-offs for the new model, by measuring how alike
  unrelated notes look to each model, and redoes every note's **Related** links once. Back: `--set 'BRAIN_EMBED_MODEL=nomic-embed-text'`.

## Sources, wiki and schema (three layers)

The sidebar's **Library** groups your knowledge into three layers:

1. **Sources** (`sources/`): the raw material. Saved pages, video transcripts, documents you drop in. The AI reads these but can never change them, so the original is always there.
2. **Wiki** (`wiki/`): pages the AI writes and keeps up to date from your sources, one per subject: **Things & people** (`wiki/things`), **Ideas** (`wiki/ideas`), **Patterns & how-tos** (`wiki/patterns`) and **Summaries** (`wiki/summaries`). Each page ends with a **Sources** list linking back to where its facts came from. A new source updates the existing page instead of making a duplicate, and the old version stays in 🕘 History.
3. **Schema** (`schema/`): the rules the AI follows when it writes the wiki: *Page types*, *Linking rules*, *Quality checklist* and *AI instructions*. They're made once with sensible defaults; edit them like any note.

New sources are turned into wiki pages by themselves (with your local AI) once they've been summarised. On any source note, **Build wiki** does it on demand, and in Brain Chat you can say "build the wiki from my Canon manual note". Set `BRAIN_AUTO_WIKI="0"` to only do it when you ask.

Privacy carries over: 🔒 private sources are never turned into wiki pages, and a wiki page that takes facts from a 🏠 local-only source becomes local-only too, so cloud AI never sees it.

## Automatic links (graph view)

Once meaning search is running, the NAS adds a **Related** section to the end of each note, linking it to its most similar notes:

```markdown
<!-- brain:related (added automatically; edits here are replaced) -->
## Related
- [[notes/2026-12-01-pc-build|PC build]]
- [[notes/2026-12-01-lm-studio-setup|LM Studio setup]]
<!-- /brain:related -->
```

Open the vault in Obsidian → **Graph view** and you'll see clusters form around your topics on their own. Your own `[[links]]` show up too.

- Only the section between the markers is touched; your writing never is.
- Links update by themselves as notes are added, changed or deleted, in both directions.
- A note edited in the last 2 minutes is skipped and done on a later pass, so it won't fight with you while you type.
- Don't want links on a note? Add `autolink: false` to its frontmatter.
- Two notes only link when they share a real topic (a tag, a title word, a heading or a sub-folder that's rare in your vault), or are almost the same in meaning (`BRAIN_LINK_SURE`, 0.82). Hover a note under **Related** in the web app to see what they share.
- Short notes (under 30 words, `BRAIN_LINK_SHORT`) need at least one word in common: on a few words the search model guesses, so "Herbs for mental clarity" and "Hermes fixes" won't link just because they look alike to it.
- Generated notes (weekly digests and the like) never get or give automatic links.
- **Wrong link?** Press **✕** next to it under **Related (automatic)** in the web app. The two notes lose the link and are never linked automatically again.
- **With a reranker** (`BRAIN_RERANK_URL`, see "The reranker"), every new link is double-checked by it (`BRAIN_LINK_RERANK_MIN`, 0.05). While the reranker is away (for example, stopped while Minecraft runs), notes keep the links they have, and new ones are made once it's back.
- Too many weak links? Raise `BRAIN_LINK_MIN` (e.g. `0.7`). Too few? Lower it (e.g. `0.55`). Then run `python3 brain.py link --all` once inside the container, or just wait for new notes.
- Undo everything: `docker exec brain-server python3 /brain/brain.py link --remove`, and set `BRAIN_AUTOLINK=0`.
- **Only the NAS should add links.** Don't run `brain link` on your PCs, or two devices may write the same notes at once.

Your AI gets a `connections` tool too: for any note it can see what it links to, what links back to it, and what's similar.

## Away from home

Don't open port 8765 to the internet. Install **Tailscale** on the NAS (Docker or the UGOS app center) and on your devices, then use the NAS's Tailscale address in place of `<nas-ip>`. Syncthing also works through Tailscale.

## Backups

Your brain is your data, so back it up:
- UGOS **Snapshots** on the `brain` folder (protects against bad edits and deletes).
- Syncthing → folder → **File Versioning** → "Staggered" keeps old versions of changed files.
- Optional: UGOS **Sync & Backup** to a USB drive or cloud.

**Off-site copy (recommended):** run the installer and type `offsite` at **Change anything?**. Give it a second USB drive, or a folder such as `/volume1/docker/brain/offsite` that UGOS **Sync & Backup** uploads to Google Drive or OneDrive. After every nightly backup the brain puts a **locked** copy there (AES-256 encrypted, `brain-….tar.gz.enc`; the last 7 days and 4 weeks are kept), so the cloud company can't read your notes.
- The installer makes a **backup password** and shows it once. Save it in Vaultwarden straight away: without it nobody, you included, can open the copies.
- ⚙ Status shows an "Off-site backup" line, and **Back up now** makes a locked copy too.
- To open one on the PC (fish): `brain decrypt ~/Downloads/brain-2026-12-04-0330.tar.gz.enc`, type the password, then `tar -xzf ~/Downloads/brain-2026-12-04-0330.tar.gz`. It needs `python-cryptography` (`sudo pacman -S python-cryptography`).
