"""Voice for Nexus: the microphone, the wake word, speech to text and spoken answers.

Audio stays on your own machines: the microphone is read here, speech goes to your own speech-to-text
server (or Whisper inside Nexus) and answers are spoken by your own Kokoro server.
"""
import array
import io
import json
import math
import os
import re
import shutil
import threading
import urllib.error
import urllib.request
import uuid
import wave
from pathlib import Path

from . import run
from .config import Config

RATE = 16000
FRAME = 1280                 # samples per piece of audio: 80 ms, what openWakeWord wants
FRAME_SECS = FRAME / RATE
HOLD_LONGEST = 30            # seconds: hold to talk stops by itself after this
JARVIS = "hey_jarvis_v0.1.onnx"
MIC = ["arecord", "-q", "-f", "S16_LE", "-r", str(RATE), "-c", "1", "-t", "raw"]
SPEAK_MAX = 700
# What Whisper often "hears" in a quiet or noisy clip: treated as nothing said.
GHOSTS = {"", "you", "thank you", "thanks for watching", "thank you for watching", "bye", "okay", "so",
          "please subscribe", "subtitles by the amaraorg community"}


class VoiceError(Exception):
    pass


def models_dir() -> Path:
    base = os.environ.get("XDG_DATA_HOME") or str(Path.home() / ".local" / "share")
    return Path(base) / "nexus" / "models"


def to_wav(frames: list[bytes]) -> bytes:
    buf = io.BytesIO()
    with wave.open(buf, "wb") as w:
        w.setnchannels(1)
        w.setsampwidth(2)
        w.setframerate(RATE)
        w.writeframes(b"".join(frames))
    return buf.getvalue()


def level(frame: bytes) -> float:
    a = array.array("h", frame[: len(frame) // 2 * 2])
    return math.sqrt(sum(x * x for x in a) / len(a)) if a else 0.0


# ------------------------------------------------------------ microphone

class Mic:
    """The default microphone through PipeWire's ALSA side, 16 kHz mono, in 80 ms pieces."""

    def __enter__(self):
        try:
            self.p = run.stream(MIC, out=True)
        except FileNotFoundError:
            raise VoiceError("arecord isn't installed: sudo pacman -S alsa-utils")
        return self

    def __exit__(self, *a):
        self.p.kill()
        self.p.wait()

    def frames(self):
        size = FRAME * 2
        while True:
            b = self.p.stdout.read(size)
            if len(b) < size:
                raise VoiceError("The microphone stopped (is one plugged in and not muted?)")
            yield b


class Endpoint:
    """Decides when you've finished talking: a short quiet after speech, or nothing said at all."""
    QUIET = 0.8       # seconds of quiet that end a request
    WAIT = 5.0        # seconds to wait for you to start
    LONGEST = 15.0    # seconds: one request is never longer

    def __init__(self):
        self.frames: list[bytes] = []
        self.heard = False
        self.noise: list[float] = []
        self.quiet = 0

    def feed(self, frame: bytes) -> bool:
        self.frames.append(frame)
        v = level(frame)
        if len(self.noise) < 3:   # the first 240 ms tell us how loud the room is
            self.noise.append(v)
        # quiet room: 3x its hum; talking from the very start must still count, so the bar stops at 1500
        loud = v > max(400.0, min(3 * min(self.noise), 1500.0))
        if loud:
            self.heard, self.quiet = True, 0
        else:
            self.quiet += 1
        n = len(self.frames) * FRAME_SECS
        if self.heard:
            return self.quiet * FRAME_SECS >= self.QUIET or n >= self.LONGEST
        return n >= self.WAIT


class Listener(threading.Thread):
    """Owns the microphone. Modes: wake (waiting for the wake word), record (one request, ends on quiet),
    hold (hold to talk), busy (paused while Nexus thinks or speaks), idle (no wake word: mic closed)."""

    def __init__(self, wake, on_wake, on_audio, threshold: float = 0.5, mic=Mic, on_error=print):
        super().__init__(daemon=True)
        self.wake, self.on_wake, self.on_audio, self.on_error = wake, on_wake, on_audio, on_error
        self.threshold, self.mic = threshold, mic
        self.mode = "wake" if wake else "idle"
        self.cooldown, self.ep, self.held = 0, None, []
        self.lock = threading.Lock()
        self.poke = threading.Event()
        self.stopped = threading.Event()

    # called from the window
    def hold_start(self) -> None:
        with self.lock:
            if self.mode in ("wake", "idle"):
                self.mode, self.held = "hold", []
        self.poke.set()

    def hold_stop(self) -> None:
        with self.lock:
            if self.mode != "hold":
                return
            self.mode, audio = "busy", self.held
        self.on_audio(to_wav(audio) if len(audio) * FRAME_SECS >= 0.3 else None)

    def listen(self) -> None:
        """Take one request now, without the wake word (the talk shortcut, or the answer to a yes/no)."""
        with self.lock:
            self.mode, self.ep = "record", Endpoint()
        self.poke.set()

    def pause(self) -> None:
        with self.lock:
            self.mode = "busy"

    def resume(self) -> None:
        with self.lock:
            self.mode = "wake" if self.wake else "idle"
            if self.wake:
                self.wake.reset()
                self.cooldown = int(1.5 / FRAME_SECS)   # don't wake on the tail of our own voice
        self.poke.set()

    def stop(self) -> None:
        self.stopped.set()
        self.poke.set()

    # the thread
    def _needs_mic(self) -> bool:
        return bool(self.wake) or self.mode in ("hold", "record")

    def run(self) -> None:
        while not self.stopped.is_set():
            if not self._needs_mic():
                self.poke.wait(0.5)
                self.poke.clear()
                continue
            try:
                with self.mic() as m:
                    for f in m.frames():
                        if self.stopped.is_set() or not self._frame(f):
                            break
                    else:
                        self.stopped.wait(1)   # the frames ran out
            except VoiceError as e:
                self.on_error(str(e))
                self.stopped.wait(20)

    def _frame(self, f: bytes) -> bool:
        """Handle one piece of audio; False closes the microphone."""
        done = None
        with self.lock:
            mode = self.mode
            if mode == "hold":
                self.held.append(f)
                if len(self.held) * FRAME_SECS >= HOLD_LONGEST:
                    self.mode, done = "busy", ("audio", to_wav(self.held))
            elif mode == "record":
                if self.ep.feed(f):
                    self.mode = "busy"
                    done = ("audio", to_wav(self.ep.frames) if self.ep.heard else None)
            elif mode == "wake":
                score = self.wake.score(f)
                if self.cooldown:
                    self.cooldown -= 1
                elif score >= self.threshold:
                    self.mode, self.ep, done = "record", Endpoint(), ("wake", None)
        if done and done[0] == "wake":
            self.on_wake()
        elif done:
            self.on_audio(done[1])
        return self._needs_mic()


class WakeWord:
    """openWakeWord on the CPU (a few ms per 80 ms of audio)."""

    def __init__(self, model: Path):
        try:
            import numpy  # noqa: F401
            from openwakeword.model import Model
        except ImportError:
            raise VoiceError("The wake word isn't installed. Re-run the installer and turn voice on.")
        d = models_dir()
        for need in (model, d / "melspectrogram.onnx", d / "embedding_model.onnx"):
            if not need.exists():
                raise VoiceError(f"Wake word file missing: {need.name}. Re-run the installer.")
        self.m = Model(wakeword_models=[str(model)], inference_framework="onnx",
                       melspec_model_path=str(d / "melspectrogram.onnx"),
                       embedding_model_path=str(d / "embedding_model.onnx"))

    def score(self, frame: bytes) -> float:
        import numpy as np
        return float(max(self.m.predict(np.frombuffer(frame, dtype=np.int16)).values()))

    def reset(self) -> None:
        self.m.reset()


def wake_model(cfg: Config) -> tuple[Path, str]:
    """Your own trained "Hey Nexus" if it's there, else the ready-made "Hey Jarvis"."""
    if cfg.wake_model:
        p = Path(cfg.wake_model).expanduser()
        return p, p.stem.split("_v")[0].replace("_", " ").title()
    mine = models_dir() / "hey_nexus.onnx"
    return (mine, "Hey Nexus") if mine.exists() else (models_dir() / JARVIS, "Hey Jarvis")


def add_wake_word(path: str) -> str:
    src = Path(path).expanduser()
    if src.suffix != ".onnx" or not src.is_file() or src.stat().st_size > 50_000_000:
        raise VoiceError("That isn't a wake word model: pick the .onnx file the training made.")
    models_dir().mkdir(parents=True, exist_ok=True)
    shutil.copyfile(src, models_dir() / "hey_nexus.onnx")
    return "Saved. Nexus now answers to Hey Nexus after: systemctl --user restart nexus"


# ------------------------------------------------------------ speech to text

_whisper = {}


def _local_whisper(cfg: Config):
    if cfg.whisper_model not in _whisper:
        from faster_whisper import WhisperModel
        try:
            _whisper[cfg.whisper_model] = WhisperModel(cfg.whisper_model, device="cuda", compute_type="float16")
        except Exception:   # no usable graphics card: the CPU is fine for short requests
            _whisper[cfg.whisper_model] = WhisperModel(cfg.whisper_model, device="cpu", compute_type="int8")
    return _whisper[cfg.whisper_model]


def _server_text(wav: bytes, cfg: Config) -> str:
    b = "nexus" + uuid.uuid4().hex
    body = b"".join([
        f'--{b}\r\nContent-Disposition: form-data; name="model"\r\n\r\n{cfg.stt_model}\r\n'.encode(),
        f'--{b}\r\nContent-Disposition: form-data; name="response_format"\r\n\r\njson\r\n'.encode(),
        f'--{b}\r\nContent-Disposition: form-data; name="file"; filename="speech.wav"\r\n'
        f"Content-Type: audio/wav\r\n\r\n".encode() + wav + b"\r\n",
        f"--{b}--\r\n".encode()])
    req = urllib.request.Request(cfg.stt_url.rstrip("/") + "/audio/transcriptions", body,
                                 {"Content-Type": f"multipart/form-data; boundary={b}"})
    try:
        with urllib.request.urlopen(req, timeout=60) as r:
            return json.loads(r.read()).get("text") or ""
    except urllib.error.HTTPError as e:
        raise VoiceError(f"The speech-to-text server answered with an error ({e.code}).")
    except (OSError, ValueError):
        raise VoiceError("Couldn't reach the speech-to-text server (stt_url in the settings).")


def transcribe(wav: bytes, cfg: Config) -> str:
    if cfg.stt_url:
        text = _server_text(wav, cfg)
    else:
        try:
            model = _local_whisper(cfg)
        except ImportError:
            raise VoiceError("Speech to text isn't set up. Re-run the installer and turn voice on.")
        segments, _ = model.transcribe(io.BytesIO(wav), language="en", vad_filter=True)
        text = " ".join(s.text for s in segments)
    text = text.strip()
    return "" if re.sub(r"[^\w\s]", "", text).strip().lower() in GHOSTS else text


# ------------------------------------------------------------ spoken answers

def speakable(text: str) -> str:
    """The answer as it should sound: no code, links or Markdown marks."""
    t = re.sub(r"<think>.*?</think>", "", text or "", flags=re.S)
    t, n = re.subn(r"```.*?(```|$)", " ", t, flags=re.S)
    t = re.sub(r"\[([^\]]+)\]\([^)]*\)", r"\1", t)
    t = re.sub(r"https?://\S+", "", t)
    t = re.sub(r"[`*_#>|]", "", t)
    t = re.sub(r"^\s*[-•]\s+", "", t, flags=re.M)
    t = re.sub(r"\s+", " ", t).strip()
    if n:
        t += " The commands are in the window."
    if len(t) > SPEAK_MAX:
        cut = t[:SPEAK_MAX]
        t = cut[: cut.rfind(". ") + 1] or cut
    return t


class Speaker:
    """Says answers out loud with your Kokoro server and PipeWire's player."""

    def __init__(self, cfg: Config):
        self.cfg, self.p = cfg, None

    @property
    def ready(self) -> bool:
        return bool(self.cfg.tts_url)

    def say(self, text: str) -> bool:
        text = speakable(text)
        if not self.ready or not text:
            return False
        body = {"model": "kokoro", "voice": self.cfg.tts_voice, "input": text, "response_format": "wav"}
        req = urllib.request.Request(self.cfg.tts_url.rstrip("/") + "/audio/speech", json.dumps(body).encode(),
                                     {"Content-Type": "application/json"})
        try:
            with urllib.request.urlopen(req, timeout=90) as r:
                audio = r.read()
        except (OSError, ValueError):
            return False
        folder = os.environ.get("XDG_RUNTIME_DIR") or "/tmp"
        path = Path(folder) / f"nexus-say-{uuid.uuid4().hex}.wav"
        path.write_bytes(audio)
        try:
            self.p = run.stream(["pw-play", str(path)])
            self.p.wait(timeout=180)
        except Exception:
            pass
        finally:
            self.p = None
            path.unlink(missing_ok=True)
        return True

    def stop(self) -> None:
        p = self.p
        if p:
            try:
                p.kill()
            except Exception:
                pass
