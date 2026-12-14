import array
import socket
import time

import pytest

from nexus import satellite, voice
from nexus.assistant import Reply
from nexus.config import Config

KEY = "k" * 32
WAKE = b"W" * (voice.FRAME * 2)


def frame(level):
    return array.array("h", [level, -level] * (voice.FRAME // 2)).tobytes()


class Wake:
    def score(self, f):
        return 0.9 if f == WAKE else 0.0

    def reset(self):
        pass


class Stub:
    def __init__(self):
        self.asked = []

    def ask(self, text):
        self.asked.append(text)
        if text == "yes":
            return Reply("Restarted audio.")
        return Reply('Restart "audio"?\n```fish\nsystemctl --user restart pipewire\n``` (yes/no)', "Restart audio?")


@pytest.fixture
def sat():
    stub = Stub()
    said = iter(["restart audio", "yes"])
    cfg = Config(satellite_port=1, satellite_key=KEY)
    srv = satellite.start(cfg, lambda: Wake(), lambda wav: next(said), lambda: stub, host="127.0.0.1", port=0)
    yield srv, stub
    srv.shutdown()
    srv.server_close()


def connect(srv, key=KEY):
    s = socket.create_connection(srv.server_address, timeout=5)
    s.sendall(f"NEXUS1 {key}\n".encode())
    return s, s.makefile("rb")


def line(f):
    return f.readline().decode().rstrip("\n")


def speak(s, frames):
    for fr in frames:
        s.sendall(b"A" + fr)


def test_wrong_key_is_hung_up_on(sat):
    srv, stub = sat
    s, f = connect(srv, "nope")
    assert f.readline() == b""          # closed, nothing said
    s.close()


def test_wake_ask_answer_then_spoken_yes(sat):
    srv, stub = sat
    s, f = connect(srv)
    assert line(f) == "OK"
    speak(s, [frame(50)] * 3 + [WAKE])
    assert line(f) == "W"
    speak(s, [frame(50)] * 3 + [frame(3000)] * 8 + [frame(50)] * 12)
    assert line(f) == "H restart audio"
    answer = line(f)
    assert answer.startswith("Y Restart 'audio'?") and "systemctl" not in answer and "\\" not in answer
    s.sendall(b"S")                     # Byte finished saying it: now listen for the yes, no wake word needed
    speak(s, [frame(50)] * 3 + [frame(3000)] * 8 + [frame(50)] * 12)
    assert line(f) == "H yes"
    assert line(f) == "A Restarted audio."
    assert stub.asked == ["restart audio", "yes"]
    s.close()


def test_tap_to_ask_and_garbage_hangs_up(sat):
    srv, stub = sat
    s, f = connect(srv)
    assert line(f) == "OK"
    s.sendall(b"L")                     # Byte's "Ask Nexus" menu item
    speak(s, [frame(50)] * 3 + [frame(3000)] * 8 + [frame(50)] * 12)
    assert line(f) == "H restart audio"
    line(f)
    s.sendall(b"Xrm -rf /\n")           # only audio and two signals exist
    assert f.readline() == b""
    s.close()


def test_off_without_a_good_key():
    assert satellite.start(Config(satellite_port=8790), None, None, None) is None
    assert satellite.start(Config(satellite_port=8790, satellite_key="short"), None, None, None) is None
    assert satellite.start(Config(satellite_key=KEY), None, None, None) is None


def ip(*parts):   # built here so no address sits in the repo's text
    return ".".join(map(str, parts))


def test_home_network_only():
    for ok in ("127.0.0.1", ip(10, 1, 2, 3), ip(172, 16, 0, 9), "::ffff:" + ip(10, 0, 0, 2), "fd00::1"):
        assert satellite.home_network(ok), ok
    for bad in (ip(8, 8, 8, 8), ip(100, 100, 1, 1), "2606:4700::1111"):
        assert not satellite.home_network(bad), bad
