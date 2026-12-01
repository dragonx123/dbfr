# Brain on a UGREEN NAS

The NAS is the hub: it **stores** the brain, **syncs** it to your devices (Syncthing), and **serves** it to your AI apps over the network.

```
   PC / laptop ──┐                      ┌── AI apps on any device
   phone ────────┼── Syncthing ──▶  NAS  ◀── http://<nas-ip>:8765/mcp
   tablet ───────┘   (local copies)   /volume1/brain
```

Every device keeps its own copy, so notes still work offline and sync when you're back home.

## 1. Make the shared folder

UGOS Pro → **Files** → create a shared folder named **`brain`** (it usually ends up at `/volume1/brain`).
Copy `brain.py` from this repo into it.

## 2. Find your user ids

Enable SSH (Control Panel → Terminal), then:
```bash
ssh youruser@<nas-ip>
id            # e.g. uid=1000(you) gid=10(admin)
ls -d /volume*/brain   # confirm the folder path
```
Put those numbers in `docker-compose.yml` (`PUID`, `PGID`, and `user:`), and fix the `/volume1/brain` path if yours is different.

## 3. Deploy

UGOS Pro → **Docker** → **Project** → **Create**:
- Paste `docker-compose.yml`.
- Add the env variable `BRAIN_TOKEN` with a long random value (see `.env.example`). Save it in your password manager.
- Deploy.

Check it: open `http://<nas-ip>:8765/health`. You should see `{"ok": true, ...}`.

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

## Away from home

Don't open port 8765 to the internet. Install **Tailscale** on the NAS (Docker or the UGOS app center) and on your devices, then use the NAS's Tailscale address in place of `<nas-ip>`. Syncthing also works through Tailscale.

## Backups

Your brain is your data, so back it up:
- UGOS **Snapshots** on the `brain` folder (protects against bad edits and deletes).
- Syncthing → folder → **File Versioning** → "Staggered" keeps old versions of changed files.
- Optional: UGOS **Sync & Backup** to a USB drive or cloud.
