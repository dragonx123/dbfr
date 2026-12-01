# Brain on a UGREEN NAS

The NAS is the hub: it **stores** the brain, **syncs** it to your devices (Syncthing), **understands** it (meaning search with a small Ollama model), and **serves** it to your AI apps over the network.

```
   PC / laptop ──┐                      ┌── AI apps on any device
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
- ask three plain questions: your PC's IP (for Brain Chat), the NAS backup AI, and Wake PC (optional)
- download and start everything (1–2 GB the first time)
- print the address to open, your token, and the command to connect Claude Code

It keeps the AI models and its settings in `/volume1/docker/brain` (or `/volume1/brain-data`), **outside** the synced folder, so your phone never downloads AI models.

Run it again any time to change answers. It remembers everything else, including your token.

```bash
sudo sh /volume1/brain/nas/install.sh --update      # get newer versions
sudo sh /volume1/brain/nas/install.sh --uninstall   # remove the containers (notes are kept)
```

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

**Or on the device itself (works offline):** because Syncthing puts a copy on each device, you can also run the brain locally:
```json
{ "mcpServers": { "brain": { "command": "python3", "args": ["/path/to/synced/brain/brain.py", "mcp"] } } }
```

## Web app

Open **`http://<nas-ip>:8765`** in any browser — Windows, Linux, phone — and enter your `BRAIN_TOKEN` once per device.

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

Copy the folder to the NAS's `brain` share (e.g. into an `import` folder next to your notes), then:
```bash
docker exec brain-server python3 /brain/brain.py import /brain/import/Takeout
```
See the main README for what's supported (Google Keep, Obsidian, any Markdown or text folder, Apple Notes via export). Delete the `import` folder afterwards.

## Brain Chat

Web app → **Chat**. Ask anything; it searches your notes first, answers word by word, and shows the notes it used as clickable chips. It works on your phones too (iPhone 11 and Android).

```
Phone / any browser ──▶ NAS ──▶ PC with 4070 Super   (when the PC is on: fast and smart)
                             └─▶ small model on NAS   (when it's off: slower, always there)
```

- **Auto** uses the PC when it's reachable, else the NAS. You can force either one from the menu.
- On the PC it can also *use* your brain: search more, open notes, and save memories when you say "remember that…".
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

### The NAS fallback

`BRAIN_CHAT_NAS_MODEL=qwen3:1.7b` (about 1.4 GB) downloads automatically. On an Intel N100 expect very roughly 10 words per second; it's good for "what did I write about X" but not deep thinking. With 8 GB+ of RAM free you can try `qwen3:4b`, which is smarter and slower. Leave it empty to turn the fallback off.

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
- **MCP with `BRAIN_LOCAL_AI_TOKEN`** (LM Studio on your PC): normal + local. This key can't open the web app.
- **`brain.py mcp` on a device**: normal only, unless you set `BRAIN_MCP_LEVEL=local`.

Good to know:
- Private notes still **sync to all your devices** and sit there as plain files, so anyone who can open your PC or phone can read them. For notes that need real protection, use device encryption (BitLocker on Windows, LUKS on Linux) and a phone passcode.
- Private notes are indexed by Ollama **on your NAS** for your own search. That never leaves your network.
- If you use `brain sync` with GitHub, private notes are pushed too. Keep that repo private, or add `private/` to `.gitignore`.

## Meaning search

The `ollama` service runs **nomic-embed-text**, a small embedding model (~300 MB, CPU only). On first start the brain server downloads it, then indexes every note in the background and re-checks for changes every 30 seconds, including notes synced in from your other devices.

- Searches combine **meaning** and **keywords**: "money stuff" finds your budget note, and exact words like a model number still match.
- Watch progress: Docker → `brain-server` → Logs. Look for `meaning search ready` and `embedded N/N notes`.
- First-time indexing on an N100 takes very roughly a few minutes per thousand notes. After that, only changed notes are re-done.
- If Ollama is stopped, search quietly falls back to keywords.
- RAM: about 0.5 GB while in use; the model unloads after 30 idle minutes.
- Other languages: set `BRAIN_EMBED_MODEL=bge-m3` (bigger and slower, but multilingual). Everything is re-indexed automatically.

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
