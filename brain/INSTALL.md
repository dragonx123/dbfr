# Install: step by step

Do it in this order: **PC → NAS → your devices**. Allow about an hour, most of it waiting for downloads.

You'll need: your UGREEN NAS, your PC (Windows and/or CachyOS Linux), your router's settings page, and a USB drive for backups (optional but recommended). A mini PC as a backup AI computer is optional (see the end of Part 3).

---

## Part 1: Your network (5 min)

**1. Give the PC and the NAS fixed addresses.**
In your router's settings, find **DHCP reservation** (sometimes "Address reservation" or "Static lease"), and reserve an address for the **NAS** and for the **PC** (and the **mini PC**, if you have one). Windows and Linux use the same network card, so one reservation covers both. Write the addresses down:

```
NAS: 192.168.1.___      PC: 192.168.1.___      Mini PC: 192.168.1.___
```

---

## Part 2: The PC (Windows, CachyOS, or both)

The model is **Qwen 4 35B-A3B**, in the size Unsloth recommends for a 12 GB graphics card with 32 GB of RAM
(`UD-Q3_K_XL`, about a 32 GB download). It only uses about 3B of its 35B parameters per word, so it stays quick even
though part of it sits in normal RAM. If you dual-boot, each system needs its own copy of the model (or see the tip at
the end of this part); the simplest is to set it up only on the system you boot most.

### Windows

**2. Install Ollama.** Download it from ollama.com and install it (or update it, if it's older than a few weeks). Then
open **PowerShell** and get the model. The second line gives it the short name `qwen4`, without taking any extra space:
```powershell
ollama pull hf.co/unsloth/Qwen4-35B-A3B-GGUF:UD-Q3_K_XL
ollama cp hf.co/unsloth/Qwen4-35B-A3B-GGUF:UD-Q3_K_XL qwen4
ollama run qwen4 "hello"
```
If it says **unknown architecture**, Ollama is too old for Qwen 4: update it and try again. If it's too slow for you,
use `qwen3:14b` instead (about 9 GB, fits fully on the card), and use that name wherever this guide says `qwen4`.

**3. Let the NAS reach Ollama.**
1. Start menu → type **"environment variables"** → *Edit environment variables for your account* → **New**, and add:
   - `OLLAMA_HOST` = `0.0.0.0`
   - `OLLAMA_CONTEXT_LENGTH` = `8192`
2. Right-click the Ollama icon in the system tray → **Quit**, then start Ollama again from the Start menu.
3. If Windows asks about the firewall, click **Allow**. If it doesn't, run this in PowerShell as administrator:
   ```powershell
   New-NetFirewallRule -DisplayName "Ollama" -Direction Inbound -Protocol TCP -LocalPort 11434 -Action Allow
   ```

**4. Check it.** On your phone (on Wi-Fi), open `http://<PC address>:11434/v1/models`. You should see `qwen4`.

**5. Optional, for the "Wake PC" button:** in PowerShell run `getmac /v` and write down the **Physical Address** of your wired (Ethernet) adapter. Turn on **Wake on LAN** in your PC's BIOS, and in Device Manager → network adapter → Properties → Power Management, tick *Allow this device to wake the computer*. Wake-on-LAN needs the PC on a cable, not Wi-Fi.

### CachyOS (Linux)

Commands for the PC are for the **fish** shell, but these ones work in any shell.

**6. Install Ollama with NVIDIA support.** First check the graphics driver: `nvidia-smi` should list your RTX 4070
Super (CachyOS installs the driver during setup). Then:
```fish
sudo pacman -S ollama-cuda
```
(If `which ollama` already shows `/usr/local/bin/ollama`, you installed it earlier with Ollama's own script. That
works too: skip this line.)

**7. Let the NAS reach it.**
```fish
sudo systemctl edit ollama
```
In the editor that opens, add these lines, then save and close:
```ini
[Service]
Environment="OLLAMA_HOST=0.0.0.0"
Environment="OLLAMA_CONTEXT_LENGTH=8192"
```

**8. Start it, have it start on boot, and open the port to your home network only.**
```fish
sudo systemctl enable ollama; and sudo systemctl restart ollama
sudo ufw allow from 192.168.1.0/24 to any port 11434 proto tcp
```
The second line is only needed if the firewall is on (`sudo ufw status` says *active*). Change `192.168.1` if your
addresses look different (e.g. `192.168.0.0/24`).

**9. Get the model and check it:**
```fish
ollama pull hf.co/unsloth/Qwen4-35B-A3B-GGUF:UD-Q3_K_XL
ollama cp hf.co/unsloth/Qwen4-35B-A3B-GGUF:UD-Q3_K_XL qwen4
ollama run qwen4 "hello"
```
While it answers, `ollama ps` shows a CPU/GPU split, like `40%/60% CPU/GPU`. That's normal for this model. Then check
from your phone the same way as step 4. If it says **unknown architecture**, update Ollama (`sudo pacman -Syu`).

> Tip: to save about 32 GB when you dual-boot, both systems can share one model folder on a shared drive: set
> `OLLAMA_MODELS` to e.g. `D:\AI\ollama` in Windows and `/mnt/data/AI/ollama` in Linux.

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

**16. Pick your model.** So Brain Chat always uses `qwen4`:
```bash
sudo sh /volume1/brain/nas/install.sh --set 'BRAIN_CHAT_PC_MODEL=qwen4'
```

**17. Check it.** On any device, open `http://<NAS address>:8765`, enter your token, and open **⚙ Status** in the side menu. It's normal for the AI models to show "downloading" for a few minutes the first time. Type `exit` to leave SSH.

### Optional: the mini PC as a backup

When the PC is off, Brain Chat uses the mini PC instead, and the NAS model only when both are off. These steps are for a
mini PC running **Ubuntu** with about **8 GB of RAM and no graphics card**. Run M1–M4 on the mini PC.

**M1. Install Ollama:**
```bash
curl -fsSL https://ollama.com/install.sh | sh
```

**M2. Let the NAS reach it.** Run `sudo systemctl edit ollama`, and in the editor add:
```ini
[Service]
Environment="OLLAMA_HOST=0.0.0.0"
Environment="OLLAMA_MAX_LOADED_MODELS=1"
Environment="OLLAMA_CONTEXT_LENGTH=8192"
```
Save and close, then:
```bash
sudo systemctl restart ollama
sudo ufw allow from 192.168.1.0/24 to any port 11434 proto tcp
```
As on the PC, the second line is only needed if `sudo ufw status` says *active*, and change `192.168.1` if your
addresses look different.

**M3. Get a model that fits.** `qwen3.5:4b` (about 4 GB of RAM while answering) can use the brain's tools and read
pictures:
```bash
ollama pull qwen3.5:4b
ollama show qwen3.5:4b
```
Under **Capabilities** it should list `tools` (needed to search your notes) and `vision`. With less than 8 GB of RAM,
use `qwen3.5:2b` instead. It answers at a few words a second, which is fine for notes and quick questions.

**M4. Check it** from your phone: `http://<mini PC address>:11434/v1/models` should list the model.

**M5. Connect it** (on the NAS, over SSH):
```bash
sudo sh /volume1/brain/nas/install.sh --set 'BRAIN_CHAT_LAPTOP_URL=http://<mini PC address>:11434/v1'
sudo sh /volume1/brain/nas/install.sh --set 'BRAIN_CHAT_LAPTOP_MODEL=qwen3.5:4b'
```
(The setting keeps its old "laptop" name.) **⚙ Status** shows a green **Mini PC chat** line when it works. Wake PC
doesn't apply to it: leave it on.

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
| CachyOS | **Syncthing** (`sudo pacman -S syncthing; and systemctl --user enable --now syncthing`, then open `http://127.0.0.1:8384`) |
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
- The top line says **PC · qwen4** when the PC is on.
- Turn the PC off, ask again, and it says **Mini PC · qwen3.5:4b** (or **NAS · qwen3:1.7b** without a mini PC).

**22.** Make a note on your phone. It appears on the PC within seconds, and in its history (🕘 in the web app) on the NAS.

**23.** Check **⚙ Status** once more. Everything should be ✅, apart from "PC chat" when the PC is off (and "Mini PC chat" when that's off).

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
