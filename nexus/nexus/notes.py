"""The user's brain notes, through the brain's MCP endpoint and the agent key (normal notes only)."""
import json
import urllib.error
import urllib.request

from .config import load_config
from .registry import tool

TIMEOUT = 15
NOT_SET_UP = "Notes aren't set up: re-run the Nexus installer."
DOWN = "Your brain (NAS) isn't reachable right now."
BAD_KEY = "The brain rejected the agent key: re-run the Nexus installer."


def mcp_call(name: str, args: dict) -> str:
    cfg = load_config()
    if not cfg.brain_url or not cfg.agent_key:
        return NOT_SET_UP
    body = json.dumps({"jsonrpc": "2.0", "id": 1, "method": "tools/call",
                       "params": {"name": name, "arguments": args}}).encode()
    req = urllib.request.Request(cfg.brain_url.rstrip("/") + "/mcp", body, method="POST", headers={
        "Content-Type": "application/json", "Accept": "application/json",
        "Authorization": f"Bearer {cfg.agent_key}"})
    try:
        with urllib.request.urlopen(req, timeout=TIMEOUT) as r:
            data = json.loads(r.read())
    except urllib.error.HTTPError as e:   # never pass the error text on: keep the key out of it
        return BAD_KEY if e.code in (401, 403) else DOWN
    except (OSError, ValueError):
        return DOWN
    result = data.get("result") or {}
    text = "\n".join(c.get("text", "") for c in result.get("content", []) if c.get("type") == "text")
    if "error" in data:
        return f"The brain said: {data['error'].get('message', 'error')}"
    return f"The brain said: {text}" if result.get("isError") else text


S = {"type": "string"}


@tool("search_notes", "Search the user's notes (their second brain).", {"query": S}, ["query"])
def search_notes(query: str) -> str:
    return mcp_call("search_brain", {"query": query})


@tool("read_note", "Read one of the user's notes by its path.", {"path": S}, ["path"])
def read_note(path: str) -> str:
    return mcp_call("read_note", {"path": path})


@tool("add_task", "Add a task to the user's task list.", {"text": S}, ["text"])
def add_task(text: str) -> str:
    return mcp_call("add_task", {"text": text})


@tool("remember", "Save a lasting fact about the user or their PC to their notes.", {"fact": S}, ["fact"])
def remember(fact: str) -> str:
    return mcp_call("remember", {"fact": fact})


@tool("write_note", "Create or replace a note (asks the user first).", {"path": S, "content": S},
      ["path", "content"], confirm=True,
      describe=lambda path, content: f"Write the note {path} ({len(content)} characters)?")
def write_note(path: str, content: str) -> str:
    return mcp_call("write_note", {"path": path, "content": content})


@tool("append_note", "Add text to the end of a note (asks the user first).", {"path": S, "content": S},
      ["path", "content"], confirm=True, describe=lambda path, content: f"Add to the note {path}?")
def append_note(path: str, content: str) -> str:
    return mcp_call("append_note", {"path": path, "content": content})
