"""Every action the AI may use. Arguments are checked here before any tool runs."""
import json
from dataclasses import dataclass
from typing import Callable


class ToolError(Exception):
    """A bad tool call: the message goes back to the AI."""


@dataclass
class Tool:
    name: str
    description: str
    params: dict
    required: list[str]
    func: Callable[..., str]
    confirm: bool = False
    describe: Callable[..., str] | None = None


REGISTRY: dict[str, Tool] = {}
_TYPES = {"string": str, "integer": int, "boolean": bool}


def tool(name, description, params=None, required=(), confirm=False, describe=None):
    def wrap(func):
        REGISTRY[name] = Tool(name, description, params or {}, list(required), func, confirm, describe)
        return func
    return wrap


def schemas() -> list[dict]:
    return [{"type": "function", "function": {
        "name": t.name, "description": t.description,
        "parameters": {"type": "object", "properties": t.params, "required": t.required}}}
        for t in REGISTRY.values()]


def check(name: str, args: dict | str) -> tuple[Tool, dict]:
    """Return the tool and clean arguments, or raise ToolError."""
    t = REGISTRY.get(name)
    if t is None:
        raise ToolError(f"there's no tool called {name!r}")
    if isinstance(args, str):
        try:
            args = json.loads(args) if args.strip() else {}
        except json.JSONDecodeError:
            raise ToolError(f"the arguments for {name} aren't valid JSON")
    if not isinstance(args, dict):
        raise ToolError(f"the arguments for {name} must be an object")
    clean = {}
    for k, v in args.items():
        spec = t.params.get(k)
        if spec is None:
            raise ToolError(f"{name} has no argument {k!r}")
        kind = spec.get("type", "string")
        if kind == "integer" and isinstance(v, str) and v.strip().lstrip("-").isdigit():
            v = int(v)
        want = _TYPES.get(kind, str)
        if not isinstance(v, want) or (want is int and isinstance(v, bool)):
            raise ToolError(f"{name}: {k} must be a {kind}")
        if "enum" in spec and v not in spec["enum"]:
            raise ToolError(f"{name}: {k} must be one of {', '.join(map(str, spec['enum']))}")
        clean[k] = v
    missing = [r for r in t.required if r not in clean]
    if missing:
        raise ToolError(f"{name} needs {', '.join(missing)}")
    return t, clean


def call(name: str, args: dict | str) -> str:
    t, clean = check(name, args)
    return t.func(**clean)
