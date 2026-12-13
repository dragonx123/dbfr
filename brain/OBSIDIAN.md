# Using your brain in Obsidian

Obsidian is the main way to read and write your brain. It's free on Windows, Linux, Android and iPhone. Your brain is just a folder of Markdown notes, so Obsidian opens it directly. The NAS keeps working in the background:

| You do this in Obsidian | The NAS does this for you |
|---|---|
| Write and link notes, tick tasks, daily notes | Keeps every device in sync (Syncthing) |
| Browse the graph | Adds **Related** links between similar notes, so the graph fills in |
| Open **Today.md** | Rewrites `Today.md` every few minutes: due tasks, inbox, new notes, on this day |
| Chat and search by meaning (Brain plugin) | Runs the search index and the AI (your PC's 4070 Super, or the NAS when the PC is off) |

```
Obsidian (PC, Linux, Android, iPhone) ── Syncthing ──▶ NAS ── Brain Chat, meaning search, links, Today.md
```

## 1. Get the brain folder onto each device

The NAS already shares the brain through Syncthing (see `nas/README.md`). On each device, sync it to a local folder, then open that folder in Obsidian with **Open folder as vault**.

| Device | Sync app | Where to put the folder |
|---|---|---|
| **Windows** | SyncTrayzor (Syncthing for Windows) | e.g. `C:\Users\you\Brain` |
| **Linux** | Syncthing (`sudo apt install syncthing`, or your distro's package) | e.g. `~/Brain` |
| **Android** | Syncthing-Fork (Play Store / F-Droid) | e.g. `Internal storage/Brain` (Obsidian will ask for file access) |
| **iPhone 11** | Möbius Sync (Syncthing for iOS) | inside **On My iPhone → Obsidian** (create an empty vault in Obsidian first, then sync into that folder) |

Notes:
- **Dual boot:** give Windows and Linux each their own copy (two Syncthing devices). Don't point both at one folder on a shared drive.
- **iPhone:** iOS doesn't let apps sync in the background for long, so open Möbius Sync for a moment before Obsidian to pull the latest changes. Check Möbius Sync's current free limits in the App Store. If you'd rather not use it, Obsidian's own paid Obsidian Sync also works with this folder.

## 2. First time in Obsidian

The NAS has already set the vault up for you:
- new notes go to `inbox/`
- daily notes go to `journal/` (the same files the brain's journal uses)
- templates are in `templates/`
- folders have colours in the graph
- the brain's own app files are hidden from search and the graph

On **each device**, once:
1. **Settings → Community plugins → Turn on community plugins.** **Brain** is already in the list of installed plugins; switch it on.
2. **Settings → Brain**: the address is filled in (e.g. `http://192.168.1.20:8765`). Paste your **token** (the installer printed it) and press **Test**.
3. Optional: **Settings → Core plugins → Templates** on, so **Insert template** offers *Note*, *Private note* and *Daily note*.
4. Optional: right-click `Today.md` → **Bookmark**, so your daily overview is one tap away.

The 🧠 in the bottom bar shows ● when the brain is connected and ○ when it isn't. Click it for a full status check.

## 3. What the Brain plugin adds

Open the command palette (Ctrl/Cmd+P, or swipe down on mobile) and type "Brain":

- **Open Brain Chat:** a chat panel on the right (also the 🧠 icon in the left ribbon). It answers from your notes using the AI on your PC (or the NAS if the PC is off). It shows which notes it used; tap one to open it. **Save** stores the chat as a note.
- **Search by meaning:** e.g. "money stuff" finds your budget notes even without that word.
- **Show notes similar to this one:** for the note you're reading.
- **Remember something:** saves a memory your AI will always know.
- **Check brain status:** the same check as the web app's Status page.

The menu at the top of the chat panel picks **who answers**: Auto, any model on your PC, the NAS, or ☁️ Claude (if set up; Claude only sees 🌐 normal notes). **📎** attaches pictures to ask about. **🌐** (if web search is on in the NAS installer) lets the AI search the web.

Every chat is kept on the NAS: **Chats** at the top of the panel (or **Brain: Open a past chat**) reopens one on any device, and 🗑 deletes it for good.

On Windows and Linux, answers appear word by word. On phones they may arrive all at once.

### Voice notes

Turn on **Settings → Core plugins → Audio recorder**, then use the 🎙 button in the left ribbon (or the command "Start recording audio") while a note is open. When you stop, Obsidian puts the recording into the note. Shortly after, the NAS transcribes it with NVIDIA Parakeet (locally, nothing goes to the cloud) and adds a folded **Transcript** right under the recording. Recordings dropped into the vault any other way get their own note in `inbox/`, with a summary and any to-dos you said out loud as tasks.

### History, deleted notes, memories, digest

- **Brain: Version history of this note:** every saved version, what changed, and **Restore**. Edits by AI tools are saved too, so they can always be undone.
- **Brain: Restore a deleted note:** brings back a note deleted on any device.
- After a Brain Chat, **💡 Remember anything from this chat?** lets the AI suggest facts about you to keep. You tick which ones.
- **Brain: Write this week's digest now:** the weekly digest also appears in `journal/` by itself every Sunday evening.
- **Brain: Back up the brain now:** a backup also happens every night.

## 4. Things that work the Obsidian way

- **Links and graph:** `[[links]]` work as usual. The NAS adds a **Related** section at the bottom of notes. Leave it as is; it's rewritten automatically. Any graph plugin, like the galaxy-style one from the Community plugins, uses these links too.
- **Tasks:** `- [ ] Call the vet 📅 2026-12-05` is a task with a due date. The brain's Today page, Brain Chat and the web app all see it. The community **Tasks** plugin uses the same 📅 and ✅ format, so it works alongside.
- **Private notes:** add a property `private` with value `true` (no AI ever sees it) or `local` (only AI on your own PC/NAS). Or use the **Private note** template, or put the note in a `private/` folder.
- **Today.md:** don't edit it, because the NAS replaces it every few minutes. Tick tasks in their own notes and it follows.
- **Turn off automatic links for one note:** add a property `autolink` and leave it unticked (false).

## Troubleshooting

- **🧠 ○ "Can't reach your brain":** are you on your home Wi-Fi (or Tailscale when away)? Is the NAS on? Try the address in a browser.
- **"The token was refused":** paste it again in Settings → Brain (no spaces).
- **Changes don't show on another device:** check Syncthing on both devices. On iPhone, open Möbius Sync first.
- **The Brain plugin isn't in the list:** make sure the hidden `.obsidian` folder is syncing (Syncthing syncs it by default), or run `sudo docker exec brain-server python3 /brain/brain.py obsidian` on the NAS.
