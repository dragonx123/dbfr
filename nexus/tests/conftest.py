"""Shared test helpers: a fake command runner and a throwaway home folder."""
import sys
from pathlib import Path

import pytest

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

from nexus import run  # noqa: E402


class FakeRun:
    def __init__(self):
        self.answers: dict[tuple, run.Result] = {}
        self.calls: list[list[str]] = []

    def on(self, prefix, out="", code=0, err=""):
        self.answers[tuple(prefix)] = run.Result(code, out, err)

    def __call__(self, argv, timeout=20, input=None):
        argv = [str(a) for a in argv]
        self.calls.append(argv)
        best = None
        for p, res in self.answers.items():
            if tuple(argv[:len(p)]) == p and (best is None or len(p) > len(best[0])):
                best = (p, res)
        return best[1] if best else run.Result(127, "", "not faked")


@pytest.fixture
def fake_run(monkeypatch):
    f = FakeRun()
    monkeypatch.setattr(run, "cmd", f)
    monkeypatch.setattr(run, "spawn", f)
    return f


@pytest.fixture
def tmp_home(tmp_path, monkeypatch):
    for var, sub in (("HOME", "home"), ("XDG_CONFIG_HOME", "home/.config"),
                     ("XDG_DATA_HOME", "home/.local/share"), ("XDG_RUNTIME_DIR", "run")):
        (tmp_path / sub).mkdir(parents=True, exist_ok=True)
        monkeypatch.setenv(var, str(tmp_path / sub))
    return tmp_path / "home"
