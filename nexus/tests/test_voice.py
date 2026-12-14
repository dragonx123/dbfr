import array
import io
import json
import threading
import time
import wave
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer

import pytest

from nexus import run, voice
from nexus.config import Config, load_config

LOUD, QUIET = 3000, 50


def frame(level: int) -> bytes:
    return array.array("h", [level, -level] * (voice.FRAME // 2)).tobytes()


class Server:
    """A fake speech server: /audio/transcriptions answers TEXT, /audio/speech answers a tiny WAV."""
    TEXT = "open firefox"

    def __init__(self):
        self.requests = []
        outer = self

        class H(BaseHTTPRequestHandler):
            def log_message(self, *a):
                pass

            def do_POST(self):
                body = self.rfile.read(int(self.headers["Content-Length"]))
                outer.requests.append((self.path, self.headers.get("Content-Type", ""), body))
                if self.path.endswith("/audio/transcriptions"):
                    out, kind = json.dumps({"text": f" {outer.TEXT} "}).encode(), "application/json"
                else:
                    out, kind = voice.to_wav([frame(QUIET)]), "audio/wav"
                self.send_response(200)
                self.send_header("Content-Type", kind)
                self.send_header("Content-Length", str(len(out)))
                self.end_headers()
                self.wfile.write(out)

        self.httpd = ThreadingHTTPServer(("127.0.0.1", 0), H)
        self.url = f"http://127.0.0.1:{self.httpd.server_port}/v1"
        threading.Thread(target=self.httpd.serve_forever, daemon=True).start()


@pytest.fixture
def server():
    s = Server()
    yield s
    s.httpd.shutdown()


# ------------------------------------------------------------ when you've stopped talking

def test_endpoint_waits_for_quiet_after_speech():
    ep = voice.Endpoint()
    for _ in range(5):
        assert not ep.feed(frame(QUIET))
    for _ in range(10):
        assert not ep.feed(frame(LOUD))
    done = [ep.feed(frame(QUIET)) for _ in range(12)]
    assert done[-1] and not done[0] and ep.heard and len(ep.frames) >= 15


def test_endpoint_gives_up_on_silence_and_long_talk():
    ep = voice.Endpoint()
    n = 0
    while not ep.feed(frame(QUIET)):
        n += 1
    assert not ep.heard and n * voice.FRAME_SECS < voice.Endpoint.WAIT + 0.2
    ep = voice.Endpoint()
    n = 0
    while not ep.feed(frame(LOUD)):
        n += 1
    assert ep.heard and n * voice.FRAME_SECS < voice.Endpoint.LONGEST + 0.2


def test_wav_is_16k_mono():
    with wave.open(io.BytesIO(voice.to_wav([frame(LOUD)] * 3))) as w:
        assert (w.getframerate(), w.getnchannels(), w.getsampwidth(), w.getnframes()) == (16000, 1, 2, 3 * voice.FRAME)


# ------------------------------------------------------------ the listener

class FakeMic:
    def __init__(self, frames):
        self.frames_ = frames
        self.opened = 0

    def __call__(self):
        self.opened += 1
        return self

    def __enter__(self):
        return self

    def __exit__(self, *a):
        pass

    def frames(self):
        for f in self.frames_:
            yield f
            time.sleep(0.001)


class FakeWake:
    def __init__(self):
        self.resets = 0

    def score(self, f):
        return 0.9 if f == b"WAKE" else 0.0

    def reset(self):
        self.resets += 1


def wait(cond, secs=5):
    end = time.monotonic() + secs
    while time.monotonic() < end and not cond():
        time.sleep(0.01)
    return cond()


def test_wake_word_then_one_request():
    frames = [frame(QUIET)] * 3 + [b"WAKE"] + [frame(QUIET)] * 3 + [frame(LOUD)] * 8 + [frame(QUIET)] * 15 + [b"WAKE"] * 5
    woke, heard = [], []
    lis = voice.Listener(FakeWake(), lambda: woke.append(1), heard.append, mic=FakeMic(frames))
    lis.start()
    assert wait(lambda: heard)
    lis.stop()
    assert woke == [1] and len(heard) == 1        # paused after one request: later wakes are ignored
    with wave.open(io.BytesIO(heard[0])) as w:
        assert w.getnframes() >= 8 * voice.FRAME
    assert lis.mode == "busy"


def test_silence_after_wake_is_nothing():
    heard = []
    lis = voice.Listener(FakeWake(), lambda: None, heard.append, mic=FakeMic([b"WAKE"] + [frame(QUIET)] * 200))
    lis.start()
    assert wait(lambda: heard)
    lis.stop()
    assert heard == [None]


def test_hold_to_talk_without_wake_word_opens_the_mic_only_while_held():
    mic = FakeMic([frame(LOUD)] * 4000)
    heard = []
    lis = voice.Listener(None, lambda: None, heard.append, mic=mic)
    lis.start()
    time.sleep(0.1)
    assert mic.opened == 0                         # no wake word: the mic stays closed
    lis.hold_start()
    time.sleep(0.15)
    lis.hold_stop()
    assert wait(lambda: heard) and heard[0] and mic.opened == 1
    lis.resume()
    assert lis.mode == "idle"
    lis.stop()


def test_resume_cools_down_the_wake_word():
    wake = FakeWake()
    lis = voice.Listener(wake, lambda: None, lambda a: None, mic=FakeMic([]))
    lis.mode = "busy"
    lis.resume()
    assert lis.mode == "wake" and wake.resets == 1 and lis.cooldown > 0


# ------------------------------------------------------------ speech to text and back

def test_transcribe_with_a_server(server):
    cfg = Config(stt_url=server.url, stt_model="Systran/faster-whisper-small")
    assert voice.transcribe(voice.to_wav([frame(LOUD)]), cfg) == "open firefox"
    path, kind, body = server.requests[0]
    assert path == "/v1/audio/transcriptions" and kind.startswith("multipart/form-data; boundary=")
    assert b'name="model"\r\n\r\nSystran/faster-whisper-small' in body and b'filename="speech.wav"' in body


def test_transcribe_drops_whisper_ghosts(server):
    server.TEXT = "Thanks for watching!"
    assert voice.transcribe(b"x", Config(stt_url=server.url)) == ""


def test_transcribe_without_any_speech_to_text(monkeypatch):
    monkeypatch.setattr(voice, "_local_whisper", lambda cfg: (_ for _ in ()).throw(ImportError("no faster_whisper")))
    with pytest.raises(voice.VoiceError, match="installer"):
        voice.transcribe(b"x", Config())


def test_speakable_skips_commands_and_markdown():
    t = voice.speakable("**Audio** is fine. Run this:\n```fish\nsystemctl --user restart pipewire\n```\nSee [the wiki](http://x).")
    assert "systemctl" not in t and "**" not in t and "http" not in t
    assert "Audio is fine." in t and "in the window" in t and "the wiki" in t
    assert len(voice.speakable("word. " * 500)) <= voice.SPEAK_MAX


def test_speak_plays_the_answer(server, monkeypatch, tmp_home):
    played = []

    class P:
        def __init__(self, argv):
            played.append((argv, open(argv[-1], "rb").read()[:4]))

        def wait(self, timeout=None):
            return 0

    monkeypatch.setattr(run, "stream", lambda argv, out=False: P(argv))
    sp = voice.Speaker(Config(tts_url=server.url, tts_voice="af_heart"))
    assert sp.say("Hello **there**.") is True
    sent = json.loads(server.requests[0][2])
    assert sent == {"model": "kokoro", "voice": "af_heart", "input": "Hello there.", "response_format": "wav"}
    assert played[0][0][0] == "pw-play" and played[0][1] == b"RIFF"
    assert not list((tmp_home.parent / "run").glob("nexus-say-*"))   # the sound file is cleaned up
    assert voice.Speaker(Config()).say("hi") is False                 # no voice server: nothing spoken


# ------------------------------------------------------------ wake word files

def test_wake_model_prefers_your_trained_hey_nexus(tmp_home):
    d = voice.models_dir()
    d.mkdir(parents=True)
    assert voice.wake_model(Config()) == (d / voice.JARVIS, "Hey Jarvis")
    (d / "hey_nexus.onnx").write_bytes(b"x")
    assert voice.wake_model(Config()) == (d / "hey_nexus.onnx", "Hey Nexus")


def test_add_wake_word_file(tmp_home):
    src = tmp_home / "Downloads" / "hey_nexus.onnx"
    src.parent.mkdir()
    src.write_bytes(b"\x08\x01onnx")
    assert "Hey Nexus" in voice.add_wake_word(str(src))
    assert (voice.models_dir() / "hey_nexus.onnx").read_bytes() == b"\x08\x01onnx"
    bad = tmp_home / "notes.txt"
    bad.write_text("x")
    with pytest.raises(voice.VoiceError):
        voice.add_wake_word(str(bad))


def test_voice_settings_load(tmp_home):
    p = tmp_home / ".config" / "nexus" / "config.toml"
    p.parent.mkdir(parents=True)
    p.write_text('voice = true\nwake_word = false\nwake_threshold = 0.6\ntts_url = "http://localhost:8880/v1"\n')
    c = load_config()
    assert c.voice and not c.wake_word and c.wake_threshold == 0.6 and c.tts_url.endswith("/v1")
