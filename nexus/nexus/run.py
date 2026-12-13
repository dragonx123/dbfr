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


def spawn(argv: list[str]) -> Result:
    """Start a program (e.g. a terminal window) and don't wait for it."""
    argv = [str(a) for a in argv]
    try:
        subprocess.Popen(argv, start_new_session=True, stdin=subprocess.DEVNULL,
                         stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
    except FileNotFoundError:
        return Result(127, "", f"{argv[0]} isn't installed")
    return Result(0, "", "")


def stream(argv: list[str], out: bool = False) -> subprocess.Popen:
    """A fixed program that keeps running (the microphone, the speaker). Raises FileNotFoundError."""
    return subprocess.Popen([str(a) for a in argv], stdin=subprocess.DEVNULL,
                            stdout=subprocess.PIPE if out else subprocess.DEVNULL, stderr=subprocess.DEVNULL)
