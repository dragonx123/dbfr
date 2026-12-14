"""The Nexus popup: a small always-on-top window raised by `nexus show` (bound to a KDE shortcut)."""
import html
import sys

from PySide6.QtCore import QObject, Qt, QThread, Signal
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


class Bridge(QObject):
    """Hands events from the microphone thread to the window, on the window's own thread."""
    woke = Signal()
    audio = Signal(object)
    error = Signal(str)


IDLE = "Ask Nexus anything. Enter sends, Esc hides."


class Window(QWidget):
    def __init__(self, assistant):
        super().__init__(None, Qt.FramelessWindowHint | Qt.WindowStaysOnTopHint | Qt.Tool)
        self.assistant, self.busy, self.worker, self.transcript = assistant, False, None, []
        self.listener = self.speaker = self.transcribe = None
        self.by_voice, self.jobs, self.idle = False, [], IDLE
        self.bridge = Bridge(self)
        self.bridge.woke.connect(self._woke)
        self.bridge.audio.connect(self._audio)
        self.bridge.error.connect(self._voice_error)
        self.setWindowTitle("Nexus")
        self.setFixedWidth(560)
        self.status = QLabel(IDLE)
        self.input = QLineEdit(placeholderText="e.g. why did Minecraft crash?")
        self.answer = QTextBrowser(openExternalLinks=True)
        self.answer.setMinimumHeight(260)
        self.yes, self.no = QPushButton("Yes (Ctrl+Y)"), QPushButton("No (Ctrl+N)")
        self.mic = QPushButton("🎙 Hold to talk")
        self.mic.setVisible(False)
        self.mic.pressed.connect(self._hold)
        self.mic.released.connect(self._let_go)
        buttons = QHBoxLayout()
        buttons.addWidget(self.mic)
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
        QShortcut(QKeySequence("Esc"), self, self.dismiss)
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
        self.status.setText("Say yes or no." if reply.pending else self.idle)
        self.input.setEnabled(True)
        self.input.setFocus()
        self.busy = False
        if self.by_voice:   # asked out loud: answer out loud, then listen for the yes/no if there is one
            self.by_voice = False
            if self.speaker and self.speaker.ready:
                self.listener.pause()
                self._bg(self.speaker.say, reply.text, then=lambda _: self._after_speech(reply.pending))
            else:
                self._after_speech(reply.pending)

    # ------------------------------------------------------------ voice

    def attach_voice(self, listener, speaker, transcribe, phrase: str = "") -> None:
        self.listener, self.speaker, self.transcribe = listener, speaker, transcribe
        self.mic.setVisible(True)
        self.idle = (f"Type, hold 🎙, or say “{phrase}”." if phrase else "Type or hold 🎙 to talk.") + " Esc hides."
        self.status.setText(self.idle)

    def _bg(self, fn, *args, then) -> None:
        w = Worker(fn, *args)
        self.jobs.append(w)

        def finished(result):
            self.jobs.remove(w)
            then(result)
        w.done.connect(finished)
        w.start()

    def _hold(self) -> None:
        if self.listener and not self.busy:
            self.speaker and self.speaker.stop()
            self.listener.hold_start()
            self.status.setText("Listening… let go when you're done.")

    def _let_go(self) -> None:
        if self.listener:
            self.listener.hold_stop()

    def talk(self) -> None:
        """The talk shortcut: open and listen for one request."""
        self.show_up()
        if self.listener and not self.busy:
            self.speaker and self.speaker.stop()
            self.listener.listen()
            self.status.setText("Listening…")

    def _woke(self) -> None:
        self.show_up()
        self.status.setText("Listening…")

    def _audio(self, wav) -> None:
        if not wav:
            self.status.setText("I didn't catch that. " + self.idle)
            self.listener.resume()
            return
        self.status.setText("Writing down what you said…")
        self._bg(self._safe_transcribe, wav, then=self._heard)

    def _safe_transcribe(self, wav):
        try:
            return self.transcribe(wav)
        except Exception as e:
            return e

    def _heard(self, text) -> None:
        if isinstance(text, Exception) or not text or self.busy:
            self.status.setText(str(text) if isinstance(text, Exception) else "I didn't catch that. " + self.idle)
            self.listener.resume()
            return
        self.by_voice = True
        self.transcript.append(f"**You 🎙:** {html.escape(text)}")
        self._run(self.assistant.ask, text)

    def _after_speech(self, pending) -> None:
        if pending:
            self.listener.listen()
            self.status.setText("Say yes or no.")
        else:
            self.listener.resume()

    def _voice_error(self, text: str) -> None:
        self.status.setText(f"🎙 {text}")

    def dismiss(self) -> None:
        if self.speaker:
            self.speaker.stop()
        self.hide()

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
            data = bytes(conn.readAll())
            if b"talk" in data:
                window.talk()
            elif b"show" in data:
                window.show_up()
        conn.readyRead.connect(read)
        conn.disconnected.connect(conn.deleteLater)
    server.newConnection.connect(on_connection)
    return server




def start_voice(window: Window):
    """Turn on hold to talk, the talk shortcut and the wake word, if voice is on in the settings."""
    from . import voice
    from .config import load_config
    cfg = load_config()
    if not cfg.voice:
        return None
    wake, phrase = None, ""
    if cfg.wake_word:
        try:
            path, phrase = voice.wake_model(cfg)
            wake = voice.WakeWord(path)
        except voice.VoiceError as e:
            print(f"Nexus: no wake word: {e}", file=sys.stderr)
            phrase = ""
    b = window.bridge
    listener = voice.Listener(wake, b.woke.emit, b.audio.emit, cfg.wake_threshold, on_error=b.error.emit)
    window.attach_voice(listener, voice.Speaker(cfg), lambda wav: voice.transcribe(wav, cfg), phrase)
    listener.start()
    return listener


def start_satellites():
    """Let Byte (and other satellites on the home network) talk to Nexus, if that's on in the settings."""
    from . import satellite, voice
    from .assistant import Assistant
    from .config import load_config
    cfg = load_config()

    def make_wake():
        return voice.WakeWord(voice.wake_model(cfg)[0])
    try:
        return satellite.start(cfg, make_wake, lambda wav: voice.transcribe(wav, cfg), Assistant)
    except OSError as e:
        print(f"Nexus: satellites can't listen on port {cfg.satellite_port}: {e}", file=sys.stderr)
        return None


def main() -> int:
    from .__main__ import socket_path
    from .assistant import Assistant
    app = QApplication.instance() or QApplication(sys.argv)
    app.setQuitOnLastWindowClosed(False)
    window = Window(Assistant())
    listener = start_voice(window)
    satellites = start_satellites()
    server = start_server(window, socket_path())
    if not server.isListening():
        print(f"Nexus couldn't listen on {socket_path()}: {server.errorString()}", file=sys.stderr)
        return 1
    return app.exec()
