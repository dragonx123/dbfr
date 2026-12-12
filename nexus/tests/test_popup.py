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
