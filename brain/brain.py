#!/usr/bin/env python3
"""brain - a local-first, syncable second brain for you and your AI.

Everything lives as plain Markdown files in a folder (the "vault").
- Works offline; no server, no account, no dependencies beyond Python 3.9+.
- Sync across devices with git (`brain sync`) or any folder-sync tool
  (Syncthing, iCloud, Dropbox, Obsidian Sync).
- `brain mcp` runs an MCP server so AI apps (Claude Desktop, Claude Code,
  LM Studio, etc.) can search, read, write and remember things in it.

Vault location: $BRAIN_DIR, else the folder containing this script.
"""
from __future__ import annotations

import argparse
import hmac
import datetime as dt
import json
import os
import re
import socket
import sqlite3
import subprocess
import sys
import threading
from pathlib import Path

VAULT = Path(os.environ.get("BRAIN_DIR", Path(__file__).resolve().parent)).expanduser().resolve()
FOLDERS = ["inbox", "notes", "memory", "journal"]
INDEX = VAULT / ".brain" / "index.db"
SKIP_DIRS = {".git", ".brain", ".obsidian", ".trash", "node_modules"}
VERSION = "0.1.0"


# ---------------------------------------------------------------- files

def now() -> dt.datetime:
    return dt.datetime.now().astimezone()


def slugify(text: str, limit: int = 60) -> str:
    s = re.sub(r"[^a-z0-9]+", "-", text.lower()).strip("-")
    return (s[:limit].rstrip("-")) or "note"


def safe_path(rel: str) -> Path:
    """Resolve a vault-relative path, refusing anything outside the vault."""
    rel = rel.strip().lstrip("/\\")
    if not rel.endswith(".md"):
        rel += ".md"
    p = (VAULT / rel).resolve()
    if VAULT not in p.parents:
        raise ValueError(f"path escapes the vault: {rel}")
    if any(part in SKIP_DIRS for part in p.relative_to(VAULT).parts):
        raise ValueError(f"path is in a reserved folder: {rel}")
    return p


def unique_path(folder: str, title: str) -> Path:
    base = f"{now():%Y-%m-%d}-{slugify(title)}"
    p = VAULT / folder / f"{base}.md"
    n = 2
    while p.exists():
        p = VAULT / folder / f"{base}-{n}.md"
        n += 1
    return p


def frontmatter(**fields) -> str:
    lines = ["---"]
    for k, v in fields.items():
        if v in (None, "", []):
            continue
        if isinstance(v, list):
            v = "[" + ", ".join(v) + "]"
        lines.append(f"{k}: {v}")
    lines.append("---\n")
    return "\n".join(lines)


def parse_tags(tags) -> list[str]:
    if not tags:
        return []
    if isinstance(tags, str):
        tags = re.split(r"[,\s]+", tags)
    return [t.strip().lstrip("#") for t in tags if t.strip()]


def write_new(folder: str, title: str, body: str, tags=None) -> Path:
    p = unique_path(folder, title)
    p.parent.mkdir(parents=True, exist_ok=True)
    head = frontmatter(title=title, created=now().isoformat(timespec="seconds"),
                       device=socket.gethostname(), tags=parse_tags(tags))
    p.write_text(f"{head}\n# {title}\n\n{body.strip()}\n", encoding="utf-8")
    return p


def all_notes():
    for root, dirs, files in os.walk(VAULT):
        dirs[:] = [d for d in dirs if d not in SKIP_DIRS and not d.startswith(".")]
        for f in files:
            if f.endswith(".md"):
                yield Path(root) / f


def rel(p: Path) -> str:
    return p.relative_to(VAULT).as_posix()


# ---------------------------------------------------------------- index

def db() -> sqlite3.Connection:
    INDEX.parent.mkdir(parents=True, exist_ok=True)
    con = sqlite3.connect(INDEX)
    con.execute("CREATE TABLE IF NOT EXISTS files(path TEXT PRIMARY KEY, mtime REAL)")
    con.execute("CREATE VIRTUAL TABLE IF NOT EXISTS docs USING fts5("
                "path UNINDEXED, title, body, tokenize='porter unicode61')")
    return con


def title_of(text: str, path: Path) -> str:
    m = re.search(r"^title:\s*(.+)$", text, re.M) or re.search(r"^#\s+(.+)$", text, re.M)
    return m.group(1).strip() if m else path.stem


def reindex() -> sqlite3.Connection:
    """Incrementally sync the search index with files on disk."""
    con = db()
    known = dict(con.execute("SELECT path, mtime FROM files"))
    seen = set()
    for p in all_notes():
        r, m = rel(p), p.stat().st_mtime
        seen.add(r)
        if known.get(r) == m:
            continue
        text = p.read_text(encoding="utf-8", errors="replace")
        con.execute("DELETE FROM docs WHERE path=?", (r,))
        con.execute("INSERT INTO docs(path,title,body) VALUES(?,?,?)", (r, title_of(text, p), text))
        con.execute("INSERT OR REPLACE INTO files VALUES(?,?)", (r, m))
    for r in set(known) - seen:
        con.execute("DELETE FROM docs WHERE path=?", (r,))
        con.execute("DELETE FROM files WHERE path=?", (r,))
    con.commit()
    return con


def search(query: str, limit: int = 10, folder: str | None = None) -> list[dict]:
    con = reindex()
    terms = re.findall(r"\w+", query)
    if not terms:
        return []
    fts = " OR ".join(f'"{t}"*' for t in terms)
    sql = ("SELECT path, title, snippet(docs, 2, '**', '**', ' … ', 16) FROM docs "
           "WHERE docs MATCH ? {} ORDER BY bm25(docs, 0, 5, 1) LIMIT ?")
    args: list = [fts]
    where = ""
    if folder:
        where = "AND path LIKE ?"
        args.append(folder.strip("/") + "/%")
    args.append(limit)
    rows = con.execute(sql.format(where), args).fetchall()
    return [{"path": p, "title": t, "snippet": s.replace("\n", " ")} for p, t, s in rows]


# ---------------------------------------------------------------- actions

def do_init() -> str:
    VAULT.mkdir(parents=True, exist_ok=True)
    for f in FOLDERS:
        (VAULT / f).mkdir(exist_ok=True)
        keep = VAULT / f / ".gitkeep"
        keep.touch(exist_ok=True)
    gi = VAULT / ".gitignore"
    if not gi.exists():
        gi.write_text(".brain/\n.obsidian/workspace*\n.trash/\n.DS_Store\n__pycache__/\n")
    st = VAULT / ".stignore"  # Syncthing: each device keeps its own search index
    if not st.exists():
        st.write_text(".brain\n.git\n.DS_Store\n__pycache__\n.obsidian/workspace*\n")
    reindex()
    return f"Brain ready at {VAULT}"


def do_remember(fact: str, tags=None) -> Path:
    first = fact.strip().splitlines()[0]
    return write_new("memory", first[:80], fact, tags)


def do_journal(text: str) -> Path:
    p = VAULT / "journal" / f"{now():%Y-%m-%d}.md"
    p.parent.mkdir(parents=True, exist_ok=True)
    if not p.exists():
        p.write_text(f"# {now():%A, %B %d %Y}\n", encoding="utf-8")
    with p.open("a", encoding="utf-8") as fh:
        fh.write(f"\n- **{now():%H:%M}** {text.strip()}\n")
    return p


def do_recent(limit: int = 10, folder: str | None = None) -> list[str]:
    notes = [p for p in all_notes() if not folder or rel(p).startswith(folder.strip("/") + "/")]
    notes.sort(key=lambda p: p.stat().st_mtime, reverse=True)
    return [rel(p) for p in notes[:limit]]


def git(*args, check=True) -> subprocess.CompletedProcess:
    return subprocess.run(["git", "-C", str(VAULT), *args], capture_output=True, text=True, check=check)


def do_sync(message: str | None = None) -> str:
    """Commit local changes, pull others' changes, push. Safe to run anytime."""
    if not (VAULT / ".git").exists():
        return ("This brain isn't a git repo yet. Run:\n"
                f"  cd {VAULT} && git init && git remote add origin <your-private-repo-url>\n"
                "(or skip git and sync the folder with Syncthing / iCloud / Dropbox)")
    out = []
    git("add", "-A")
    if git("diff", "--cached", "--quiet", check=False).returncode != 0:
        msg = message or f"brain: {socket.gethostname()} {now():%Y-%m-%d %H:%M}"
        git("commit", "-m", msg)
        out.append("committed local changes")
    if git("remote", check=False).stdout.strip():
        pull = git("pull", "--rebase", "--autostash", check=False)
        if pull.returncode != 0:
            git("rebase", "--abort", check=False)
            return "Pull hit a conflict (rebase aborted, nothing lost):\n" + pull.stderr
        out.append("pulled")
        push = git("push", "-u", "origin", "HEAD", check=False)
        out.append("pushed" if push.returncode == 0 else "push failed: " + push.stderr.strip())
    else:
        out.append("no remote set; changes are committed locally only")
    return ", ".join(out)


# ---------------------------------------------------------------- MCP server

TOOLS = [
    {"name": "search_brain",
     "description": "Full-text search the user's personal notes and memories. Use before answering questions about the user, their projects, or anything they may have written down.",
     "inputSchema": {"type": "object", "properties": {
         "query": {"type": "string"},
         "folder": {"type": "string", "description": "Optional: inbox, notes, memory or journal"},
         "limit": {"type": "integer", "default": 10}}, "required": ["query"]}},
    {"name": "read_note",
     "description": "Read a note by its vault-relative path (as returned by search_brain or list_recent).",
     "inputSchema": {"type": "object", "properties": {"path": {"type": "string"}}, "required": ["path"]}},
    {"name": "write_note",
     "description": "Create or overwrite a note at a vault-relative path, e.g. notes/projects/garden.md.",
     "inputSchema": {"type": "object", "properties": {
         "path": {"type": "string"}, "content": {"type": "string"}}, "required": ["path", "content"]}},
    {"name": "append_note",
     "description": "Append text to the end of an existing note (creates it if missing).",
     "inputSchema": {"type": "object", "properties": {
         "path": {"type": "string"}, "content": {"type": "string"}}, "required": ["path", "content"]}},
    {"name": "remember",
     "description": "Save a durable fact, preference or decision about the user to long-term memory. Keep each memory short and self-contained.",
     "inputSchema": {"type": "object", "properties": {
         "fact": {"type": "string"}, "tags": {"type": "array", "items": {"type": "string"}}},
         "required": ["fact"]}},
    {"name": "list_recent",
     "description": "List the most recently changed notes.",
     "inputSchema": {"type": "object", "properties": {
         "folder": {"type": "string"}, "limit": {"type": "integer", "default": 10}}}},
    {"name": "journal",
     "description": "Add a timestamped entry to today's journal.",
     "inputSchema": {"type": "object", "properties": {"text": {"type": "string"}}, "required": ["text"]}},
]


def call_tool(name: str, a: dict) -> str:
    if name == "search_brain":
        hits = search(a["query"], int(a.get("limit", 10)), a.get("folder"))
        return json.dumps(hits, indent=1) if hits else "No matches."
    if name == "read_note":
        p = safe_path(a["path"])
        return p.read_text(encoding="utf-8") if p.exists() else f"Not found: {a['path']}"
    if name == "write_note":
        p = safe_path(a["path"])
        p.parent.mkdir(parents=True, exist_ok=True)
        p.write_text(a["content"], encoding="utf-8")
        return f"Saved {rel(p)}"
    if name == "append_note":
        p = safe_path(a["path"])
        p.parent.mkdir(parents=True, exist_ok=True)
        with p.open("a", encoding="utf-8") as fh:
            fh.write("\n" + a["content"].rstrip() + "\n")
        return f"Appended to {rel(p)}"
    if name == "remember":
        return f"Remembered -> {rel(do_remember(a['fact'], a.get('tags')))}"
    if name == "list_recent":
        return "\n".join(do_recent(int(a.get("limit", 10)), a.get("folder"))) or "(empty)"
    if name == "journal":
        return f"Logged -> {rel(do_journal(a['text']))}"
    raise ValueError(f"unknown tool: {name}")


_lock = threading.Lock()


def handle(req: dict) -> dict | None:
    """Handle one JSON-RPC message. Returns a response, or None for notifications."""
    mid, method, params = req.get("id"), req.get("method"), req.get("params") or {}
    if mid is None:
        return None
    try:
        if method == "initialize":
            result = {"protocolVersion": params.get("protocolVersion", "2025-06-18"),
                      "capabilities": {"tools": {}},
                      "serverInfo": {"name": "brain", "version": VERSION},
                      "instructions": "This is the user's personal second brain. Search it for context "
                                      "about the user; use `remember` to save lasting facts they tell you."}
        elif method == "tools/list":
            result = {"tools": TOOLS}
        elif method == "tools/call":
            try:
                with _lock:  # one writer at a time when serving several devices
                    text = call_tool(params["name"], params.get("arguments") or {})
                result = {"content": [{"type": "text", "text": text}]}
            except Exception as e:  # tool errors go back to the model, not as protocol errors
                result = {"content": [{"type": "text", "text": f"Error: {e}"}], "isError": True}
        elif method == "ping":
            result = {}
        else:
            return {"jsonrpc": "2.0", "id": mid, "error": {"code": -32601, "message": f"unknown method {method}"}}
        return {"jsonrpc": "2.0", "id": mid, "result": result}
    except Exception as e:
        return {"jsonrpc": "2.0", "id": mid, "error": {"code": -32603, "message": str(e)}}


def mcp_stdio() -> None:
    """MCP over stdio: the AI app launches this script on the same device."""
    for line in sys.stdin:
        if not line.strip():
            continue
        try:
            resp = handle(json.loads(line))
        except json.JSONDecodeError:
            resp = {"jsonrpc": "2.0", "id": None, "error": {"code": -32700, "message": "parse error"}}
        if resp is not None:
            sys.stdout.write(json.dumps(resp) + "\n")
            sys.stdout.flush()


def mcp_http(host: str, port: int, token: str | None) -> None:
    """MCP over HTTP (Streamable HTTP, JSON responses) at /mcp, e.g. on a NAS."""
    from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

    class H(BaseHTTPRequestHandler):
        def _send(self, code, body=None, ctype="application/json"):
            data = b"" if body is None else (body if isinstance(body, bytes) else json.dumps(body).encode())
            self.send_response(code)
            if data:
                self.send_header("Content-Type", ctype)
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)

        def _authed(self) -> bool:
            if not token:
                return True
            if hmac.compare_digest(self.headers.get("Authorization", ""), f"Bearer {token}"):
                return True
            self._send(401, {"error": "missing or wrong token"})
            return False

        def do_GET(self):
            if self.path == "/health":
                return self._send(200, {"ok": True, "vault": str(VAULT)})
            self._send(405)  # no server-initiated stream; clients fall back to POST only

        def do_DELETE(self):
            self._send(405)

        def do_POST(self):
            if self.path.split("?")[0] != "/mcp":
                return self._send(404)
            if not self._authed():
                return
            try:
                msg = json.loads(self.rfile.read(int(self.headers.get("Content-Length", 0))))
            except (ValueError, json.JSONDecodeError):
                return self._send(400, {"jsonrpc": "2.0", "id": None,
                                        "error": {"code": -32700, "message": "parse error"}})
            if isinstance(msg, list):
                out = [r for r in map(handle, msg) if r is not None]
                return self._send(200, out) if out else self._send(202)
            resp = handle(msg)
            self._send(200, resp) if resp is not None else self._send(202)

        def log_message(self, fmt, *args):
            sys.stderr.write(f"[brain] {self.address_string()} {fmt % args}\n")

    if not token and host not in ("127.0.0.1", "localhost"):
        print("WARNING: no --token set; anyone on your network can read and write this brain.", file=sys.stderr)
    reindex()
    print(f"brain MCP server on http://{host}:{port}/mcp  (vault: {VAULT})", file=sys.stderr)
    ThreadingHTTPServer((host, port), H).serve_forever()


# ---------------------------------------------------------------- CLI

def main() -> None:
    ap = argparse.ArgumentParser(prog="brain", description=__doc__.split("\n")[0])
    sub = ap.add_subparsers(dest="cmd", required=True)
    sub.add_parser("init", help="create the vault folders")
    s = sub.add_parser("add", help="add a note (text arg or stdin)")
    s.add_argument("text", nargs="*"); s.add_argument("-t", "--title"); s.add_argument("--tags")
    s.add_argument("-f", "--folder", default="inbox")
    s = sub.add_parser("remember", help="save a fact to AI memory")
    s.add_argument("fact", nargs="+"); s.add_argument("--tags")
    s = sub.add_parser("journal", help="add a timestamped journal line")
    s.add_argument("text", nargs="+")
    s = sub.add_parser("search", help="full-text search")
    s.add_argument("query", nargs="+"); s.add_argument("-n", type=int, default=10); s.add_argument("-f", "--folder")
    s = sub.add_parser("recent", help="recently changed notes")
    s.add_argument("-n", type=int, default=10); s.add_argument("-f", "--folder")
    s = sub.add_parser("sync", help="git commit + pull + push")
    s.add_argument("-m", "--message")
    sub.add_parser("mcp", help="run as an MCP server for AI apps on this device (stdio)")
    s = sub.add_parser("serve", help="run as an MCP server over HTTP for other devices (e.g. on a NAS)")
    s.add_argument("--host", default=os.environ.get("BRAIN_HOST", "0.0.0.0"))
    s.add_argument("--port", type=int, default=int(os.environ.get("BRAIN_PORT", 8765)))
    s.add_argument("--token", default=os.environ.get("BRAIN_TOKEN"), help="shared secret (or $BRAIN_TOKEN)")
    sub.add_parser("where", help="print the vault path")
    a = ap.parse_args()

    if a.cmd == "init":
        print(do_init())
    elif a.cmd == "add":
        body = " ".join(a.text) if a.text else sys.stdin.read()
        if not body.strip():
            ap.error("nothing to add")
        title = a.title or body.strip().splitlines()[0][:80]
        print(rel(write_new(a.folder, title, body, a.tags)))
    elif a.cmd == "remember":
        print(rel(do_remember(" ".join(a.fact), a.tags)))
    elif a.cmd == "journal":
        print(rel(do_journal(" ".join(a.text))))
    elif a.cmd == "search":
        hits = search(" ".join(a.query), a.n, a.folder)
        for h in hits:
            print(f"{h['path']}\n    {h['snippet']}")
        if not hits:
            print("No matches.")
    elif a.cmd == "recent":
        print("\n".join(do_recent(a.n, a.folder)))
    elif a.cmd == "sync":
        print(do_sync(a.message))
    elif a.cmd == "mcp":
        mcp_stdio()
    elif a.cmd == "serve":
        if not (VAULT / "memory").exists():
            do_init()
        mcp_http(a.host, a.port, a.token)
    elif a.cmd == "where":
        print(VAULT)


if __name__ == "__main__":
    main()
