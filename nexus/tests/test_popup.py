import os
import socket
import time

import pytest

pytest.importorskip("PySide6")
os.environ.setdefault("QT_QPA_PLATFORM", "offscreen")
try:
    from PySide6.QtWidgets import QApplication
except ImportError as e:   # graphics libraries missing on this machine
    pytest.skip(str(e), allow_module_level=True)

from nexus import popup  # noqa: E402
from nexus.assistant import Reply  # noqa: E402


class Stub:
    def __init__(self):
        self.asked, self.confirmed = [], []

    def ask(self, text):
        self.asked.append(text)
        return Reply("Restart audio? (yes/no)", "Restart audio?", [])

    def confirm(self, yes):
        self.confirmed.append(yes)
        return Reply("Restarted audio.")


def wait(cond, secs=5):
    app = QApplication.instance()
    end = time.monotonic() + secs
    while time.monotonic() < end and not cond():
        app.processEvents()
        time.sleep(0.01)
    return cond()


@pytest.fixture
def window(tmp_home):
    QApplication.instance() or QApplication([])
    stub = Stub()
    w = popup.Window(stub)
    return w, stub


def test_ask_then_yes(window):
    w, stub = window
    w.input.setText("audio broke")
    w.send()
    assert wait(lambda: not w.busy)
    assert stub.asked == ["audio broke"] and "Restart audio?" in w.answer.toPlainText()
    assert not w.yes.isHidden() and not w.no.isHidden()
    w.yes.click()
    assert wait(lambda: not w.busy and stub.confirmed == [True])
    assert "Restarted audio." in w.answer.toPlainText() and w.yes.isHidden()


def test_show_over_socket(window, tmp_home):
    w, _ = window
    path = str(tmp_home.parent / "run" / "nexus.sock")
    open(path, "w").close()   # a stale socket file from a crash is replaced
    server = popup.start_server(w, path)
    assert server.isListening() and not w.isVisible()
    with socket.socket(socket.AF_UNIX) as s:
        s.connect(path)
        s.sendall(b"show\n")
    assert wait(w.isVisible)
    server.close()


class FakeListener:
    def __init__(self):
        self.calls = []

    def __getattr__(self, name):
        if name in ("hold_start", "hold_stop", "listen", "pause", "resume"):
            return lambda: self.calls.append(name)
        raise AttributeError(name)


class FakeSpeaker:
    ready = True

    def __init__(self):
        self.said, self.stopped = [], 0

    def say(self, text):
        self.said.append(text)
        return True

    def stop(self):
        self.stopped += 1


@pytest.fixture
def talking(window):
    w, stub = window
    lis, sp = FakeListener(), FakeSpeaker()
    w.attach_voice(lis, sp, lambda wav: "fix my audio" if wav == b"WAV" else "", "Hey Nexus")
    return w, stub, lis, sp


def test_spoken_request_is_answered_out_loud_then_listens_for_yes(talking):
    w, stub, lis, sp = talking
    assert not w.mic.isHidden() and "Hey Nexus" in w.status.text()
    w.bridge.woke.emit()
    assert wait(w.isVisible) and w.status.text() == "Listening…"
    w.bridge.audio.emit(b"WAV")
    assert wait(lambda: sp.said and lis.calls[-1:] == ["listen"])
    assert stub.asked == ["fix my audio"] and "You 🎙:** fix my audio" in w.transcript[0]
    assert sp.said == ["Restart audio? (yes/no)"] and lis.calls == ["pause", "listen"]
    w.bridge.audio.emit(b"WAV")      # the yes goes through ask(), where the code (not the AI) handles it
    assert wait(lambda: len(stub.asked) == 2)


def test_nothing_heard_goes_back_to_waiting(talking):
    w, stub, lis, sp = talking
    w.bridge.audio.emit(None)
    assert lis.calls == ["resume"] and "didn't catch" in w.status.text()
    w.bridge.audio.emit(b"silence")  # Whisper heard nothing
    assert wait(lambda: lis.calls == ["resume", "resume"]) and stub.asked == []


def test_typed_requests_stay_quiet_and_hold_to_talk(talking):
    w, stub, lis, sp = talking
    w.input.setText("audio broke")
    w.send()
    assert wait(lambda: not w.busy)
    assert sp.said == [] and lis.calls == []
    w.mic.pressed.emit()
    w.mic.released.emit()
    assert lis.calls == ["hold_start", "hold_stop"] and sp.stopped == 1


def test_talk_over_socket(talking, tmp_home):
    w, _, lis, _ = talking
    path = str(tmp_home.parent / "run" / "nexus.sock")
    server = popup.start_server(w, path)
    with socket.socket(socket.AF_UNIX) as s:
        s.connect(path)
        s.sendall(b"talk\n")
    assert wait(lambda: lis.calls == ["listen"]) and w.isVisible()
    server.close()
