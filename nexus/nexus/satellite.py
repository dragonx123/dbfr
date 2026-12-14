"""Satellites (Byte the desk cat): talk to Nexus from another device over the home network.

One TCP port, home-network addresses only, a secret key, and voice only: a satellite can send sound and
two signals, never text or commands. A yes still goes through `Assistant.confirm` in code.

Protocol v1
  satellite -> Nexus  "NEXUS1 <key>\\n", then packets:
                        b"A" + 2560 bytes  80 ms of 16 kHz mono 16-bit audio
                        b"L"               listen now (Byte's "Ask Nexus" menu item)
                        b"S"               finished saying the last answer
  Nexus -> satellite  one line each: "OK", "W" (heard the wake word), "H <what you said>",
                        "A <answer>", "Y <yes/no question>", "E <problem>"
"""
import hmac
import ipaddress
import re
import socket
import socketserver
import sys
import threading
import time

from . import voice

HELLO = "NEXUS1 "
MAX_SATELLITES = 3
SAY_MAX = 380


def home_network(addr: str) -> bool:
    ip = ipaddress.ip_address(addr.split("%")[0])
    if ip.version == 6 and ip.ipv4_mapped:
        ip = ip.ipv4_mapped
    return ip.is_loopback or ip.is_private   # Tailscale's 100.64/10 and the internet are not


def byte_text(text: str) -> str:
    """The answer as one line Byte can put straight into his Kokoro request."""
    t = voice.speakable(text).replace('"', "'").replace("\\", " ")
    t = re.sub(r"[\x00-\x1f]", " ", t)
    if len(t) > SAY_MAX:
        cut = t[:SAY_MAX]
        t = cut[: cut.rfind(". ") + 1] or cut
    return t


class Session:
    def __init__(self, sock, cfg, wake, transcribe, assistant):
        self.sock, self.transcribe, self.assistant = sock, transcribe, assistant
        self.lock = threading.Lock()
        self.answered = None          # after an answer: was it a yes/no question?
        self.listener = voice.Listener(wake, self._woke, self._audio, cfg.wake_threshold, mic=None)

    def send(self, line: str) -> None:
        with self.lock:
            try:
                self.sock.sendall(line.encode("utf-8", "replace") + b"\n")
            except OSError:
                pass

    def serve(self, f) -> None:
        size = voice.FRAME * 2
        while True:
            t = f.read(1)
            if t == b"A":
                frame = f.read(size)
                if len(frame) < size:
                    return
                self.listener.feed(frame)
            elif t == b"L":
                if self.listener.mode in ("wake", "idle"):
                    self.listener.listen()
            elif t == b"S":
                was, self.answered = self.answered, None
                if was is not None:
                    self.listener.listen() if was else self.listener.resume()
            else:                     # closed, or something that isn't the protocol
                return

    def _woke(self) -> None:
        self.send("W")

    def _audio(self, wav) -> None:
        threading.Thread(target=self._answer, args=(wav,), daemon=True).start()

    def _answer(self, wav) -> None:
        try:
            text = self.transcribe(wav) if wav else ""
        except voice.VoiceError as e:
            self.send(f"E {byte_text(str(e))}")
            text = None
        except Exception:
            self.send("E Speech to text failed.")
            text = None
        if not text:
            if text == "":
                self.send("E I didn't catch that.")
            self.listener.resume()
            return
        self.send(f"H {byte_text(text)}")
        try:
            reply = self.assistant.ask(text)
        except Exception as e:
            self.send(f"E Something went wrong: {byte_text(str(e))}")
            self.listener.resume()
            return
        self.answered = bool(reply.pending)
        self.send(f"{'Y' if reply.pending else 'A'} {byte_text(reply.text) or 'Done.'}")


class _Handler(socketserver.BaseRequestHandler):
    def handle(self):
        srv, sock = self.server, self.request
        if not home_network(self.client_address[0]) or not srv.slots.acquire(blocking=False):
            return
        try:
            sock.settimeout(5)
            f = sock.makefile("rb")
            hello = f.readline(200).decode("utf-8", "replace").strip()
            if not hmac.compare_digest(hello.encode(), (HELLO + srv.cfg.satellite_key).encode()):
                time.sleep(1)                       # slow down guessing
                return
            sock.settimeout(300)
            sock.setsockopt(socket.IPPROTO_TCP, socket.TCP_NODELAY, 1)
            wake = None
            if srv.cfg.wake_word:
                try:
                    wake = srv.make_wake()
                except voice.VoiceError as e:
                    print(f"Nexus satellite: no wake word: {e}", file=sys.stderr)
            s = Session(sock, srv.cfg, wake, srv.transcribe, srv.make_assistant())
            s.send("OK")
            s.serve(f)
        except OSError:
            pass
        finally:
            srv.slots.release()


class Server(socketserver.ThreadingTCPServer):
    allow_reuse_address = True
    daemon_threads = True


def start(cfg, make_wake, transcribe, make_assistant, host: str = "", port: int | None = None):
    """Start listening for satellites if a port and a long enough key are set; else None."""
    if not cfg.satellite_port or len(cfg.satellite_key) < 16:
        return None
    srv = Server((host, cfg.satellite_port if port is None else port), _Handler)
    srv.cfg, srv.make_wake, srv.transcribe, srv.make_assistant = cfg, make_wake, transcribe, make_assistant
    srv.slots = threading.BoundedSemaphore(MAX_SATELLITES)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    return srv
