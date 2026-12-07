# Install: step by step

Do it in this order: **PC → NAS → your devices**. Allow about an hour, most of it waiting for downloads.

You'll need: your UGREEN NAS, your PC (Windows and Linux), your router's settings page, and a USB drive for backups (optional but recommended).

---

## Part 1: Your network (5 min)

**1. Give the PC and the NAS fixed addresses.**
In your router's settings, find **DHCP reservation** (sometimes "Address reservation" or "Static lease"), and reserve an address for the **NAS** and for the **PC**. Windows and Linux use the same network card, so one reservation covers both. Write both addresses down:

```
NAS: 192.168.1.___      PC: 192.168.1.___
```

---

## Part 2: The PC (do it in Windows, then again in Linux)

### Windows

**2. Install Ollama.** Download it from ollama.com and install it. Then open **PowerShell** and get the model:
```powershell
ollama pull qwen3:14b
ollama list
```

**3. Let the NAS reach Ollama.**
1. Start menu → type **"environment variables"** → *Edit environment variables for your account* → **New**, and add:
   - `OLLAMA_HOST` = `0.0.0.0`
   - `OLLAMA_CONTEXT_LENGTH` = `8192`
2. Right-click the Ollama icon in the system tray → **Quit**, then start Ollama again from the Start menu.
3. If Windows asks about the firewall, click **Allow**. If it doesn't, run this in PowerShell as administrator:
   ```powershell
   New-NetFirewallRule -DisplayName "Ollama" -Direction Inbound -Protocol TCP -LocalPort 11434 -Action Allow
   ```

**4. Check it.** On your phone (on Wi-Fi), open `http://<PC address>:11434/v1/models`. You should see `qwen3:14b`.

**5. Optional, for the "Wake PC" button:** in PowerShell run `getmac /v` and write down the **Physical Address** of your wired (Ethernet) adapter. Turn on **Wake on LAN** in your PC's BIOS, and in Device Manager → network adapter → Properties → Power Management, tick *Allow this device to wake the computer*. Wake-on-LAN needs the PC on a cable, not Wi-Fi.

### Linux

**6. Check the graphics driver.** Run `nvidia-smi`. It should list your RTX 4070 Super. If it doesn't, install the NVIDIA driver first (Ubuntu/Mint: *Additional Drivers*).

**7. Install Ollama and the model:**
```bash
curl -fsSL https://ollama.com/install.sh | sh
ollama pull qwen3:14b
```

**8. Let the NAS reach it:**
```bash
sudo systemctl edit ollama
```
In the editor that opens, add these lines, then save and close:
```ini
[Service]
Environment="OLLAMA_HOST=0.0.0.0"
Environment="OLLAMA_CONTEXT_LENGTH=8192"
```
```bash
sudo systemctl restart ollama
sudo ufw allow 11434/tcp        # only if you use the ufw firewall
```

**9. Check it** the same way as step 4.

> Tip: to save about 9 GB, both systems can share one model folder on a shared drive: set `OLLAMA_MODELS` to e.g. `D:\AI\ollama` in Windows and `/mnt/data/AI/ollama` in Linux.

---

## Part 3: The NAS (20 min)

**10. Install Docker.** UGOS → **App Center** → **Docker** → Install, then open it once.

**11. Create the shared folder.** UGOS → **Files** → new shared folder named **`brain`**. It's usually `/volume1/brain`.

**12. Turn on SSH.** UGOS → **Control Panel** → **Terminal** → enable **SSH**.

**13. Copy the brain onto the NAS.**
1. On your PC, open the GitHub repository, switch to the branch with the brain, then **Code → Download ZIP**, and unzip it.
2. In Windows File Explorer, type `\\<NAS address>` in the address bar and open the **brain** share.
3. Copy everything **inside** the unzipped `brain` folder (`brain.py`, `web`, `nas`, `obsidian`, …) into the share, so that `brain.py` sits directly in it.

**14. Plug in the USB drive** for backups, if you have one.

**15. Run the installer.** On the PC, open PowerShell (or a Linux terminal):
```bash
ssh <your NAS user>@<NAS address>
sudo sh /volume1/brain/nas/install.sh
```
Type your NAS password when asked (nothing shows while you type). Answer the questions:

| Question | Answer |
|---|---|
| PC running LM Studio or Ollama? | your **PC address** |
| Which app? | **2** (Ollama) |
| Backup AI on the NAS? | press **Enter**. It suggests **none** on NASes with little memory (like the 4 GB DH2300) and `qwen3:1.7b` on bigger ones. |
| PC's MAC address | the address from step 5, or **Enter** to skip |
| Voice notes on the NAS? | **yes** on an 8 GB+ Intel NAS; **no** on a DH2300 (see "Voice notes on a small NAS" below) |
| Where should backups go? | press **Enter** if it found your USB drive, otherwise type its path |

It downloads everything (1–2 GB) and starts. At the end it prints your **address** and **token**. **Save the token in your password manager.**

**16. Pick your model.** So Brain Chat always uses `qwen3:14b`:
```bash
sudo sh -c 'echo BRAIN_CHAT_PC_MODEL=\"qwen3:14b\" >> /volume1/docker/brain/.env'
sudo sh /volume1/brain/nas/install.sh --yes
```
(If the installer told you it put its settings in `/volume1/brain-data` instead, use that path.)

**17. Check it.** On any device, open `http://<NAS address>:8765`, enter your token, and open **⚙ Status** in the side menu. It's normal for the AI models to show "downloading" for a few minutes the first time. Type `exit` to leave SSH.

---

## Part 4: Sync and Obsidian on each device

**18. Set up Syncthing on the NAS.** Open `http://<NAS address>:8384`.
1. Set a username and password when it asks.
2. **Add Folder**: Folder label `brain`, Folder path **`/brain`**. Save.
3. Note the NAS's **Device ID** (Actions → Show ID).

**19. On each device, install Syncthing and link it to the NAS:**

| Device | App |
|---|---|
| Windows | **SyncTrayzor** |
| Linux | **Syncthing** (`sudo apt install syncthing`, then open `http://127.0.0.1:8384`) |
| Pixel 10 / S24 Ultra | **Syncthing-Fork** (Play Store or F-Droid) |
| iPhone 11 | **Möbius Sync** |

In each one: **Add Remote Device** → paste the NAS's Device ID. Then, on the NAS's Syncthing page, accept the new device and **share the `brain` folder** with it. Back on the device, accept the folder and choose where it goes, e.g. `C:\Users\you\Brain`, `~/Brain`, or `Internal storage/Brain` on Android. Windows and Linux each get their own copy.

**20. Open it in Obsidian** (free, from obsidian.md or the app stores):
1. **Open folder as vault** → pick the synced `Brain` folder.
2. **Settings → Community plugins → Turn on community plugins**, then switch on **Brain**.
3. **Settings → Brain**: the address is already filled in. Paste your **token**, then press **Test**.
4. **Settings → Core plugins**: turn on **Audio recorder** (voice notes) and **Templates**.

Repeat step 20 on each device.

---

## Part 5: Check that everything works

**21.** Open **Brain Chat** (🧠 in Obsidian's left ribbon) and ask *"What's in my brain?"*.
- The top line says **PC · qwen3:14b** when the PC is on.
- Turn the PC off, ask again, and it says **NAS · qwen3:1.7b**.

**22.** Make a note on your phone. It appears on the PC within seconds, and in its history (🕘 in the web app) on the NAS.

**23.** Check **⚙ Status** once more. Everything should be ✅, apart from "PC chat" when the PC is off.

---

## Optional extras

- **Use it away from home:** install **Tailscale** on the NAS (UGOS App Center or Docker), the PC and your phones, then use the NAS's Tailscale address instead of `192.168.x.x`.
- **Share to brain from Android:** with Tailscale on the NAS, run `sudo tailscale serve --bg 8765`, open the `https://…ts.net` address in Chrome, then ⋮ → **Install app**. "Brain" now appears in your Share menu. Other options are in `nas/README.md`.
- **Claude Code on your PC:**
  `claude mcp add --transport http brain http://<NAS address>:8765/mcp --header "Authorization: Bearer <token>"`

## Small or ARM NAS (e.g. UGREEN DH2300, 4 GB)

Everything works except the two parts that need lots of memory:
- **No backup chat model on the NAS.** When the PC is off, Brain Chat tells you. Use **Wake PC** (step 5) to switch it on from your phone.
- **Voice notes:** don't turn on NAS transcription. Instead, your phone already turns speech into text on the device:
  - In Obsidian, tap the 🎤 on the keyboard (Gboard on the Pixel, Samsung Keyboard on the S24) and just talk.
  - Or record in **Pixel Recorder** / **Samsung Voice Recorder**, which both make a transcript, then share the text to your brain.
- Meaning search still runs on the NAS. The first indexing of all your notes takes longer, then it's quick.
- **Or run meaning search on another computer that stays on** (e.g. a mini PC with Ollama listening on the network):
  `sudo sh install.sh --set 'BRAIN_OLLAMA=http://<its address>:11434'`. The brain stays on the NAS and the NAS's own
  Ollama is removed, freeing its memory. Search waits while that computer is off.
- To see what's using memory: `free -h` and `sudo docker stats --no-stream` over SSH.

## If something goes wrong

- **The installer stops with ✘:** it says what to do. The most common causes: Docker not opened once (step 10), or a port used by another app (e.g. a Syncthing already installed from the App Center; uninstall that one).
- **Brain Chat says "PC: offline" while the PC is on:** step 4 failed. Check that Ollama is running, that `OLLAMA_HOST` is set, the firewall, and that the PC address hasn't changed.
- **Anything else:** open **⚙ Status**. Every check says what to fix. Or run `sudo docker logs brain-server` on the NAS.
