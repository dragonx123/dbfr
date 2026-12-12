"""The one way Nexus runs programs: an argv list, never a shell. Tests replace `cmd`."""
import subprocess
from dataclasses import dataclass


@dataclass
class Result:
    code: int
    out: str
    err: str


def cmd(argv: list[str], timeout: float = 20, input: str | None = None) -> Result:
    argv = [str(a) for a in argv]
    try:
        p = subprocess.run(argv, capture_output=True, timeout=timeout,
                           input=input.encode() if input is not None else None)
    except FileNotFoundError:
        return Result(127, "", f"{argv[0]} isn't installed")
    except subprocess.TimeoutExpired:
        return Result(124, "", "timed out")
    return Result(p.returncode, p.stdout.decode("utf-8", "replace"), p.stderr.decode("utf-8", "replace"))
