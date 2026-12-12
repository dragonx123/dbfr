"""The Nexus popup: a small always-on-top window raised by `nexus show` (bound to a KDE shortcut)."""
import html
import sys

from PySide6.QtCore import Qt, QThread, Signal
from PySide6.QtGui import QGuiApplication, QKeySequence, QShortcut
from PySide6.QtNetwork import QLocalServer
from PySide6.QtWidgets import (QApplication, QHBoxLayout, QLabel, QLineEdit, QPushButton, QTextBrowser,
                               QVBoxLayout, QWidget)


class Worker(QThread):
    """Runs one ask/confirm off the UI thread so the window never freezes."""
    done = Signal(object)

    def __init__(self, fn, *args):
        super().__init__()
        self.fn, self.args = fn, args

    def run(self):
        try:
            self.done.emit(self.fn(*self.args))
        except Exception as e:  # never leave the window stuck on "Thinking…"
            from .assistant import Reply
            self.done.emit(Reply(f"Something went wrong: {e}"))


class Window(QWidget):
    def __init__(self, assistant):
        super().__init__(None, Qt.FramelessWindowHint | Qt.WindowStaysOnTopHint | Qt.Tool)
        self.assistant, self.busy, self.worker, self.transcript = assistant, False, None, []
        self.setWindowTitle("Nexus")
        self.setFixedWidth(560)
        self.status = QLabel("Ask Nexus anything. Enter sends, Esc hides.")
        self.input = QLineEdit(placeholderText="e.g. why did Minecraft crash?")
        self.answer = QTextBrowser(openExternalLinks=True)
        self.answer.setMinimumHeight(260)
        self.yes, self.no = QPushButton("Yes (Ctrl+Y)"), QPushButton("No (Ctrl+N)")
        buttons = QHBoxLayout()
        buttons.addStretch()
        buttons.addWidget(self.no)
        buttons.addWidget(self.yes)
        box = QVBoxLayout(self)
        for w in (self.status, self.input, self.answer):
            box.addWidget(w)
        box.addLayout(buttons)
        self._show_buttons(False)
        self.input.returnPressed.connect(self.send)
        self.yes.clicked.connect(lambda: self.confirm(True))
        self.no.clicked.connect(lambda: self.confirm(False))
        QShortcut(QKeySequence("Esc"), self, self.hide)
        QShortcut(QKeySequence("Ctrl+Y"), self, lambda: self.confirm(True))
        QShortcut(QKeySequence("Ctrl+N"), self, lambda: self.confirm(False))

    def _show_buttons(self, on: bool) -> None:
        self.yes.setVisible(on)
        self.no.setVisible(on)

    def _run(self, fn, *args) -> None:
        self.busy = True
        self.input.setEnabled(False)
        self._show_buttons(False)
        self.status.setText("Thinking…")
        self.worker = Worker(fn, *args)
        self.worker.done.connect(self._done)
        self.worker.start()

    def _done(self, reply) -> None:
        self.transcript.append(reply.text)
        self.answer.setMarkdown("\n\n".join(self.transcript[-20:]))
        self.answer.verticalScrollBar().setValue(self.answer.verticalScrollBar().maximum())
        self._show_buttons(bool(reply.pending))
        self.status.setText("Say yes or no." if reply.pending else "Ask Nexus anything. Enter sends, Esc hides.")
        self.input.setEnabled(True)
        self.input.setFocus()
        self.busy = False

    def send(self) -> None:
        text = self.input.text().strip()
        if not text or self.busy:
            return
        self.input.clear()
        self.transcript.append(f"**You:** {html.escape(text)}")
        self._run(self.assistant.ask, text)

    def confirm(self, yes: bool) -> None:
        if self.busy or self.yes.isHidden():
            return
        self.transcript.append(f"**You:** {'yes' if yes else 'no'}")
        self._run(self.assistant.confirm, yes)

    def show_up(self) -> None:
        screen = QGuiApplication.primaryScreen()
        if screen:
            g = screen.availableGeometry()
            self.adjustSize()
            self.move(g.center().x() - self.width() // 2, g.top() + g.height() // 4)
        self.show()
        self.raise_()
        self.activateWindow()
        self.input.setFocus()


def start_server(window: Window, path: str) -> QLocalServer:
    QLocalServer.removeServer(path)   # a socket left behind by a crash
    server = QLocalServer(window)
    server.listen(path)

    def on_connection():
        conn = server.nextPendingConnection()

        def read():
            if b"show" in bytes(conn.readAll()):
                window.show_up()
        conn.readyRead.connect(read)
        conn.disconnected.connect(conn.deleteLater)
    server.newConnection.connect(on_connection)
    return server




def main() -> int:
    from .__main__ import socket_path
    from .assistant import Assistant
    app = QApplication.instance() or QApplication(sys.argv)
    app.setQuitOnLastWindowClosed(False)
    window = Window(Assistant())
    server = start_server(window, socket_path())
    if not server.isListening():
        print(f"Nexus couldn't listen on {socket_path()}: {server.errorString()}", file=sys.stderr)
        return 1
    return app.exec()
