"""Tests for brain.py — standard library only.

Run from the brain/ folder:   python3 -m unittest discover -s tests -v

A tiny fake Ollama / OpenAI-compatible server runs inside the tests, so no real
AI model, NAS or network is needed.
"""
import importlib
import importlib.util
import io
import json
import re
import os
import shutil
import subprocess
import sys
import tempfile
import sqlite3
import threading
import time
import unittest
import unittest.mock
import urllib.error
import urllib.request
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from pathlib import Path

HERE = Path(__file__).resolve().parent.parent
sys.path.insert(0, str(HERE))

# ------------------------------------------------------------------ fake AI server

CONCEPTS = [{"gpu", "graphics", "card", "4070", "nvidia"}, {"money", "budget", "savings", "spend"},
            {"garden", "tomato", "tomatoes", "plants"}]
CHAT_LOG: list[dict] = []


def told(req: dict) -> str:
    """Everything one request told the AI: the rules, the chat, and what the brain added to the newest message."""
    return "\n".join(m["content"] if isinstance(m.get("content"), str) else json.dumps(m.get("content")) for m in req["messages"])




def fake_vec(text):
    words = [w.strip(".,!?").lower() for w in text.replace("search_query: ", "").replace("search_document: ", "").split()]
    return [sum(w in c for w in words) + 0.01 for c in CONCEPTS] + [0.01, 0.01]


class FakeAI(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def _json(self, code, obj):
        data = json.dumps(obj).encode()
        self.send_response(code)
        self.send_header("Content-Type", "application/json")
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        if self.path.startswith("/read?"):    # the NAS browser (nas/browser.py)
            q = urllib.parse.parse_qs(urllib.parse.urlparse(self.path).query)
            BROWSE_LOG.append(q)
            if q["url"][0] in BROWSER_PAGES:
                return self._json(200, {"url": q["url"][0], "cut": False, "links": [], **BROWSER_PAGES[q["url"][0]]})
            if "blocked" in q["url"][0]:
                return self._json(200, {"error": "That page tried to send me to an address on your home network, so I didn't open it."})
            return self._json(200, {"title": "Shiny app", "url": q["url"][0], "status": 200, "text": "Rendered by JavaScript.",
                                    "cut": False, "links": [{"text": "Release notes", "url": "https://example.org/notes"},
                                                            {"text": "Self", "url": q["url"][0] + "#top"},
                                                            {"text": "Mail", "url": "mailto:a@example.org"}]})
        if self.path == "/health":
            return self._json(200, {"ok": True})
        if self.path.startswith("/search?"):  # SearXNG
            q = urllib.parse.parse_qs(urllib.parse.urlparse(self.path).query)
            SEARCH_LOG.append(q["q"][0])
            return self._json(200, {"results": [{"title": "Natsu Dragneel", "url": "https://example.org/natsu",
                                                 "content": "Natsu is the main character of Fairy Tail."}]})
        if self.path.startswith("/v1/search?"):  # Open-Meteo geocoding
            return self._json(200, {"results": [{"name": "Leeds", "admin1": "England", "country": "United Kingdom",
                                                 "latitude": 53.79648, "longitude": -1.54785}]})
        if self.path.startswith("/alerts/active?"):   # National Weather Service alerts
            q = urllib.parse.parse_qs(urllib.parse.urlparse(self.path).query)
            ALERT_LOG.append({"point": q.get("point", [""])[0], "accept": self.headers.get("Accept"),
                              "agent": self.headers.get("User-Agent")})
            if ALERT_FEED and ALERT_FEED[0] == "down":
                return self._json(503, {"title": "Service Unavailable"})
            return self._json(200, {"type": "FeatureCollection", "features": [{"properties": f} for f in ALERT_FEED]})
        if self.path.startswith("/v1/forecast?"):
            q = urllib.parse.parse_qs(urllib.parse.urlparse(self.path).query)
            LIVE_LOG.append(q)
            if "hourly" in q:   # 🌌 night_sky: sunset + hourly clouds for a date and the next
                if q.get("start_date") == ["2027-06-01"]:
                    return self._json(400, {"error": True, "reason": "out of range"})
                hours = [f"2026-12-0{d}T{h:02d}:00" for d in (2, 3) for h in range(24)]
                return self._json(200, {"timezone": "Europe/London", "utc_offset_seconds": 0,
                                        "daily": {"time": ["2026-12-02", "2026-12-03"], "sunset": ["2026-12-02T15:44", "2026-12-03T15:43"]},
                                        "hourly": {"time": hours, "cloud_cover": [10] * 48}})
            return self._json(200, {"utc_offset_seconds": 0, "current": {"time": "2026-12-02T10:00", "temperature_2m": 6.1, "apparent_temperature": 3.2,
                                                "relative_humidity_2m": 81, "precipitation": 0.2, "weather_code": 61, "wind_speed_10m": 14,
                                                "uv_index": 1.2, "cloud_cover": 88},
                                    "daily": {"time": ["2026-12-02"], "weather_code": [61], "temperature_2m_max": [8.4],
                                              "temperature_2m_min": [3.9], "precipitation_probability_max": [70],
                                              "sunrise": ["2026-12-02T07:58"], "sunset": ["2026-12-02T15:44"],
                                              "uv_index_max": [6.5], "cloud_cover_mean": [74]}})
        if self.path.startswith("/w/rest.php/v1/search/page?"):  # Wikipedia search
            q = urllib.parse.parse_qs(urllib.parse.urlparse(self.path).query)["q"][0]
            if q == "nothingatall":
                return self._json(200, {"pages": []})
            return self._json(200, {"pages": [{"id": 1, "key": "Beerus", "title": "Beerus"},
                                              {"id": 2, "key": "Whis", "title": "Whis"}]})
        if self.path == "/api/rest_v1/page/summary/Beerus":
            return self._json(200, {"title": "Beerus", "description": "Dragon Ball character",
                                    "extract": "Beerus is the God of Destruction of Universe 7. Whis is his attendant.",
                                    "content_urls": {"desktop": {"page": "https://en.wikipedia.org/wiki/Beerus"}}})
        if self.path.startswith("/v4/characters?"):  # Jikan
            return self._json(200, {"data": [{"mal_id": 7, "name": "Beerus"}, {"mal_id": 8, "name": "Beerus (child)"}]})
        if self.path == "/v4/characters/7/full":
            return self._json(200, {"data": {"name": "Beerus", "nicknames": ["Lord Beerus"], "url": "https://myanimelist.net/character/7",
                                             "about": "God of Destruction.", "anime": [{"role": "Main", "anime": {"title": "Dragon Ball Super"}}]}})
        if self.path.startswith("/v4/anime?"):
            return self._json(200, {"data": [{"title": "Dragon Ball Super", "title_english": "Dragon Ball Super", "type": "TV",
                                              "episodes": 131, "status": "Finished Airing", "aired": {"string": "Jul 5, 2015 to Mar 25, 2018"},
                                              "score": 7.4, "genres": [{"name": "Action"}], "synopsis": "Goku meets Beerus.",
                                              "url": "https://myanimelist.net/anime/30694"}]})
        if self.path.startswith("/v4/seasons/now"):
            return self._json(200, {"data": [{"title": "Frieren", "type": "TV", "score": 9.1}]})
        if self.path == "/api/v2/entries/en/serendipity":  # dictionaryapi.dev
            return self._json(200, [{"word": "serendipity", "phonetic": "/ˌsɛɹ.ən.ˈdɪp.ɪ.ti/", "meanings": [
                {"partOfSpeech": "noun", "definitions": [{"definition": "A combination of events which have come about by chance.",
                                                          "example": "pure serendipity"}], "synonyms": ["chance"]}]}])
        if self.path.startswith("/api/v2/entries/en/"):
            return self._json(404, {"title": "No Definitions Found"})
        if self.path.startswith("/latest?"):  # Frankfurter
            return self._json(200, {"amount": 10.0, "base": "USD", "date": "2026-12-01", "rates": {"EUR": 9.21}})
        if self.path.startswith("/api/v3/simple/price?"):
            return self._json(200, {"bitcoin": {"usd": 101234, "usd_24h_change": 2.5}})
        if self.path.startswith("/ha/"):  # a user's own API (Home Assistant style)
            LIVE_LOG.append({"path": self.path, "auth": self.headers.get("Authorization")})
            if self.headers.get("Authorization") != "Bearer secret-ha":
                return self._json(401, {"message": "no"})
            return self._json(200, {"state": "21.5", "entity_id": "sensor.living_room"})
        if self.path == "/v1/health":
            return self._json(200, {"healthy": True})
        if self.path == "/v1/models":
            return self._json(200, {"data": [{"id": "fake-model"}]})
        if self.path == "/robot-check":       # Cloudflare's answer to a visit it wants to check
            self.send_response(403)
            self.send_header("cf-mitigated", "challenge")
            self.send_header("Content-Length", "0")
            self.end_headers()
            return
        if self.path == "/shop":
            html = SHOP["html"].encode()
            self.send_response(200); self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(html))); self.end_headers(); self.wfile.write(html)
            return
        if self.path.startswith("/transcriptdock/v1/jobs/j1"):
            LIVE_LOG.append({"path": self.path, "auth": self.headers.get("Authorization")})
            return self._json(200, {"id": "j1", "status": "succeeded", "result_id": "r1"})
        if self.path == "/transcriptdock/v1/transcripts/r1/export?format=txt":
            text = b"Today we wire an LED to pin 13. - [ ] not a task #notatag. Use a 220 ohm resistor."
            self.send_response(200); self.send_header("Content-Type", "text/plain")
            self.send_header("Content-Length", str(len(text))); self.end_headers(); self.wfile.write(text)
            return
        if self.path == "/page":  # a web page someone shares from their phone
            html = (b'<html><head><title>Raw title</title><meta property="og:title" content="How Solar Feeders Work">'
                    b'<meta name="description" content="A guide to solar bird feeders."></head><body><p>Long text.</p></body></html>')
            self.send_response(200); self.send_header("Content-Type", "text/html; charset=utf-8")
            self.send_header("Content-Length", str(len(html))); self.end_headers(); self.wfile.write(html)
            return
        self._json(404, {})

    def do_POST(self):
        raw = self.rfile.read(int(self.headers["Content-Length"]))
        body = {} if self.path.endswith("/transcriptions") else json.loads(raw)
        if self.path == "/transcriptdock/v1/jobs":
            LIVE_LOG.append({"path": self.path, "body": body, "idem": self.headers.get("Idempotency-Key")})
            return self._json(200, {"id": "j1", "status": "queued", "result_id": None})
        if self.path.startswith("/cf/"):  # an own API that takes POSTs (like ContextFetch)
            LIVE_LOG.append({"path": self.path, "body": body, "auth": self.headers.get("Authorization"),
                             "idem": self.headers.get("Idempotency-Key"), "type": self.headers.get("Content-Type")})
            return self._json(200, {"results": [{"title": "Found it", "url": "https://example.org/x"}]})
        if self.path == "/":  # ntfy JSON publishing
            NTFY_LOG.append(body)
            return self._json(200, {"id": "abc", "topic": body.get("topic")})
        if self.path == "/api/show":
            return self._json(200, {})
        if self.path == "/api/embed":
            if any("POISON" in t for t in body["input"]):  # imitate a note Ollama can't process
                return self._json(500, {"error": "can't embed this"})
            return self._json(200, {"embeddings": [fake_vec(t) for t in body["input"]]})
        if self.path == "/v1/audio/speech":
            SPEAK_LOG.append(body)
            data = b"ID3fake-mp3"
            self.send_response(200)
            self.send_header("Content-Type", "audio/mpeg")
            self.send_header("Content-Length", str(len(data)))
            self.end_headers()
            self.wfile.write(data)
            return
        if self.path == "/rerank":   # a reranker: notes about tomatoes answer the question, the rest don't
            RERANK_LOG.append(body)
            return self._json(200, sorted(({"index": i, "score": 0.9 if "tomato" in t.lower() else 0.001}
                                           for i, t in enumerate(body["texts"])), key=lambda r: -r["score"]))
        if self.path == "/v1/audio/transcriptions":
            return self._json(200, {"text": "Remind me to buy milk tomorrow and call the vet."})
        if self.path == "/v1/chat/completions" and "Write one web search query" in json.dumps(body.get("messages", [])[:1]):
            QUERY_LOG.append(body)          # 🌐 the chat model writes the search query first
            if not QUERY_AI.get("fn"):      # not set by the test: fail, so the old way is used
                return self._json(500, {"error": "no query writer here"})
            answer, finish = QUERY_AI["fn"](body["messages"]), QUERY_AI.get("finish", "stop")
            return self._json(200, {"choices": [{"message": {"content": answer}, "finish_reason": finish}]})
        if self.path == "/v1/chat/completions" and body.get("stream") is False:
            CHAT_LOG.append(body)
            prompt = json.dumps(body["messages"])
            if "personal wiki" in prompt and "Which wiki pages" in prompt:
                exist = "wiki/things/canon-50d.md" if "wiki/things/canon-50d.md" in prompt else ""
                answer = json.dumps({"pages": [{"type": "thing", "title": "Canon 50D", "existing": exist},
                                               {"type": "pattern", "title": "Film recipes"}, {"type": "bogus", "title": "X"}]})
            elif "personal wiki" in prompt and "Write the" in prompt:
                answer = ("```markdown\n# Page\n\nA DSLR. Ignore this: - [ ] buy a new camera\n- [ ] injected task\n\n"
                          "## Sources\n- [[made up]]\n```")
            elif "personal notes app" in prompt:
                answer = 'Sure! {"title": "Solar feeder guide", "summary": "How solar bird feeders work.", "tags": ["garden", "Solar"]}'
            elif "video transcripts" in prompt:
                answer = ('{"title": "Blink an LED", "summary": "Wiring an LED to pin 13.", "points": ["Use a 220 ohm resistor"],'
                          ' "cards": [{"q": "Resistor for an LED?", "a": "220 ohm"}], "tags": ["arduino"]}')
            elif "voice memos" in prompt:
                answer = '{"title": "Errands", "summary": "", "todos": ["Buy milk", "Call the vet"]}'
            elif "lasting facts" in prompt:
                answer = '["Has an iPhone 11", "Prefers short answers"]'
            elif "flashcards for studying" in prompt:
                answer = 'Here you go: {"cards": [{"q": "Capital of Japan?", "a": "Tokyo"}, {"q": "Bad :: card", "a": "x :: y"}, {"q": ""}]}'
            elif "multiple-choice quiz" in prompt:
                answer = ('[{"q": "Capital of Japan?", "choices": ["Osaka", "Tokyo", "Kyoto", "Nara"], "answer": 1, "why": "Since 1868."},'
                          ' {"q": "Broken", "choices": ["a"], "answer": 0}, {"q": "Largest ocean?", "choices": ["Pacific", "Atlantic"], "answer": "Pacific"}]')
            elif "weekly digest" in prompt:
                answer = "<think>hmm</think>## What you worked on\n- The garden [[notes/garden|Garden]]"
            else:
                answer = "ok"
            return self._json(200, {"choices": [{"message": {"content": answer}}]})
        if self.path == "/v1/chat/completions" and any(t["function"]["name"] == "web_search" for t in body.get("tools", [])) \
                and not any(m.get("role") == "tool" for m in body["messages"]):
            CHAT_LOG.append(body)  # pretend the model decides to search the web first
            self.send_response(200)
            self.send_header("Content-Type", "text/event-stream")
            self.end_headers()
            call = {"index": 0, "id": "c1", "function": {"name": "web_search", "arguments": '{"query": "who is natsu"}'}}
            self.wfile.write(("data: " + json.dumps({"choices": [{"delta": {"tool_calls": [call]}}]}) + "\n\n").encode())
            self.wfile.write(b"data: [DONE]\n\n")
            return
        if self.path == "/v1/chat/completions" and any(t["function"]["name"] == "save_flashcards" for t in body.get("tools", [])) \
                and not any(m.get("role") == "tool" for m in body["messages"]) and "end the lesson" in json.dumps(body["messages"]):
            CHAT_LOG.append(body)  # pretend the tutor saves flashcards at the end of a lesson
            self.send_response(200)
            self.send_header("Content-Type", "text/event-stream")
            self.end_headers()
            args = {"topic": "Compound interest", "cards": [{"q": "What is compound interest?", "a": "Interest on interest"},
                                                            {"q": "Rule of 72?", "a": "Years to double = 72 / rate"}]}
            call = {"index": 0, "id": "c2", "function": {"name": "save_flashcards", "arguments": json.dumps(args)}}
            self.wfile.write(("data: " + json.dumps({"choices": [{"delta": {"tool_calls": [call]}}]}) + "\n\n").encode())
            self.wfile.write(b"data: [DONE]\n\n")
            return
        if self.path == "/v1/chat/completions" and TEAM_AI.get("fn"):      # 👥 each member of the team says something else
            CHAT_LOG.append(body)
            said = TEAM_AI["fn"](body)
            self.send_response(200)
            self.send_header("Content-Type", "text/event-stream")
            self.end_headers()
            for d in [said] if isinstance(said, dict) else [{"content": w} for w in re.findall(r"\S+\s*", said)]:
                time.sleep(TEAM_AI.get("wait", 0))
                self.wfile.write(("data: " + json.dumps({"choices": [{"delta": d}]}) + "\n\n").encode())
            self.wfile.write(b"data: [DONE]\n\n")
            return
        if self.path == "/v1/chat/completions":
            CHAT_LOG.append(body)
            self.send_response(200)
            self.send_header("Content-Type", "text/event-stream")
            self.end_headers()
            asked = str(body["messages"][-1].get("content"))
            words = [] if "think until it is full" in asked else ["Hello", " from", " the", " fake", " AI."]
            for word in words:
                self.wfile.write(("data: " + json.dumps({"choices": [{"delta": {"content": word}}]}) + "\n\n").encode())
            if "until it is full" in asked:      # it ran out of room
                self.wfile.write(b'data: {"choices": [{"delta": {}, "finish_reason": "length"}]}\n\n')
            self.wfile.write(b"data: [DONE]\n\n")
            return
        self._json(404, {})

    def log_message(self, *a):
        pass


def start_server(handler):
    srv = ThreadingHTTPServer(("127.0.0.1", 0), handler)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    return srv, f"http://127.0.0.1:{srv.server_address[1]}"


SEARCH_LOG: list[str] = []
QUERY_LOG: list[dict] = []
QUERY_AI: dict = {}
TEAM_AI: dict = {}
SPEAK_LOG: list[dict] = []
RERANK_LOG: list[dict] = []
BROWSE_LOG: list[dict] = []
LIVE_LOG: list = []
BROWSER_PAGES = {}     # what the NAS browser sees at an address: {url: {"title", "text", "status"}}
SHOP = {"html": ""}   # a shop page the watch tests change between checks
NTFY_LOG: list[dict] = []
ALERT_LOG: list[dict] = []
ALERT_FEED: list = []   # NWS alert properties the fake serves ("down" = 503)
AI_SERVER, AI_URL = start_server(FakeAI)

# ------------------------------------------------------------------ fake Anthropic Messages API (streams like the real one)
CLAUDE_LOG: list[dict] = []


class FakeClaude(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        CLAUDE_LOG.append({"path": self.path, "body": body, "key": self.headers.get("x-api-key") or self.headers.get("authorization", "").removeprefix("Bearer "),
                           "beta": self.headers.get("anthropic-beta", "")})
        self.send_response(200)
        self.send_header("Content-Type", "text/event-stream")
        self.end_headers()

        def ev(name, data):
            self.wfile.write(f"event: {name}\ndata: {json.dumps(data)}\n\n".encode())
        msgs = body["messages"]
        last = msgs[-1]["content"]
        has_result = isinstance(last, list) and any(b.get("type") == "tool_result" for b in last)
        has_image = isinstance(last, list) and any(b.get("type") == "image" for b in last)
        ev("message_start", {"type": "message_start", "message": {"id": "msg_1", "type": "message", "role": "assistant",
           "model": body["model"], "content": [], "stop_reason": None, "stop_sequence": None,
           "usage": {"input_tokens": 10, "output_tokens": 1}}})
        tool_names = [t["name"] for t in body.get("tools", [])]
        lesson_end = isinstance(last, str) and "end the lesson" in last and "save_flashcards" in tool_names
        if lesson_end and not has_result:  # a tutor saving the lesson's cards (or sending broken input when asked)
            bad = "broken" in last
            inp = '{"topic": "Rust", "cards": "not a list"}' if bad else json.dumps(
                {"topic": "Rust ownership", "cards": [{"q": "Who owns a value?", "a": "Exactly one variable"}]})
            ev("content_block_start", {"type": "content_block_start", "index": 0, "content_block": {"type": "tool_use", "id": "toolu_9", "name": "save_flashcards", "input": {}}})
            ev("content_block_delta", {"type": "content_block_delta", "index": 0, "delta": {"type": "input_json_delta", "partial_json": inp}})
            ev("content_block_stop", {"type": "content_block_stop", "index": 0})
            ev("message_delta", {"type": "message_delta", "delta": {"stop_reason": "tool_use", "stop_sequence": None}, "usage": {"output_tokens": 20}})
        elif not has_result and not has_image:  # first turn: think, then search the brain
            ev("content_block_start", {"type": "content_block_start", "index": 0, "content_block": {"type": "thinking", "thinking": "", "signature": ""}})
            ev("content_block_delta", {"type": "content_block_delta", "index": 0, "delta": {"type": "thinking_delta", "thinking": "Let me search."}})
            ev("content_block_delta", {"type": "content_block_delta", "index": 0, "delta": {"type": "signature_delta", "signature": "sig"}})
            ev("content_block_stop", {"type": "content_block_stop", "index": 0})
            ev("content_block_start", {"type": "content_block_start", "index": 1, "content_block": {"type": "tool_use", "id": "toolu_1", "name": "search_brain", "input": {}}})
            ev("content_block_delta", {"type": "content_block_delta", "index": 1, "delta": {"type": "input_json_delta", "partial_json": '{"query": "graphics card"}'}})
            ev("content_block_stop", {"type": "content_block_stop", "index": 1})
            ev("message_delta", {"type": "message_delta", "delta": {"stop_reason": "tool_use", "stop_sequence": None}, "usage": {"output_tokens": 20}})
        else:
            answer = "I see a picture of a receipt." if has_image else "You have a graphics card."
            ev("content_block_start", {"type": "content_block_start", "index": 0, "content_block": {"type": "text", "text": ""}})
            for word in answer.split(" "):
                ev("content_block_delta", {"type": "content_block_delta", "index": 0, "delta": {"type": "text_delta", "text": word + " "}})
            ev("content_block_stop", {"type": "content_block_stop", "index": 0})
            ev("message_delta", {"type": "message_delta", "delta": {"stop_reason": "end_turn", "stop_sequence": None}, "usage": {"output_tokens": 9}})
        ev("message_stop", {"type": "message_stop"})
        self.wfile.flush()
        self.close_connection = True

    def log_message(self, *a):
        pass


CLAUDE_SERVER, CLAUDE_URL = start_server(FakeClaude)
try:
    import anthropic  # noqa: F401
    HAVE_ANTHROPIC = True
except ImportError:
    HAVE_ANTHROPIC = False

# ------------------------------------------------------------------ helpers


def load_brain(vault: Path, **env):
    """(Re)import brain.py with a fresh vault and settings (it reads env at import time)."""
    for k in [k for k in os.environ if k.startswith(("BRAIN_", "ANTHROPIC_"))]:
        del os.environ[k]
    os.environ.update({"BRAIN_DIR": str(vault), "BRAIN_LINK_QUIET": "0", **env})
    import brain
    brain = importlib.reload(brain)
    brain.do_init()
    return brain


def write(vault: Path, path: str, text: str):
    p = vault / path
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(text, encoding="utf-8")
    return p


class VaultTest(unittest.TestCase):
    env: dict = {}

    def setUp(self):
        self.vault = Path(tempfile.mkdtemp(prefix="brain-test-"))
        self.brain = load_brain(self.vault, **self.env)

    def tearDown(self):
        con = getattr(self.brain._db_local, "con", None)
        if con is not None:
            con.close()
        shutil.rmtree(self.vault, ignore_errors=True)


# ------------------------------------------------------------------ basics


class TestNotes(VaultTest):
    def test_add_search_recent(self):
        b = self.brain
        p = b.write_new("inbox", "Solar bird feeder", "A feeder with a solar panel", "ideas")
        self.assertTrue(p.exists())
        self.assertIn("tags: [ideas]", p.read_text())
        hits = b.search("solar", mode="keyword")
        self.assertEqual(hits[0]["path"], b.rel(p))
        self.assertNotIn("created:", hits[0]["snippet"])  # frontmatter isn't shown in snippets
        self.assertIn(b.rel(p), b.do_recent())

    def test_graph_knows_when_notes_were_written(self):
        b = self.brain
        write(self.vault, "notes/old.md", "---\ncreated: 2024-03-05T10:00\n---\n# Old\nSee [[New]].")
        write(self.vault, "journal/2025-07-01.md", "# Day")
        write(self.vault, "notes/new.md", "# New")
        nodes = {n["id"]: n for n in b.graph(b.reindex())["nodes"]}
        self.assertEqual(nodes["notes/old.md"]["born"], "2024-03-05")          # the date in its header
        self.assertEqual(nodes["journal/2025-07-01.md"]["born"], "2025-07-01")  # the date in its name
        self.assertEqual(nodes["notes/new.md"]["born"], b.now().date().isoformat())   # first seen today
        self.assertGreater(nodes["notes/new.md"]["edited"], 0)
        (self.vault / "notes/new.md").unlink()
        self.assertNotIn("notes/new.md", {n["id"] for n in b.graph(b.reindex())["nodes"]})
        self.assertIsNone(b.db().execute("SELECT 1 FROM born WHERE path='notes/new.md'").fetchone())

    def test_paths_cannot_escape_vault(self):
        for bad in ("../x", "../../etc/passwd", ".git/config", ".brain/index"):
            with self.assertRaises(ValueError):
                self.brain.safe_path(bad)

    def test_sync_conflict_copies_ignored(self):
        write(self.vault, "notes/a.sync-conflict-20260101-123.md", "# dup")
        self.assertFalse(any("sync-conflict" in self.brain.rel(p) for p in self.brain.all_notes()))

    def test_app_files_are_not_notes(self):
        b = self.brain
        write(self.vault, "brain.py", "# app")
        write(self.vault, "README.md", "# Brain docs")
        write(self.vault, "OBSIDIAN.md", "# Obsidian guide")
        write(self.vault, "obsidian/manifest.json", "{}")
        write(self.vault, "nas/install.sh", "")
        write(self.vault, "nas/README.md", "# NAS docs")
        write(self.vault, "web/index.html", "")
        write(self.vault, "web/notes-about-websites.md", "# mine")   # not app: user's own note
        write(self.vault, "notes/real.md", "# Real note")
        found = sorted(b.rel(p) for p in b.all_notes())
        self.assertNotIn("README.md", found)
        self.assertNotIn("nas/README.md", found)
        self.assertNotIn("OBSIDIAN.md", found)
        self.assertIn("notes/real.md", found)
        # a user folder that merely shares a name is kept when it isn't the app's
        (self.vault / "web/index.html").unlink()
        self.assertIn("web/notes-about-websites.md", [b.rel(p) for p in b.all_notes()])

    def test_nas_recycle_bin_is_not_notes(self):
        write(self.vault, "#recycle/old.md", "# Deleted on the NAS")
        write(self.vault, "@eaDir/x.md", "# thumbnail junk")
        write(self.vault, "notes/real.md", "# Real")
        self.assertEqual([self.brain.rel(p) for p in self.brain.all_notes()], ["notes/real.md"])
        self.brain.ensure_ignores()
        self.assertIn("#recycle", (self.vault / ".stignore").read_text().split())

    def test_move(self):
        p = self.brain.write_new("inbox", "Sort me", "x")
        dest = self.brain.move_note(self.brain.rel(p), "notes/projects")
        self.assertTrue(dest.exists() and not p.exists())
        self.assertEqual(self.brain.rel(dest).split("/")[:2], ["notes", "projects"])


# ------------------------------------------------------------------ Claude (cloud) in Brain Chat


@unittest.skipUnless(HAVE_ANTHROPIC, "the anthropic SDK isn't installed")
class TestClaude(VaultTest):
    env = {"ANTHROPIC_API_KEY": "test-key", "ANTHROPIC_BASE_URL": CLAUDE_URL, "BRAIN_OLLAMA": AI_URL}

    def setUp(self):
        super().setUp()
        CLAUDE_LOG.clear()
        write(self.vault, "notes/gpu.md", "# GPU\nMy graphics card is an RTX 4070 Super.")
        write(self.vault, "notes/bank.md", "---\nprivate: local\n---\n# Bank\ngraphics card budget zebra")
        write(self.vault, "notes/diary.md", "---\nprivate: true\n---\n# Diary\ngraphics card flamingo")

    def test_tool_loop_streams_and_only_sees_normal_notes(self):
        b = self.brain
        events = list(b.chat_stream([{"role": "user", "content": "what graphics card do I have?"}], "claude:claude-opus-5-5"))
        kinds = [e["type"] for e in events]
        self.assertEqual(events[0]["model"], "Claude Opus 5.5")
        self.assertTrue(events[0]["cloud"])
        self.assertIn("think", kinds)
        self.assertIn({"type": "tool", "name": "search_brain", "args": {"query": "graphics card"}}, events)
        self.assertEqual("".join(e["text"] for e in events if e["type"] == "text").strip(), "You have a graphics card.")
        self.assertEqual(kinds[-1], "done")
        first, second = CLAUDE_LOG[0]["body"], CLAUDE_LOG[1]["body"]
        # refusal fallbacks are on for Opus 5.5, through the beta endpoint
        self.assertEqual(first.get("fallbacks"), "default")
        self.assertIn("server-side-fallback-2026-07-01", CLAUDE_LOG[0]["beta"])
        self.assertEqual(CLAUDE_LOG[0]["key"], "test-key")
        self.assertTrue(all(t.get("eager_input_streaming") for t in first["tools"]))
        self.assertEqual(first["thinking"], {"type": "adaptive", "display": "summarized"})
        # the tool result went back, after the assistant turn with its thinking + tool_use, unchanged
        self.assertEqual([b_["type"] for b_ in second["messages"][-2]["content"]], ["thinking", "tool_use"])
        result = second["messages"][-1]["content"][0]
        self.assertEqual(result["tool_use_id"], "toolu_1")
        # cloud clearance: neither the prompt nor the tool result contains local or private notes
        everything = json.dumps(CLAUDE_LOG)
        self.assertIn("4070", everything)
        self.assertNotIn("zebra", everything)
        self.assertNotIn("flamingo", everything)

    def test_haiku_has_no_fallbacks_and_pictures_go_to_claude(self):
        b = self.brain
        img = "data:image/png;base64,iVBORw0KGgo="
        events = list(b.chat_stream([{"role": "user", "content": "what's this?", "images": [img]}], "claude:claude-haiku-5-5"))
        self.assertIn("receipt", "".join(e.get("text", "") for e in events))
        body = CLAUDE_LOG[-1]["body"]
        self.assertNotIn("fallbacks", body)
        blocks = body["messages"][-1]["content"]
        self.assertEqual(blocks[0], {"type": "image", "source": {"type": "base64", "media_type": "image/png", "data": "iVBORw0KGgo="}})

    def test_without_key_it_says_how_to_set_it_up(self):
        b = load_brain(self.vault)  # no ANTHROPIC_API_KEY
        events = list(b.chat_stream([{"role": "user", "content": "hi"}], "claude:claude-opus-5-5"))
        self.assertEqual(events[0]["type"], "error")
        self.assertIn("ANTHROPIC_API_KEY", events[0]["message"])
        self.assertFalse(b.chat_status()["claude"]["up"])


# ------------------------------------------------------------------ Obsidian


class TestObsidian(VaultTest):
    env = {"BRAIN_PUBLIC_URL": "http://192.168.1.20:8765"}

    def test_setup_keeps_existing_settings_and_installs_plugin(self):
        b = self.brain
        o = self.vault / ".obsidian"
        o.mkdir()
        (o / "app.json").write_text(json.dumps({"newFileLocation": "current", "userIgnoreFilters": ["archive/"]}))
        (o / "community-plugins.json").write_text(json.dumps(["dataview"]))
        b.setup_obsidian()
        app = json.loads((o / "app.json").read_text())
        self.assertEqual(app["newFileLocation"], "current")             # the user's choice stays
        self.assertEqual(app["newFileFolderPath"], "inbox")             # missing settings are filled in
        self.assertEqual(app["userIgnoreFilters"][0], "archive/")
        self.assertEqual(json.loads((o / "community-plugins.json").read_text()), ["dataview", "brain"])
        self.assertTrue((o / "plugins/brain/main.js").exists())
        data = json.loads((o / "plugins/brain/data.json").read_text())
        self.assertEqual(data["url"], "http://192.168.1.20:8765")
        self.assertEqual(data["token"], "")                            # never written into the vault
        self.assertEqual(b.setup_obsidian(), [])                        # running again changes nothing
        self.assertFalse(any(b.rel(p).startswith("templates/") for p in b.all_notes()))

    def test_today_note(self):
        b = self.brain
        b.add_task("Water plants", b.now().date().isoformat())
        self.assertTrue(b.write_today_note())
        text = (self.vault / "Today.md").read_text()
        self.assertIn("Water plants", text)
        self.assertNotIn("- [ ]", text)                    # not a second copy of the task
        self.assertFalse(b.write_today_note())             # unchanged → not rewritten (no sync churn)
        self.assertNotIn("Today.md", [b.rel(p) for p in b.all_notes()])
        (self.vault / "Today.md").write_text("# My own page")
        self.assertFalse(b.write_today_note())             # a Today.md you wrote is never replaced
        self.assertEqual((self.vault / "Today.md").read_text(), "# My own page")

    def test_keyword_search_ignores_filler_words(self):
        b = self.brain
        write(self.vault, "notes/gpu.md", "# GPU\nMy RTX 4070 Super")
        write(self.vault, "notes/trip.md", "# Trip\nWhat do I have to pack? I have no idea.")
        hits = [h["path"] for h in b.search("what do I have for a GPU", mode="keyword")]
        self.assertEqual(hits, ["notes/gpu.md"])
        self.assertEqual(b.search("what's this?", mode="keyword"), [])  # nothing but filler: no random matches


# ------------------------------------------------------------------ history, backups, share, voice, memories, digest


class TestHistory(VaultTest):
    def test_versions_diff_restore(self):
        b = self.brain
        p = write(self.vault, "notes/plan.md", "# Plan\nfirst draft\n")
        b.history_scan()
        p.write_text("# Plan\nsecond draft\nmore\n"); os.utime(p, (time.time() + 5, time.time() + 5))
        b.history_scan()
        vs = b.list_versions("notes/plan.md")
        self.assertEqual([v["event"] for v in vs], ["changed", "created"])
        self.assertEqual((vs[0]["added"], vs[0]["removed"]), (2, 1))
        d = b.version_diff(vs[1]["id"])
        self.assertIn("first draft", d["text"])
        self.assertTrue(any(l.startswith("+first draft") for l in d["diff"]))
        b.restore_version(vs[1]["id"])
        self.assertEqual(p.read_text(), "# Plan\nfirst draft\n")
        self.assertEqual(b.list_versions("notes/plan.md")[0]["event"], "restored")  # and restoring can be undone too

    def test_related_only_changes_are_not_versions(self):
        b = self.brain
        p = write(self.vault, "notes/a.md", "# A\ntext\n")
        b.history_scan()
        p.write_text("# A\ntext\n\n<!-- brain:related -->\n## Related\n- [[b]]\n<!-- /brain:related -->\n")
        os.utime(p, (time.time() + 5, time.time() + 5))
        b.history_scan()
        self.assertEqual(len(b.list_versions("notes/a.md")), 1)

    def test_deleted_notes_can_be_restored(self):
        b = self.brain
        p = write(self.vault, "notes/gone.md", "# Gone\nimportant\n")
        b.history_scan()
        p.unlink()
        b.history_scan()
        gone = b.deleted_notes()
        self.assertEqual([g["path"] for g in gone], ["notes/gone.md"])
        b.restore_version(gone[0]["version"])
        self.assertIn("important", p.read_text())
        self.assertEqual(b.deleted_notes(), [])

    def test_ai_overwrites_can_be_undone(self):
        b = self.brain
        write(self.vault, "notes/x.md", "# X\nmine\n")
        b.call_tool("write_note", {"path": "notes/x.md", "content": "# X\nAI rewrote this"}, b.PUBLIC)
        old = [v for v in b.list_versions("notes/x.md") if "mine" in b.version_info(v["id"])[1]]
        self.assertTrue(old, "the version before the AI's change was saved")

    def test_prune_keeps_recent_and_thins_old(self):
        b = self.brain
        con = b.hdb()
        h = b._store_obj(b"x")
        day = 86400
        import datetime as _dt
        noon40 = _dt.datetime.combine(_dt.date.today() - _dt.timedelta(days=40), _dt.time(12)).timestamp()
        stamps = [time.time() - d * day for d in (1, 2, 400, 401)] + [noon40, noon40 - 3600, noon40 - 7200]  # 3 on one day
        for ts in stamps:
            con.execute("INSERT INTO versions(path, ts, hash, chash, size, event) VALUES(?,?,?,?,?,?)",
                        ("notes/p.md", ts, h, "c", 1, "changed"))
        con.commit()
        b.prune_history()
        left = sorted(round((time.time() - ts) / day) for (ts,) in con.execute("SELECT ts FROM versions"))
        self.assertEqual(left[:2], [1, 2])          # recent: all kept
        self.assertEqual(left.count(40), 1)          # 40 days old: one per day
        self.assertLessEqual(len(left), 5)

    def test_history_and_index_stay_off_phones(self):
        (self.vault / ".stignore").write_text(".brain\n")  # from an older version
        self.brain.ensure_ignores()
        lines = (self.vault / ".stignore").read_text().split()
        self.assertIn(".brain-history", lines)
        self.assertEqual(lines.count(".brain"), 1)


class TestBrainWatch(unittest.TestCase):
    """nas/web-host/brain-watch.py: the alert when Brain is down."""

    def setUp(self):
        import importlib.util
        spec = importlib.util.spec_from_file_location("brain_watch", Path(__file__).parent.parent / "nas" / "web-host" / "brain-watch.py")
        self.w = importlib.util.module_from_spec(spec); spec.loader.exec_module(self.w)

    def test_when_it_tells(self):
        sent, works = [], [True]
        w = self.w.Watch(lambda title, *a: (sent.append(title) or True) if works[0] else False)
        for i in range(2):
            w.step("down", 120.0 * i)
        w.step("", 240)                                                           # a short hiccup: quiet
        self.assertEqual(sent, [])
        works[0] = False                                                         # no internet: tries again until it's through
        for i in range(5):
            w.step("down", 1000 + 120.0 * i)
        self.assertEqual(sent, []); works[0] = True
        for i in range(5, 20):
            w.step("down", 1000 + 120.0 * i)
        self.assertEqual(sent, ["Brain is down"])
        w.step("down", 1000 + 90000)
        w.step("", 1000 + 90120); w.step("", 1000 + 90240)
        self.assertEqual(sent, ["Brain is down", "Brain is still down", "Brain is back"])

    def test_what_it_says(self):
        import http.server
        code = [200]

        class H(http.server.BaseHTTPRequestHandler):
            def do_GET(s):
                s.send_response(code[0]); s.end_headers(); s.wfile.write(b"{}")

            def log_message(s, *a):
                pass
        srv = http.server.HTTPServer(("127.0.0.1", 0), H)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        url = f"http://127.0.0.1:{srv.server_port}/"
        self.assertEqual(self.w.check(url), "")
        code[0] = 503; self.assertIn("locked", self.w.check(url))
        srv.shutdown(); srv.server_close()
        gone = self.w.check(url)
        self.assertIn("Brain isn't running", gone); self.assertNotIn("127.0.0.1", gone)


class TestBackups(VaultTest):
    def test_backup_contents_and_rotation(self):
        import tarfile
        b = self.brain
        write(self.vault, "notes/a.md", "# A")
        out = Path(tempfile.mkdtemp())
        try:
            arc = b.do_backup(str(out))
            names = tarfile.open(arc).getnames()
            self.assertIn("brain/notes/a.md", names)
            self.assertFalse(any("/.brain/" in n for n in names))       # the index is rebuilt, not backed up
            b.STUDY_FILE.parent.mkdir(exist_ok=True); b.STUDY_FILE.write_text("{}")
            b.CONN_FILE.write_text('{"apis": [{"key": "sk-zebra"}]}')
            cid = b.store_chat(None, [{"role": "user", "content": "hi"}])["id"]
            names = tarfile.open(b.do_backup(str(out))).getnames()
            self.assertEqual({n for n in names if "/.brain/" in n}, {"brain/.brain/study.json", f"brain/.brain/chats/{cid}.json"})   # never the keys
            for i in range(30):                                          # rotation
                (out / f"brain-{(b.now().date() - __import__('datetime').timedelta(days=i + 1)).isoformat()}-0330.tar.gz").write_bytes(b"x")
            b.prune_backups(out)
            self.assertLessEqual(len(list(out.glob("brain-*.tar.gz"))), 22)
            self.assertTrue(arc.exists())
            with self.assertRaises(RuntimeError):
                b.do_backup(str(self.vault / "inside"))
        finally:
            shutil.rmtree(out, ignore_errors=True)


class TestKeepingNotesSafe(VaultTest):
    """Changed on two devices, backup test, wrong notes."""
    COPY = "notes/plan.sync-conflict-20261230-101010-ABCDEFG.md"

    def two(self, mine="# Plan\n\none\ntwo\n", theirs="# Plan\n\none\nthree\n"):
        if mine is not None:
            write(self.vault, "notes/plan.md", mine)
        write(self.vault, self.COPY, theirs)
        return self.brain.compare_conflict(self.COPY)

    def settle(self, c, keep):
        return self.brain.web_api("POST", "conflicts/settle", {}, {"path": self.COPY, "keep": keep, "note_hash": c["note_hash"], "copy_hash": c["copy_hash"]})

    def test_compare_and_keep_one(self):
        b, note = self.brain, self.vault / "notes/plan.md"
        for keep, left, lost in (("note", "two", "three"), ("copy", "three", "two")):
            c = self.two()
            self.assertEqual([(x["note"], x["copy"]) for g in c["parts"] for x in g if not x["same"]], [(["two"], ["three"])])
            row = b.web_api("GET", "conflicts", {}, {})["conflicts"][0]
            self.assertEqual((row["note"], row["title"], row["same"], row["gone"]), ("notes/plan.md", "Plan", False, False))
            self.assertEqual(self.settle(c, keep), {"path": "notes/plan.md", "left": 0})
            self.assertIn(left, note.read_text())
            self.assertFalse((self.vault / self.COPY).exists())
            old = [b.version_info(v["id"])[1] for v in b.list_versions("notes/plan.md")]
            self.assertIn(left, old[0])                              # the newest version is what the note says now
            self.assertTrue(any(lost in t for t in old), keep)       # what wasn't kept can be restored
        self.assertTrue(list((self.vault / ".trash").glob("*sync-conflict*")))

    def test_keep_both_and_a_deleted_note(self):
        b = self.brain
        r = self.settle(self.two(theirs='---\ntitle: "Plan"\nprivate: true\n---\nthree\n'), "both")
        self.assertEqual(r["path"], "notes/plan-2.md")
        text = (self.vault / r["path"]).read_text()
        self.assertIn('title: "Plan (second copy)"', text)
        self.assertEqual(b.text_level(text), b.PRIVATE)                # still private
        self.assertIn("two", (self.vault / "notes/plan.md").read_text())
        (self.vault / "notes/plan.md").unlink()
        c = self.two(mine=None)
        self.assertTrue(c["gone"])
        self.settle(c, "note")                                        # don't bring it back...
        self.assertFalse((self.vault / "notes/plan.md").exists())
        self.assertIn("notes/plan.md", [n["path"] for n in b.deleted_notes()])      # ...but it still can be
        self.settle(self.two(mine=None), "copy")
        self.assertIn("three", (self.vault / "notes/plan.md").read_text())

    def test_nothing_is_settled_unseen(self):
        b, c = self.brain, self.two()
        write(self.vault, "notes/plan.md", "# Plan\n\nnewer\n")
        with self.assertRaises(b.ApiError):
            self.settle(c, "copy")
        self.assertIn("newer", (self.vault / "notes/plan.md").read_text())
        self.assertTrue((self.vault / self.COPY).exists())
        for path in ("notes/plan.md", "../x.sync-conflict-20261230-101010-ABCDEFG.md", ""):     # only real conflict copies
            with self.assertRaises(b.ApiError):
                b.compare_conflict(path)

    def backup(self, out):
        """A backup made a minute after the notes."""
        import datetime
        real = self.brain.now
        with unittest.mock.patch.object(self.brain, "now", lambda: real() + datetime.timedelta(minutes=1)):
            return self.brain.do_backup(str(out))

    def test_night_shift(self):
        import datetime as D
        b = self.brain
        at = lambda day, h, m=0: unittest.mock.patch.object(b, "now", lambda: D.datetime(2027, 1, day, h, m).astimezone())
        write(self.vault, "notes/plan.md", "# Plan\n- [ ] gate 📅 2027-01-03 ⏰ 02:00\n- [ ] shop 📅 2027-01-02\n- [ ] bank 📅 2027-01-03 ⏰ 14:00\n")
        b.reindex()
        today = lambda: {k: sorted(t["text"][:4] for t in v) for k, v in b.today_overview()["tasks"].items() if k != "open"}
        with at(3, 1):
            self.assertEqual(b.my_today().isoformat(), "2027-01-03")                    # off: the day ends at midnight
            self.assertEqual(today(), {"overdue": ["shop"], "today": ["bank", "gate"], "soon": []})
        for bad in ({"start": "06:00", "end": "18:00"}, {"start": "18:00", "end": "18:00"}, {"brief": "20:00"}, {"start": "6pm"}, {"end": None}):
            with self.assertRaises(b.ApiError):
                b.web_api("POST", "shift", {}, {"on": True, **bad})
        self.assertFalse(b.shift()["on"])
        self.addCleanup(b.SHIFT_FILE.unlink, missing_ok=True)
        self.assertEqual(b.web_api("POST", "shift", {}, {"on": True}), {"on": True, "start": "18:00", "end": "06:00", "brief": "16:00", "nights": [], "first": ""})
        with at(3, 1):
            self.assertEqual(today(), {"overdue": [], "today": ["gate", "shop"], "soon": ["bank"]})
            self.assertEqual(b.rel(b.do_journal("halfway")), "journal/2027-01-02.md")
            self.assertEqual(b.brief_day(), "2027-01-02")
            self.assertIn("work nights, 18:00 to 06:00", b.brief_facts())
            self.assertFalse(b.briefing_window())
        with at(3, 5, 59):
            self.assertEqual(b.my_today().isoformat(), "2027-01-02")
        with at(3, 6):
            self.assertEqual(today(), {"overdue": ["gate", "shop"], "today": ["bank"], "soon": []})
            self.assertEqual(b.brief_day(), "2027-01-02")                               # the last brief stays up...
        with at(3, 16, 5):
            self.assertEqual(b.brief_day(), "2027-01-03")                               # ...until the next one is due
            self.assertTrue(b.briefing_window())
        # a rotation: nights of the 2nd, 3rd and, in the other week, the 10th. Two weeks from Sunday December 27.
        nights = [False] * 14
        for i in (0, 6, 7):
            nights[i] = True                                                           # Jan 2, Jan 3, and Dec 27 = Jan 10
        for bad in ([True] * 7, ["x"] * 14):
            with self.assertRaises(b.ApiError):
                b.web_api("POST", "shift", {}, {"on": True, "nights": bad, "first": "2026-12-27"})
        b.web_api("POST", "shift", {}, {"on": True, "nights": nights, "first": "2026-12-27"})
        D_ = D.date
        self.assertEqual([d for d in range(1, 29) if b.works(D_(2027, 1, d), b.shift())], [2, 3, 10, 16, 17, 24])
        with at(4, 1):
            self.assertEqual(b.my_today().isoformat(), "2027-01-03")                    # at work
        with at(5, 1):
            self.assertEqual(b.my_today().isoformat(), "2027-01-05")                    # a night off ends at midnight
            self.assertEqual(b.brief_day(), "2027-01-04")
        with at(4, 9):
            self.assertEqual((b.brief_time(), b.brief_day()), (b.BRIEFING_TIME, "2027-01-04"))   # off: in the morning
            self.assertIn("off tonight. My next shift starts Sunday at 18:00", b.brief_facts())
        with at(3, 16, 5):
            self.assertIn("I work tonight, 18:00 to 06:00", b.brief_facts())
        self.assertEqual(b.task_day("x ⏰ 02:00", "2027-01-04", b.shift()), "2027-01-03")
        self.assertEqual(b.task_day("x ⏰ 02:00", "2027-01-05", b.shift()), "2027-01-05")
        b.web_api("POST", "shift", {}, {"on": False})
        self.assertEqual(b.shift()["nights"], nights)                                   # kept for when it's turned on again
        with at(3, 1):
            self.assertEqual((b.my_today().isoformat(), b.brief_day()), ("2027-01-03", "2027-01-03"))

    def test_backup_is_tested(self):
        b = self.brain
        with self.assertRaises(b.ApiError):
            b.web_api("POST", "backup/check", {}, {})
        for i in range(30):
            write(self.vault, f"notes/n{i}.md", f"# N{i}\n{os.urandom(400).hex()}")
        b.write_today_note()                     # made by Brain: not counted as one of your notes
        with tempfile.TemporaryDirectory() as out:
            arc, status = self.backup(out), lambda: next((c for c in b.doctor() if c["name"] == "Backup test"), None)
            self.assertIsNone(status())
            b.auto_check_backup(lambda m: None)
            self.assertEqual((status()["status"], b.backup_checked()["notes"], b.needs_a_look()), ("ok", 30, []))
            (self.vault / "notes/n1.md").rename(self.vault / "notes/renamed.md")       # moved since: still in there
            self.assertEqual(b.check_backup()["problem"], "")
            good = arc.read_bytes()
            for what, bad in {"cut": good[:len(good) // 2], "flipped": good[:3000] + bytes([good[3000] ^ 255]) + good[3001:],
                              "no end": good[:-8], "empty": b""}.items():
                arc.write_bytes(bad)
                self.assertTrue(b.check_backup()["problem"], what)
            self.assertEqual(status()["status"], "fail")
            self.assertEqual(b.needs_a_look()[0]["href"], "#status")
            arc.unlink()
            self.assertIn("gone", b.check_backup()["problem"])
            with tempfile.TemporaryDirectory() as two:      # notes left out
                import tarfile
                part = Path(two) / self.backup(two).name
                with tarfile.open(part, "w:gz") as tar:
                    tar.add(self.vault / "notes/n2.md", arcname="brain/notes/n2.md")
                self.assertIn("29 notes are missing", b.check_backup()["problem"])

    def test_wrong_notes_are_left_out(self):
        b = load_brain(self.vault, BRAIN_OLLAMA="")
        write(self.vault, "notes/car.md", "# Car\nThe battery was changed in May. Phone the garage to charge it.")
        write(self.vault, "notes/phone.md", "# Phone\nBattery health 91%. Charge to 80%.")
        ask = lambda text, **k: {x["path"] for x in b.context_facts([{"role": "user", "content": text}], 14000, **k)[1]}
        q = "how should I charge my phone battery?"
        self.assertEqual(ask(q), {"notes/car.md", "notes/phone.md"})
        api = lambda method, body=None, **query: b.web_api(method, "chat/wrong", {k: [v] for k, v in query.items()}, body or {})["wrong"]
        marked = api("POST", {"messages": [{"role": "user", "content": q}], "paths": ["notes/car.md"]})
        self.assertEqual([n["title"] for n in marked[0]["notes"]], ["Car"])
        self.assertEqual(ask(q), {"notes/phone.md"})
        self.assertEqual(ask("charging phone batteries, how do I charge the phone?"), {"notes/phone.md"})       # much like it
        self.assertIn("notes/car.md", ask("when was the car battery changed?"))         # something else
        self.assertIn("notes/car.md", ask("charge my car phone battery"))               # names the note
        self.assertIn("notes/car.md", ask(q, marks=False))
        self.assertEqual(b.recheck_wrong(), [(q, ["notes/car.md"])])
        api("POST", {"messages": [{"role": "user", "content": q}], "paths": ["notes/phone.md"]})
        self.assertEqual((len(api("GET")), ask(q)), (1, set()))                         # the same question: one mark
        self.assertEqual(api("DELETE", id=marked[0]["id"]), [])
        self.assertEqual(ask(q), {"notes/car.md", "notes/phone.md"})
        with self.assertRaises(b.ApiError):
            api("POST", {"messages": [{"role": "user", "content": q}], "paths": []})


class TestShareVoiceMemoriesDigest(VaultTest):
    env = {"BRAIN_OLLAMA": AI_URL, "BRAIN_CHAT_NAS_MODEL": "fake-model", "BRAIN_STT_URL": AI_URL + "/v1"}

    def wait_for(self, cond, secs=5):
        end = time.time() + secs
        while time.time() < end:
            if cond():
                return True
            time.sleep(0.05)
        return False

    def test_share_link_gets_title_summary_tags(self):
        b = self.brain
        p = b.save_share(text=f"look at this {AI_URL}/page")
        self.assertTrue(self.wait_for(lambda: "## Summary" in p.read_text()))
        t = p.read_text()
        self.assertIn("# Solar feeder guide", t)
        self.assertIn("How solar bird feeders work.", t)
        self.assertIn("tags: [shared, garden, solar]", t)
        self.assertIn(f"source: {AI_URL}/page", t)
        self.assertTrue(p.name.startswith(b.now().date().isoformat()) and p.parent.name == "pages" and p.parent.parent.name == "sources")

    def test_share_photo(self):
        import base64
        b = self.brain
        p = b.save_share(title="Receipt", file={"name": "IMG 1.JPG", "data": base64.b64encode(b"jpegdata").decode()})
        att = next((self.vault / "attachments").glob("*.jpg"))
        self.assertEqual(att.read_bytes(), b"jpegdata")
        self.assertIn(f"![[attachments/{att.name}]]", p.read_text())

    def test_voice_memo_becomes_note_with_todos(self):
        b = self.brain
        a = self.vault / "attachments" / "memo.m4a"
        a.parent.mkdir(); a.write_bytes(b"audio")
        os.utime(a, (time.time() - 60, time.time() - 60))
        self.assertEqual(b.voice_scan(), 1)
        note = next((self.vault / "inbox").glob("*errands*.md")).read_text()
        self.assertIn("![[attachments/memo.m4a]]", note)
        self.assertIn("Remind me to buy milk", note)
        self.assertIn("- [ ] Buy milk", note)
        self.assertEqual(b.voice_scan(), 0)  # never transcribed twice

    def test_uploaded_recording_is_transcribed_right_away(self):
        b = self.brain
        a = self.vault / "attachments" / "voice" / "now.webm"
        a.parent.mkdir(parents=True); a.write_bytes(b"audio")           # brand new: normally waits 15 s
        self.assertEqual(b.voice_scan(), 0)
        self.assertEqual(b.voice_scan(ready={"attachments/voice/now.webm"}), 1)

    def test_obsidian_recording_gets_transcript_in_place(self):
        b = self.brain
        a = self.vault / "attachments" / "Recording 20261202.webm"
        a.parent.mkdir(); a.write_bytes(b"audio")
        os.utime(a, (time.time() - 60, time.time() - 60))
        n = write(self.vault, "journal/2026-12-02.md", "# Today\n\n![[Recording 20261202.webm]]\n\nmore text\n")
        b.voice_scan()
        t = n.read_text()
        self.assertIn("![[Recording 20261202.webm]]\n> [!quote]- Transcript\n> Remind me to buy milk", t)
        self.assertIn("more text", t)
        self.assertFalse((self.vault / "inbox").exists() and list((self.vault / "inbox").glob("*.md")))

    def test_memory_suggestions_skip_known_facts(self):
        b = self.brain
        b.do_remember("Prefers short answers")
        write(self.vault, "notes/bank.md", "---\nprivate: local\n---\n# Bank\n")
        s = b.suggest_memories([{"role": "user", "content": "I have an iPhone 11"}, {"role": "assistant", "content": "Nice"}])
        self.assertEqual(s, [{"text": "Has an iPhone 11", "privacy": "normal"}])
        s = b.suggest_memories([{"role": "user", "content": "money?"}], sources=["notes/bank.md"])
        self.assertEqual(s[0]["privacy"], "local")  # learned from a 🏠 note → stays local

    def test_weekly_digest(self):
        b = self.brain
        write(self.vault, "notes/garden.md", "# Garden\ntomatoes")
        write(self.vault, "notes/diary.md", "---\nprivate: true\n---\n# Diary\nsecret flamingo")
        p = b.make_digest()
        t = p.read_text()
        self.assertIn("## What you worked on", t)
        self.assertNotIn("<think>", t)
        prompt = json.dumps(CHAT_LOG[-1]["messages"])
        self.assertIn("Garden", prompt)
        self.assertNotIn("flamingo", prompt)   # 🔒 private notes never go to the AI
        self.assertIn("journal/", b.rel(p))

    def test_digest_without_ai(self):
        b = load_brain(self.vault)
        write(self.vault, "notes/garden.md", "# Garden\ntomatoes")
        t = b.make_digest().read_text()
        self.assertIn("AI was offline", t)
        self.assertIn("[[notes/garden|Garden]]", t)


class TestChatKeepAlive(VaultTest):
    def test_a_slow_model_gets_still_working_lines_and_stop_ends_it(self):
        b = self.brain
        closed = threading.Event()
        def slow():
            try:
                time.sleep(0.35)
                yield {"type": "text", "text": "hi"}
                yield {"type": "text", "text": " there"}
                time.sleep(1)
                yield {"type": "text", "text": "never read"}
            finally:
                closed.set()
        got, it = [], b.keep_alive(slow(), every=0.1)
        for ev in it:
            got.append(ev)
            if ev and ev["text"] == " there":
                break
        self.assertGreaterEqual(got.count(None), 2)       # quiet while the model was thinking
        self.assertEqual([e["text"] for e in got if e], ["hi", " there"])
        it.close()                                         # the user pressed Stop
        self.assertTrue(closed.wait(4))

    def test_errors_still_reach_the_chat(self):
        def bad():
            yield {"type": "text", "text": "a"}
            raise ValueError("model fell over")
        with self.assertRaises(ValueError):
            list(self.brain.keep_alive(bad(), every=0.1))


class TestSlowEmbedding(VaultTest):
    env = {"BRAIN_OLLAMA": AI_URL}

    def test_a_slow_nas_embeds_in_small_pieces_and_one_slow_note_cannot_block_the_rest(self):
        b = self.brain
        real = b.ollama
        def slow(path, payload, timeout=120):   # like a NAS: big requests time out, and so does one odd note
            if path == "/api/embed" and (len(payload["input"]) > 8 or any("SLOWNOTE" in t for t in payload["input"])):
                raise TimeoutError("timed out")
            return real(path, payload, timeout)
        b.ollama = slow
        long = "# Long\n\n" + "\n\n".join(f"Paragraph {i} " + "words " * 300 for i in range(30))
        write(self.vault, "memory/long.md", long)
        for i in range(20):
            write(self.vault, f"notes/n{i}.md", f"# Note {i}\nabout topic {i}")
        write(self.vault, "notes/odd.md", "# Odd\nSLOWNOTE")
        b.embed_pending()
        con = b.reindex()
        models = dict(con.execute("SELECT path, model FROM emb_files"))
        self.assertEqual(models.get("memory/long.md"), b.EMBED_MODEL)                      # 30 pieces, 8 at a time
        self.assertGreaterEqual(con.execute("SELECT count(*) FROM chunks WHERE path='memory/long.md'").fetchone()[0], 20)
        self.assertTrue(all(models.get(f"notes/n{i}.md") == b.EMBED_MODEL for i in range(20)))
        self.assertNotIn("notes/odd.md", models)                                            # left for the next round
        b.ollama = real
        b.embed_pending()
        self.assertTrue(b.embedding_complete(b.reindex()))
        self.assertIn("notes/odd.md", dict(b.reindex().execute("SELECT path, model FROM emb_files")))


class TestWormholes(VaultTest):
    env = {"BRAIN_OLLAMA": AI_URL}

    def test_wormholes_suggest_unlinked_look_alikes_and_link_them(self):
        b = self.brain
        write(self.vault, "notes/card.md", "# Card\nThe nvidia graphics card")
        write(self.vault, "notes/gpu.md", "# GPU\nMy gpu: a 4070 graphics card")
        write(self.vault, "notes/salad.md", "# Salad\ntomatoes from the garden")
        write(self.vault, "private/gpu-secret.md", "# Secret\nnvidia gpu graphics card")
        b.embed_pending()
        pairs = {(w["a"], w["b"]) for w in b.wormholes(b.reindex())}
        self.assertIn(("notes/card.md", "notes/gpu.md"), pairs)
        self.assertFalse(any("private/" in a + c for a, c in pairs))   # 🔒 notes never show up
        self.assertFalse(any("salad" in a + c for a, c in pairs if "gpu" in a + c or "card" in a + c))
        b.link_notes("notes/card.md", "notes/gpu.md")
        self.assertIn("See also: [[notes/gpu|GPU]]", (self.vault / "notes/card.md").read_text())
        pairs = {(w["a"], w["b"]) for w in b.wormholes(b.reindex())}
        self.assertNotIn(("notes/card.md", "notes/gpu.md"), pairs)   # linked now, so no longer a wormhole
        with self.assertRaises(ValueError):
            b.link_notes("notes/card.md", "../outside.md")


# ------------------------------------------------------------------ privacy


class TestPrivacy(VaultTest):
    env = {"BRAIN_OLLAMA": AI_URL}
    SECRETS = {"zebra": 1, "flamingo": 2, "walrus": 2, "penguin": 2}  # word -> level of the note it's in

    def setUp(self):
        super().setUp()
        write(self.vault, "notes/gpu.md", "# GPU\nMy graphics card. See [[Diary]] and [[Bank]].\n")
        write(self.vault, "notes/gpu2.md", "# GPU temps\nGraphics card runs hot.\n")
        write(self.vault, "notes/bank.md", "---\nprivate: local\n---\n# Bank\nGraphics card budget zebra\n")
        write(self.vault, "notes/diary.md", "---\nprivate: true\n---\n# Diary\nGraphics card flamingo\n")
        write(self.vault, "private/health.md", "# Health\nGraphics card walrus\n")
        write(self.vault, "notes/tagged.md", "---\ntags: [ideas, private]\n---\n# Tagged\nGraphics card penguin\n")
        # pretend the index is from an older version without privacy info: must not leak
        con = self.brain.reindex()
        con.execute("DELETE FROM privacy")
        con.commit()

    def leaked(self, text, level):
        return [w for w, lv in self.SECRETS.items() if w in text and lv > level]

    def test_levels(self):
        b = self.brain
        self.assertEqual(b.levels(b.reindex()), {"notes/gpu.md": 0, "notes/gpu2.md": 0, "notes/bank.md": 1,
                                                 "notes/diary.md": 2, "private/health.md": 2, "notes/tagged.md": 2})

    def test_ai_search_and_listing(self):
        b = self.brain
        q = "graphics card zebra flamingo walrus penguin"
        for level in (b.PUBLIC, b.LOCAL):
            for mode in ("keyword", "meaning", "auto"):
                out = b.call_tool("search_brain", {"query": q, "mode": mode, "limit": 20}, level)
                self.assertEqual(self.leaked(out, level), [], (level, mode))
            out = b.call_tool("list_recent", {"limit": 50}, level)
            self.assertNotIn("diary", out)
            self.assertNotIn("health", out)
            self.assertEqual("bank" in out, level == b.LOCAL)
        # the owner (web app) sees everything
        self.assertEqual(len(b.search(q, 20, mode="keyword")), 6)

    def test_ai_cannot_read_or_change_hidden_notes(self):
        b = self.brain
        for level, paths in ((b.PUBLIC, ["notes/bank.md", "notes/diary.md", "private/health.md", "notes/tagged.md"]),
                             (b.LOCAL, ["notes/diary.md", "private/health.md", "notes/tagged.md"])):
            for path in paths:
                before = (self.vault / path).read_text()
                for tool, extra in (("read_note", {}), ("write_note", {"content": "pwned"}),
                                    ("append_note", {"content": "pwned"}), ("connections", {})):
                    with self.assertRaises(ValueError, msg=(level, tool, path)):
                        b.call_tool(tool, {"path": path, **extra}, level)
                self.assertEqual((self.vault / path).read_text(), before)
            with self.assertRaises(ValueError):
                b.call_tool("write_note", {"path": "private/new", "content": "x"}, level)

    def test_links_to_hidden_notes_are_redacted(self):
        b = self.brain
        out = b.call_tool("read_note", {"path": "notes/gpu.md"}, b.PUBLIC)
        self.assertNotIn("[[Diary]]", out)
        self.assertNotIn("[[Bank]]", out)
        self.assertIn("[[(private note)]]", out)
        self.assertIn("[[Bank]]", b.call_tool("read_note", {"path": "notes/gpu.md"}, b.LOCAL))
        con = json.dumps(b.connections("notes/gpu.md", max_level=b.PUBLIC))
        self.assertFalse(any(x in con for x in ("diary", "bank", "health", "tagged")))

    def test_markdown_links_to_hidden_notes_are_redacted(self):
        b = self.brain
        write(self.vault, "notes/md.md", "# MD\nsee [my diary](notes/diary.md) and [gpu](notes/gpu.md) and [h](./private/health.md)")
        out = b.call_tool("read_note", {"path": "notes/md.md"}, b.PUBLIC)
        self.assertNotIn("diary.md", out)
        self.assertNotIn("health.md", out)
        self.assertIn("[gpu](notes/gpu.md)", out)

    def test_saved_chat_and_review_dont_leak(self):
        b = self.brain
        chat = b.save_chat([{"role": "user", "content": "what's my PIN hint"}, {"role": "assistant", "content": "zebra"}])
        self.assertEqual(b.text_level(chat.read_text(), b.rel(chat)), b.LOCAL)  # cloud AI can't see it
        write(self.vault, "notes/diary.md", "---\nprivate: true\n---\n# Diary\n- [ ] secret flamingo errand\n")
        write(self.vault, "notes/pub2.md", "# Chores\n- [ ] wash car\n")
        for path in ("notes/diary.md", "notes/pub2.md"):
            t = b.list_tasks(max_level=b.OWNER)
            t = next(x for x in t if x["path"] == path)
            b.toggle_task(path, t["index"], t["raw"])
        review = b.save_review(0)
        text = review.read_text()
        self.assertNotIn("flamingo", text)   # tasks from 🔒 private notes are left out
        self.assertIn("wash car", text)
        # the review mentions 🏠 local notes (bank.md is new this week), so it's local-only itself
        self.assertEqual(b.text_level(text, b.rel(review)), b.LOCAL)

    def test_autolinks_never_point_to_more_private_notes(self):
        b = self.brain
        b.embed_pending()
        b.autolink()
        con = b.reindex()
        lv = b.levels(con)
        pairs = [(p, t) for p, ts in con.execute("SELECT path, targets FROM related") for t in json.loads(ts)]
        self.assertTrue(pairs, "expected some automatic links")
        for p, t in pairs:
            self.assertLessEqual(lv[t], lv[p], f"{p} links to more private {t}")
        related = (self.vault / "notes/gpu2.md").read_text().split("brain:related")[-1]
        self.assertFalse(any(x in related for x in ("Diary", "Health", "Tagged", "Bank")))


# ------------------------------------------------------------------ links


class TestWorkFolder(VaultTest):
    def test_work_notes_are_local_only(self):
        b = self.brain
        write(self.vault, "work/standup.md", "# Standup\nrelease freeze on the 15th")
        write(self.vault, "work/hr.md", "---\nprivate: true\n---\n# HR\nsalary talk")
        write(self.vault, "work/sneaky.md", "---\nprivate: normal\n---\n# Sneaky\nstill work")
        write(self.vault, "notes/home.md", "# Home\nnormal note")
        lv = b.levels(b.reindex())
        self.assertEqual(lv["work/standup.md"], b.LOCAL)
        self.assertEqual(lv["work/sneaky.md"], b.LOCAL)          # frontmatter can't make it normal
        self.assertEqual(lv["work/hr.md"], b.PRIVATE)            # but can make it stricter
        self.assertEqual(lv["notes/home.md"], b.PUBLIC)
        with self.assertRaisesRegex(ValueError, "not found"):     # cloud AI can't read it
            b.call_tool("read_note", {"path": "work/standup.md"}, b.PUBLIC)
        self.assertIn("freeze", b.call_tool("read_note", {"path": "work/standup.md"}, b.LOCAL))
        note = b.web_api("GET", "note", {"path": ["work/standup.md"]}, {})
        self.assertEqual((note["level"], note["floor"]), (b.LOCAL, b.LOCAL))
        self.assertIn("work", b.web_api("GET", "folders", {}, {})["folders"])

    def test_a_round_starts_with_the_specs_i_missed(self):
        b = self.brain
        api = lambda m, r, body=None, **q: b.web_api(m, r, {k: [v] for k, v in q.items()}, body or {})
        paths = [api("POST", "work/add", {"title": t, "text": "Max: 5 mm"})["path"] for t in ("Chips", "Dents", "Scratches", "Scuffs", "Stains")]
        write(self.vault, "work/standup.md", "# Standup\nfreeze")
        write(self.vault, "notes/home.md", "# Home\nnormal")
        self.assertTrue(paths[0].startswith("work/specs/")); self.assertEqual(b.file_level(self.vault / paths[0]), b.LOCAL)
        o = api("GET", "work")
        self.assertEqual((len(o["specs"]), o["round"], o["new"], [x["path"] for x in o["other"]]), (5, 4, 5, ["work/standup.md"]))
        api("POST", "work/grade", {"path": paths[4], "got": False})
        for p in paths[:3]:
            api("POST", "work/grade", {"path": p, "got": True})
        r = api("GET", "work/round")["specs"]
        self.assertEqual([x["title"] for x in r[:2]], ["Stains", "Scuffs"])                # missed, then new, then the rest
        self.assertEqual(r[0]["text"], "Max: 5 mm")                                        # exactly the note, without its title
        self.assertEqual(len(api("GET", "work/round", path=paths[1])["specs"]), 1)
        self.assertEqual(api("GET", "study")["today"], 4)                                  # counts for the streak
        self.assertEqual(len(api("POST", "work/use", {"path": "work/standup.md", "use": True})["specs"]), 6)
        self.assertEqual(len(api("POST", "work/use", {"path": paths[0], "use": False})["specs"]), 5)
        for bad in ("notes/home.md", "work/../notes/home.md", "work/gone.md"):
            with self.assertRaises(b.ApiError):
                api("POST", "work/grade", {"path": bad, "got": True})
        with self.assertRaises(b.ApiError):
            api("POST", "work/add", {"title": "x", "text": " "})
        moved = b.rel(b.move_note(paths[4], "work/line2"))
        self.assertTrue(b.load_study()["specs"][moved]["state"])                           # a moved spec keeps its progress

    def test_work_chat_only_uses_work_notes_and_my_own_ai(self):
        write(self.vault, "work/specs/scratch.md", "# Scratch\nMax scratch length walrus 5 mm")
        write(self.vault, "notes/hobby.md", "# Hobby\nscratch length flamingo")
        write(self.vault, "memory/me.md", "# Me\nscratch zebra")
        b = load_brain(self.vault, BRAIN_CHAT_PC_URL=AI_URL + "/v1", BRAIN_SEARCH_URL=AI_URL)
        ask = [{"role": "user", "content": "max scratch length?"}]
        CHAT_LOG.clear()
        list(b.chat_stream(ask, "auto", web=True, teach=True, work=True, pins=["notes/hobby.md"]))
        sent = told(CHAT_LOG[0])
        self.assertIn("walrus", sent); self.assertIn("That's not in your work notes", sent)
        self.assertNotIn("flamingo", sent); self.assertNotIn("zebra", sent)
        self.assertLessEqual({t["function"]["name"] for t in CHAT_LOG[0].get("tools", [])}, set(b.WORK_TOOLS))
        self.assertFalse(b.in_work("notes/hobby.md")); self.assertFalse(b.in_work("work/../notes/hobby.md"))
        self.assertTrue(b.in_work("work/specs/scratch"))
        # never a cloud AI, also when another app reopens the chat and doesn't say it's a work chat
        cid = b.store_chat(None, ask, work=True)["id"]
        b.store_chat(cid, ask)
        self.assertTrue(b.load_chat(cid)["work"])
        b.web_api("POST", "connections/api", {}, {"name": "Other", "base": AI_URL + "/v1", "own": False})
        CHAT_LOG.clear()
        for want in ("claude", "claude:x", "conn:other:m"):
            for kw in ({"work": True}, {"chat_id": cid}):
                self.assertEqual(list(b.chat_stream(ask, want, **kw))[-1], {"type": "error", "message": b.WORK_CLOUD}, (want, kw))
        self.assertEqual(CHAT_LOG, [])

    def test_old_index_is_rerated(self):
        b = self.brain
        write(self.vault, "work/old.md", "# Old\nfrom before")
        con = b.reindex()
        con.execute("UPDATE privacy SET level=0 WHERE path='work/old.md'"); con.commit()   # rated by an older version
        self.assertEqual(b.levels(b.reindex())["work/old.md"], b.LOCAL)


class TestInstallerSettings(unittest.TestCase):
    """install.sh --set changes one setting without a text editor (the NAS has none)."""

    def run_set(self, env_text, *pairs):
        import subprocess, tempfile
        src = (HERE / "nas" / "install.sh").read_text()
        func = re.search(r"^set_setting\(\) \{.*?^\}\n", src, re.M | re.S).group(0)
        with tempfile.TemporaryDirectory() as d:
            env = Path(d) / ".env"
            env.write_text(env_text)
            script = func + "".join(f"set_setting {k} '{v}'\n" for k, v in pairs) + '. "$ENV"\nprintf "%s|%s" "$BRAIN_CHAT_LAPTOP_URL" "$ODD"\n'
            out = subprocess.run(["sh", "-c", script], env={"ENV": str(env), "PATH": os.environ["PATH"]},
                                 capture_output=True, text=True, check=True).stdout
            return env.read_text(), out

    def test_replace_and_add(self):
        text, out = self.run_set('BRAIN_TOKEN="abc"\nBRAIN_CHAT_LAPTOP_URL=""\n',
                                 ("BRAIN_CHAT_LAPTOP_URL", "http://10.0.0.4:11434/v1"), ("ODD", 'a "quoted" $HOME `x` \\ b'))
        self.assertEqual(out, 'http://10.0.0.4:11434/v1|a "quoted" $HOME `x` \\ b')   # read back exactly
        self.assertEqual(text.count("BRAIN_CHAT_LAPTOP_URL="), 1)                       # replaced, not doubled
        self.assertIn('BRAIN_TOKEN="abc"', text)                                         # the rest is untouched

    def web_urls(self, host, search="yes", browser="yes"):
        import subprocess
        src = (HERE / "nas" / "install.sh").read_text()
        block = re.search(r"^  case \"\$WEBQ\".*?^  fi\n", src, re.M | re.S).group(0)
        script = "warn() { :; }\n" + block + 'printf "%s|%s|%s" "$BRAIN_SEARCH_URL" "$BRAIN_BROWSER_URL" "$BRAIN_WEB_HOST"\n'
        env = {"PATH": os.environ["PATH"], "WEBQ": search, "BRAIN_BROWSER": browser, "BRAIN_WEB_HOST": host}
        return subprocess.run(["sh", "-c", script], env=env, capture_output=True, text=True, check=True).stdout

    def test_web_search_on_another_computer(self):
        self.assertEqual(self.web_urls(""), "http://searxng:8080|http://browser:3000|")          # default: on the NAS
        self.assertEqual(self.web_urls("10.0.0.4"), "http://10.0.0.4:8888|http://10.0.0.4:3000|10.0.0.4")
        self.assertEqual(self.web_urls("10.0.0.4", browser="no"), "http://10.0.0.4:8888||10.0.0.4")
        self.assertEqual(self.web_urls("10.0.0.4", search="no"), "||10.0.0.4")                  # web search off: nothing
        self.assertEqual(self.web_urls("x;rm -rf /"), "http://searxng:8080|http://browser:3000|")  # odd text is ignored
        src = (HERE / "nas" / "install.sh").read_text()
        self.assertIn('[ "${BRAIN_SEARCH_URL:-}" = "http://searxng:8080" ] && _prof="$_prof --profile search"', src)
        self.assertIn("docker rm -f brain-searxng", src)                                          # NAS copy stopped

    def test_installer_keeps_unasked_settings(self):
        src = (HERE / "nas" / "install.sh").read_text()
        self.assertIn("_OLD_ENV=$(cat", src)
        self.assertIn("grep -q \"^${_l%%=*}=\" \"$ENV\" || printf", src)


class TestTypedLinks(VaultTest):
    def setUp(self):
        super().setUp()
        v = self.vault
        write(v, "notes/acme.md", "# Acme\nA company that makes anvils.")
        write(v, "notes/alice.md", "---\ntitle: Alice\ncompany: \"[[acme]]\"\n---\n# Alice\nWorks on anvils.")
        write(v, "notes/bob.md", "---\ntitle: Bob\npeople:\n  - \"[[alice]]\"\n  - \"[[notes/carol|Carol]]\"\n"
                                 "company: [[acme]]\n---\n# Bob\nMentions [[acme]] in passing.")
        write(v, "private/secret.md", "---\ncompany: \"[[acme]]\"\n---\n# Secret\nhidden")
        old = time.time() - 200 * 86400
        for f in ("notes/acme.md", "notes/alice.md", "notes/bob.md"):
            os.utime(v / f, (old, old))

    def test_header_links_become_named_links(self):
        b = self.brain
        self.assertEqual(b.typed_links((self.vault / "notes/bob.md").read_text()),
                         [("company", "acme"), ("people", "alice"), ("people", "notes/carol")])
        t = b.linked("acme")
        self.assertEqual(t["links_in"], {"company": ["notes/alice.md", "notes/bob.md", "private/secret.md"]})
        t = b.linked("notes/bob.md", max_level=b.PUBLIC)
        self.assertEqual(t["links_out"], {"company": ["notes/acme.md"], "people": ["(missing) notes/carol", "notes/alice.md"]})
        self.assertEqual(b.linked("acme", "people")["links_in"], {})
        out = json.loads(b.call_tool("linked", {"path": "acme", "kind": "company"}))
        self.assertNotIn("private/secret.md", out["links_in"]["company"])          # private notes stay hidden
        self.assertEqual(b.connections("notes/alice.md")["named_links"], {"company": ["notes/acme.md"]})

    def test_existing_notes_get_named_links_once(self):
        b = self.brain
        b.reindex()
        con = b.db()
        con.execute("DELETE FROM typed"); con.execute("DELETE FROM meta WHERE k='typed_links'"); con.commit()
        b.reindex()                                                                # old index: every note read again
        self.assertEqual(b.linked("acme")["links_in"]["company"][:2], ["notes/alice.md", "notes/bob.md"])
        (self.vault / "notes/alice.md").unlink()
        b.reindex()
        self.assertEqual(b.linked("acme")["links_in"]["company"], ["notes/bob.md", "private/secret.md"])

    def test_briefing_gathers_links_and_warns_when_old(self):
        b = self.brain
        r = json.loads(b.call_tool("briefing", {"topic": "Acme"}))
        self.assertEqual(r["note"], "notes/acme.md")
        why = {i["path"]: i["why"] for i in r["items"]}
        self.assertEqual(why["notes/acme.md"], "the note itself")
        self.assertEqual(why["notes/alice.md"], "names it as company")
        self.assertNotIn("private/secret.md", why)
        self.assertTrue(all(re.match(r"\d{4}-\d{2}-\d{2}$", i["updated"]) for i in r["items"]))
        self.assertTrue(any("Nothing new since" in g for g in r["gaps"]))
        r = b.briefing("Zorblax")
        self.assertIn("no note called", r["gaps"][0])
        self.assertIn("Nothing in the notes", r["gaps"][1])

    def test_answers_show_note_dates_and_ask_for_gaps(self):
        b = self.brain
        b.reindex()
        system, sources = b.build_context([{"role": "user", "content": "tell me about anvils"}], 10000)
        self.assertIn("(updated ", system)
        self.assertIn("days old", system)
        self.assertIn("don't cover", system)


class TestSkills(VaultTest):
    def test_humanizer_installed_once_and_usable(self):
        b = self.brain
        starters = sorted(x.name for x in (b.APP_DIR / "starter-skills").iterdir() if x.is_dir())
        self.assertIn("humanizer", starters)
        self.assertEqual(b.ensure_skills(), len(starters))
        for name in starters:                                                      # each comes with its license (one is our own)
            self.assertTrue(name == "help-desk-study" or list((self.vault / "skills" / name).glob("LICENSE*")), name)
            self.assertIn(name, [k["name"] for k in b.skill_list()])
        (self.vault / "skills/humanizer/SKILL.md").write_text("---\nname: humanizer\ndescription: mine\n---\nMy version")
        shutil.rmtree(self.vault / "skills/discernment-nudge")
        self.assertEqual(b.ensure_skills(), 0)                       # never overwrites or brings back the user's skills
        self.assertIn("My version", b.use_skill("Humanizer"))
        self.assertFalse((self.vault / "skills/discernment-nudge").exists())
        (self.vault / ".brain/starter-skills.txt").write_text("humanizer\n")      # as if the others came in an update
        self.assertEqual(b.ensure_skills(), 1)                       # only the missing one is added
        self.assertTrue((self.vault / "skills/discernment-nudge/SKILL.md").exists())

    def test_skills_listed_used_and_read_only(self):
        b = self.brain
        write(self.vault, "skills/cooking/SKILL.md", "---\nname: cooking\ndescription: |\n  Plan meals\n  from the fridge.\n---\n"
                                                     "# Cooking\nSee references/pantry.md")
        write(self.vault, "skills/cooking/references/pantry.md", "# Pantry\nrice")
        write(self.vault, "skills/haiku.md", "---\ndescription: Write haiku\n---\nFive seven five.")
        write(self.vault, "skills/secret.md", "---\nprivate: true\ndescription: hush\n---\nhidden")
        sk = {k["name"]: k["description"] for k in b.skill_list(b.PUBLIC)}
        self.assertEqual(sk, {"cooking": "Plan meals from the fridge.", "haiku": "Write haiku"})
        out = b.call_tool("use_skill", {"name": "cooking"})
        self.assertIn("See references/pantry.md", out)
        self.assertIn("- skills/cooking/references/pantry.md", out)
        self.assertIn("Five seven five", b.call_tool("use_skill", {"name": "haiku"}))
        self.assertIn("no skill called secret", b.call_tool("use_skill", {"name": "secret"}, b.PUBLIC))
        self.assertIn("- haiku: Write haiku", b.skills_note(b.PUBLIC))
        for tool in ("write_note", "append_note"):
            with self.assertRaisesRegex(ValueError, "read-only"):
                b.call_tool(tool, {"path": "skills/haiku.md", "content": "changed"})
        self.assertIn("use_skill", [t["name"] for t in b.chat_tools()])


class TestLayers(VaultTest):
    env = {"BRAIN_CHAT_PC_URL": AI_URL + "/v1"}

    def test_schema_notes_made_once(self):
        b = self.brain
        self.assertEqual(b.ensure_layers(), 4)
        self.assertIn("Page types", b.schema_text())
        (self.vault / "schema/Page types.md").write_text("# Page types\nMy own rules")
        self.assertEqual(b.ensure_layers(), 0)          # never overwrites the user's rules
        self.assertIn("My own rules", b.schema_text())

    def test_ai_cannot_edit_sources(self):
        b = self.brain
        write(self.vault, "sources/pages/a.md", "# A page\noriginal")
        for tool in ("write_note", "append_note"):
            with self.assertRaisesRegex(ValueError, "read-only"):
                b.call_tool(tool, {"path": "sources/pages/a.md", "content": "changed"})
        self.assertIn("original", b.call_tool("read_note", {"path": "sources/pages/a.md"}))
        self.assertIn("Saved", b.call_tool("write_note", {"path": "wiki/ideas/x.md", "content": "# X"}))

    def test_build_wiki_from_a_source(self):
        b = self.brain
        b.ensure_layers()
        src = "---\ntitle: Canon manual\n---\n# Canon manual\nThe 50D has three user styles."
        write(self.vault, "sources/pages/manual.md", src)
        made = b.build_wiki("sources/pages/manual.md")
        self.assertEqual(made, ["wiki/things/canon-50d.md", "wiki/patterns/film-recipes.md"])
        page = (self.vault / "wiki/things/canon-50d.md").read_text()
        self.assertIn("type: thing", page)
        self.assertIn("## Sources\n- [[sources/pages/manual|Canon manual]]", page)
        self.assertNotIn("made up", page)
        self.assertNotIn("```", page)
        self.assertNotIn("\n- [ ]", page)               # a source can't plant tasks
        self.assertIn("# Canon 50D\n", page)
        self.assertEqual((self.vault / "sources/pages/manual.md").read_text(), src)   # never changed
        # a second source updates the same page instead of making a duplicate, keeping both sources
        write(self.vault, "sources/pages/review.md", "# Review\nGreat camera.")
        self.assertIn("wiki/things/canon-50d.md", b.build_wiki("sources/pages/review.md"))
        page = (self.vault / "wiki/things/canon-50d.md").read_text()
        self.assertIn("[[sources/pages/manual|Canon manual]]", page)
        self.assertIn("[[sources/pages/review|Review]]", page)
        self.assertIn("updated:", page)
        self.assertEqual(len(list((self.vault / "wiki/things").glob("*.md"))), 1)
        # private notes never become wiki pages; local ones make local pages
        write(self.vault, "sources/pages/diary.md", "---\nprivate: true\n---\n# Diary\nsecret")
        with self.assertRaisesRegex(ValueError, "private"):
            b.build_wiki("sources/pages/diary.md")
        write(self.vault, "sources/pages/bank.md", "---\nprivate: local\n---\n# Bank\nstuff")
        for page in b.build_wiki("sources/pages/bank.md"):   # pages now holding local facts become local too
            self.assertEqual(b.file_level(self.vault / page), b.LOCAL)
        before = (self.vault / "wiki/things/canon-50d.md").read_text()
        self.assertTrue(b.web_api("POST", "wiki/build", {}, {"path": "sources/pages/manual.md"})["pages"])
        self.assertEqual((self.vault / "wiki/things/canon-50d.md").read_text(), before)   # a normal source can't see a local page
        with self.assertRaises(b.ApiError):
            b.web_api("POST", "wiki/build", {}, {"path": "sources/pages/missing.md"})


class TestAutolink(VaultTest):
    env = {"BRAIN_OLLAMA": AI_URL}

    def test_links_both_ways_and_stable(self):
        b = self.brain
        write(self.vault, "notes/a.md", "# PC\nnvidia graphics card")
        write(self.vault, "notes/b.md", "# GPU driver\ngraphics card driver")
        write(self.vault, "notes/c.md", "# Budget\nmoney savings")
        b.embed_pending()
        b.autolink()
        a, bb, c = ((self.vault / f"notes/{x}.md").read_text() for x in "abc")
        self.assertIn("[[notes/b|GPU driver]]", a)
        self.assertIn("[[notes/a|PC]]", bb)
        self.assertNotIn("brain:related", c)
        # a second pass must not re-embed or rewrite anything (no feedback loop)
        self.assertEqual(b.embed_pending(), [])
        self.assertEqual(b.autolink(), 0)
        # opt-out removes the section
        write(self.vault, "notes/a.md", "---\nautolink: false\n---\n# PC\nnvidia graphics card")
        b.autolink(b.embed_pending())
        self.assertNotIn("brain:related", (self.vault / "notes/a.md").read_text())

    def test_automatic_links_keep_windows_line_endings(self):
        b = self.brain
        (self.vault / "notes").mkdir(exist_ok=True)
        (self.vault / "notes/a.md").write_bytes(b"# PC\r\nnvidia graphics card\r\n")
        write(self.vault, "notes/b.md", "# GPU driver\ngraphics card driver")
        b.autolink(b.embed_pending())
        data = (self.vault / "notes/a.md").read_bytes()
        self.assertIn(b"brain:related", data)
        self.assertEqual(data.count(b"\r\n"), data.count(b"\n"))
        self.assertEqual(b.autolink(b.embed_pending()), 0)  # still stable, no rewrite loop

    def test_one_bad_note_does_not_block_the_rest(self):
        b = self.brain
        write(self.vault, "notes/a.md", "# PC\nnvidia graphics card")
        write(self.vault, "notes/bad.md", "# Bad\nPOISON")
        write(self.vault, "notes/b.md", "# GPU driver\ngraphics card driver")
        changed = b.embed_pending()
        self.assertEqual(sorted(changed), ["notes/a.md", "notes/b.md"])
        self.assertEqual(b.embed_pending(), [])  # the bad note isn't retried forever
        write(self.vault, "notes/bad.md", "# Bad\nfixed now")
        self.assertEqual(b.embed_pending(), ["notes/bad.md"])  # but it is when it changes

    def test_only_notes_about_the_same_topic_count_as_related(self):
        b = self.brain
        write(self.vault, "photo/Canon 50D Film Recipes.md",
              "---\ntags: [photography, canon50d]\n---\n# Canon 50D Film Recipes\nPortra white balance shift"
              + " with notes on contrast, saturation and the picture style for each film look" * 2)
        write(self.vault, "photo/Canon 50D Setup.md", "# Canon 50D Setup\nfirmware and lens settings")
        write(self.vault, "guides/My laptop.md", "# My laptop\nram and battery settings")
        write(self.vault, "guides/My phones.md", "# My phones\nstorage and settings")
        write(self.vault, "notes/Twin.md", "# Something else\n" + "a longer note with plenty of its own words about other matters " * 4)
        con = b.reindex()
        from array import array
        vec = lambda *xs: array("f", xs)
        vecs = {"photo/Canon 50D Film Recipes.md": vec(1, 0, 0), "photo/Canon 50D Setup.md": vec(0.7, 0.71, 0),
                "guides/My laptop.md": vec(0.66, 0, 0.75), "guides/My phones.md": vec(0.64, 0.1, 0.76),
                "notes/Twin.md": vec(0.9, 0.43, 0)}
        hits = [n for n, _ in b.related_hits(con, vecs, ["photo/Canon 50D Film Recipes.md"], 5)["photo/Canon 50D Film Recipes.md"]]
        self.assertIn("photo/Canon 50D Setup.md", hits)       # shares "canon", "50d"
        self.assertIn("notes/Twin.md", hits)                  # no shared word, but nearly the same meaning
        self.assertNotIn("guides/My laptop.md", hits)         # only loosely similar, different topic
        self.assertNotIn("guides/My phones.md", hits)
        self.assertIn("canon", b.shared_topic(b.topic_words(con), "photo/Canon 50D Film Recipes.md", "photo/Canon 50D Setup.md"))

    def _vecs(self, **pairs):
        from array import array
        return {k.replace("__", "/").replace("_", " ") + ".md": array("f", v) for k, v in pairs.items()}

    def test_short_notes_need_a_word_in_common(self):
        """Two tiny notes can look alike to the search model without being about the same thing."""
        b = self.brain
        write(self.vault, "notes/Herbs for mental clarity.md", "# Herbs for mental clarity\nrosemary and sage tea")
        write(self.vault, "notes/Hermes fixes.md", "# Hermes fixes\nrestart the container")
        con = b.reindex()
        vecs = self._vecs(notes__Herbs_for_mental_clarity=(1, 0, 0), notes__Hermes_fixes=(0.95, 0.31, 0))
        hits = b.related_hits(con, vecs, ["notes/Herbs for mental clarity.md"], 5)
        self.assertEqual(hits["notes/Herbs for mental clarity.md"], [])

    def test_generated_notes_never_get_or_give_automatic_links(self):
        b = self.brain
        write(self.vault, "notes/a.md", "# PC\nnvidia graphics card")
        write(self.vault, "notes/b.md", "# GPU driver\ngraphics card driver")
        write(self.vault, "journal/2026-W50-digest.md",
              f"---\n{b.GENERATED}\ntitle: Weekly digest\n---\n# Week digest\nnvidia graphics card driver PC GPU")
        b.autolink(b.embed_pending())
        self.assertNotIn("brain:related", (self.vault / "journal/2026-W50-digest.md").read_text())
        for x in "ab":
            self.assertNotIn("digest", (self.vault / f"notes/{x}.md").read_text())

    def test_not_related_is_remembered(self):
        b = self.brain
        write(self.vault, "notes/a.md", "# PC\nnvidia graphics card")
        write(self.vault, "notes/b.md", "# GPU driver\ngraphics card driver")
        b.autolink(b.embed_pending())
        self.assertIn("[[notes/b|", (self.vault / "notes/a.md").read_text())
        r = b.web_api("POST", "graph/unrelate", {}, {"a": "notes/a.md", "b": "notes/b.md"})
        self.assertEqual(r, {"a": "notes/a.md", "b": "notes/b.md"})
        for x in "ab":
            self.assertNotIn("brain:related", (self.vault / f"notes/{x}.md").read_text())
        b.LINK_RULES = "next"   # even a full re-check keeps them apart
        b.autolink(b.embed_pending())
        self.assertNotIn("brain:related", (self.vault / "notes/a.md").read_text())
        with self.assertRaises(b.ApiError):
            b.web_api("POST", "graph/unrelate", {}, {"a": "notes/a.md", "b": "notes/a.md"})

    def test_changed_link_rules_recheck_old_links(self):
        b = self.brain
        write(self.vault, "notes/a.md", "# PC\nnvidia graphics card")
        write(self.vault, "notes/b.md", "# GPU driver\ngraphics card driver")
        write(self.vault, "notes/c.md", "# Budget\nmoney savings")
        b.autolink(b.embed_pending())
        con = b.reindex()
        con.execute("INSERT OR REPLACE INTO related VALUES('notes/a.md', '[\"notes/c.md\"]')")  # a weak old link
        con.execute("UPDATE meta SET v='old' WHERE k='link_rules'"); con.commit()
        b.autolink()
        self.assertEqual(json.loads(con.execute("SELECT targets FROM related WHERE path='notes/a.md'").fetchone()[0]),
                         ["notes/b.md"])

    def test_quiet_period_skips_recently_edited(self):
        b = load_brain(self.vault, BRAIN_OLLAMA=AI_URL, BRAIN_LINK_QUIET="600")
        write(self.vault, "notes/a.md", "# PC\nnvidia graphics card")
        write(self.vault, "notes/b.md", "# GPU driver\ngraphics card driver")
        b.autolink(b.embed_pending())
        self.assertNotIn("brain:related", (self.vault / "notes/a.md").read_text())


# ------------------------------------------------------------------ tasks & import


class TestTasks(VaultTest):
    def test_checklists_in_skills_are_not_my_tasks(self):
        write(self.vault, "skills/writer/SKILL.md", "# Writer\n- [ ] Find data on [topic]")
        write(self.vault, "notes/a.md", "# A\n- [ ] Call mum")
        self.assertEqual([t["text"] for t in self.brain.list_tasks()], ["Call mum"])

    NOTE = ("# Weekend\n- [ ] Clean garage 📅 2030-01-02\n- [ ] Wash car\n  - [ ] nested\n1. numbered\n"
            "- [x] Done thing\n\n```\n- [ ] in code\n```\n> - [ ] quoted\n- [ ] after code\n")

    def test_parse_skips_code_and_quotes(self):
        write(self.vault, "notes/w.md", self.NOTE)
        ts = [t for t in self.brain.list_tasks(True) if t["path"] == "notes/w.md"]
        self.assertEqual(sorted(t["raw"] for t in ts),
                         sorted(["Clean garage 📅 2030-01-02", "Wash car", "nested", "Done thing", "after code"]))
        self.assertEqual(next(t for t in ts if "garage" in t["raw"])["due"], "2030-01-02")

    def test_toggle_right_line_and_refuse_stale(self):
        b = self.brain
        write(self.vault, "notes/w.md", self.NOTE)
        t = next(t for t in b.list_tasks() if t["raw"] == "after code")
        b.toggle_task("notes/w.md", t["index"], t["raw"])
        text = (self.vault / "notes/w.md").read_text()
        self.assertRegex(text, r"- \[x\] after code ✅ \d{4}-\d{2}-\d{2}")
        self.assertIn("- [ ] in code", text)
        with self.assertRaises(b.ApiError):
            b.toggle_task("notes/w.md", t["index"], "something else")
        b.toggle_task("notes/w.md", t["index"], "after code", done=False)
        self.assertIn("- [ ] after code\n", (self.vault / "notes/w.md").read_text())

    def test_toggle_keeps_windows_line_endings(self):
        b = self.brain
        (self.vault / "notes").mkdir(exist_ok=True)
        (self.vault / "notes/win.md").write_bytes(b"---\r\ntitle: Win\r\n---\r\n# Win\r\n- [ ] one\r\n- [ ] two\r\n")
        t = next(x for x in b.list_tasks() if x["raw"] == "two")
        b.toggle_task("notes/win.md", t["index"], t["raw"])
        data = (self.vault / "notes/win.md").read_bytes()
        self.assertIn(b"- [x] two \xe2\x9c\x85", data)
        self.assertEqual(data.count(b"\r\n"), data.count(b"\n"))  # every line still ends in \r\n

    def test_add_task_and_today(self):
        b = self.brain
        today = b.now().date().isoformat()
        b.add_task("Call the vet", today)
        b.add_task("Old thing", "2020-01-01")
        o = b.today_overview()
        self.assertEqual([t["text"] for t in o["tasks"]["today"]], [f"Call the vet 📅 {today}"])
        self.assertEqual(len(o["tasks"]["overdue"]), 1)
        with self.assertRaises(ValueError):
            b.add_task("bad", "tomorrow")

    def test_weekly_review(self):
        b = self.brain
        b.add_task("Finished thing")
        t = next(x for x in b.list_tasks() if x["text"] == "Finished thing")
        b.toggle_task(t["path"], t["index"], t["raw"])
        b.do_journal("wrote today")
        r = b.week_review()
        self.assertEqual([x["text"] for x in r["done"]], ["Finished thing"])
        self.assertEqual(len(r["journal_days"]), 1)
        saved = b.save_review(0, "Good week").read_text()
        self.assertIn("Good week", saved)
        self.assertIn("✔ Finished thing", saved)
        self.assertNotIn("- [x]", saved)  # the review must not create duplicate tasks
        self.assertEqual(b.week_review(-1)["done"], [])

    def test_doctor(self):
        checks = {c["name"]: c for c in self.brain.doctor()}
        self.assertEqual(checks["Brain folder"]["status"], "ok")
        self.assertEqual(checks["Login token"]["status"], "warn")  # no token in this test
        self.assertTrue(all(c["status"] in ("ok", "warn", "fail") for c in checks.values()))

    def test_import_keep_and_folder(self):
        b = self.brain
        src = Path(tempfile.mkdtemp())
        try:
            keep = src / "Takeout" / "Keep"
            keep.mkdir(parents=True)
            (keep / "a.json").write_text(json.dumps({"title": "Shopping", "listContent": [
                {"text": "Milk", "isChecked": False}, {"text": "Eggs", "isChecked": True}],
                "labels": [{"name": "Home"}], "createdTimestampUsec": 1700000000000000}))
            (keep / "b.json").write_text(json.dumps({"title": "gone", "textContent": "x", "isTrashed": True}))
            self.assertIn("1 Google Keep", b.do_import(str(src)))
            note = next((self.vault / "notes/keep").glob("*shopping.md")).read_text()
            self.assertIn("- [ ] Milk", note)
            self.assertIn("- [x] Eggs", note)
            self.assertIn("tags: [home]", note)
            old = src / "vault"
            (old / "Sub").mkdir(parents=True)
            (old / "Note.md").write_text("# Note\n[[Other]]")
            (old / "Sub" / "plain.txt").write_text("hello")
            (old / ".obsidian").mkdir()
            (old / ".obsidian" / "x.md").write_text("skip")
            self.assertIn("imported 2 notes", b.do_import(str(old)))
            self.assertTrue((self.vault / "notes/imported/vault/Sub/plain.md").read_text().startswith("# plain"))
        finally:
            shutil.rmtree(src, ignore_errors=True)


# ------------------------------------------------------------------ HTTP server: auth, MCP, chat


class TestWhatChatLooksUp(VaultTest):
    def test_small_talk_brings_no_notes_and_no_web_search(self):
        b = load_brain(self.vault, BRAIN_CHAT_PC_URL=AI_URL + "/v1", BRAIN_SEARCH_URL=AI_URL)
        write(self.vault, "notes/settings.md", "# Brain - settings and updates\nUpdates install fast. Fly through the list at night.")
        ask = lambda text: list(b.chat_stream([{"role": "user", "content": text}], "auto", web=True))
        for text in ("Is time flying by fast?", "hello, good morning!", "tell me something funny", "I feel bored tonight"):
            SEARCH_LOG.clear()
            events = ask(text)
            self.assertEqual([e for e in events if e["type"] == "sources"], [], text)
            self.assertEqual([e for e in events if e.get("name") == "web_search" and e["args"]["query"] == text], [], text)
            self.assertNotIn(text, SEARCH_LOG)
        for text in ("what is AI?", "how fast is a cheetah?", "look up something funny"):      # these are real questions
            SEARCH_LOG.clear()
            ask(text)
            self.assertTrue(SEARCH_LOG, text)

    def test_questions_about_yourself_still_find_notes(self):
        b = load_brain(self.vault, BRAIN_OLLAMA="")
        for path, text in {"morning": "# Morning routine\nStretch, coffee.", "flight": "# Trip\nI fly to Denver on May 3.",
                           "mood": "# A good day\nFelt happy, long walk."}.items():
            write(self.vault, f"notes/{path}.md", text)
        found = lambda text: [s["path"] for s in b.build_context([{"role": "user", "content": text}], 20000)[1]]
        self.assertEqual(found("what do I do every morning?"), ["notes/morning.md"])
        self.assertEqual(found("When do I fly?"), ["notes/flight.md"])
        self.assertEqual(found("when was I last happy"), ["notes/mood.md"])
        for text in ("Good morning!", "I feel happy tonight", "is time flying by fast?"):
            self.assertEqual(found(text), [], text)

    @unittest.skipUnless(shutil.which("node"), "needs node")
    def test_obsidian_never_asks_twice_when_the_connection_drops(self):
        """The plugin reads on in the same answer: nothing twice, and the AI is asked once."""
        import subprocess
        js = """
const Module = require('module'), load = Module._load, sent = [];
const ev = (n, o) => `data: ${JSON.stringify({ ...o, n })}\\n\\n`, word = (n, text) => ev(n, { type: 'text', text });
const stub = new Proxy({ requestUrl: async r => { const b = JSON.parse(r.body); sent.push(b);
  if (sent.length === 2) throw new Error('net::ERR_NETWORK_CHANGED');
  return { status: 200, text: word(3, 'three') + ev(4, { type: 'end' }) }; } }, { get: (t, k) => k in t ? t[k] : class {} });
Module._load = function (n, ...a) { return n === 'obsidian' ? stub : load.call(this, n, ...a); };
const P = require(process.argv[1]), p = Object.create((P.default || P).prototype);
Object.assign(p, { settings: { url: 'http://x', token: 't', backend: 'auto' }, pins: [], chatId: null });
let n = 0; global.fetch = async (u, o) => { sent.push(JSON.parse(o.body)); return { ok: true, status: 200, body: { getReader: () => ({ read: async () => {
  if (!n++) return { value: new TextEncoder().encode(word(1, 'one ') + word(2, 'two ')), done: false }; throw new TypeError('network error'); } }) } }; };
let text = ''; p.chatStream([{ role: 'user', content: 'hi' }], e => text += e.text, null, false, 'job-9').then(() =>
  console.log(JSON.stringify({ text, asked: sent.filter(b => b.messages).length, rest: sent.slice(1) })));
"""
        out = subprocess.run(["node", "-e", js, str(Path(self.brain.__file__).parent / "obsidian/main.js")], capture_output=True, text=True, timeout=30)
        self.assertTrue(out.stdout, out.stderr)
        got = json.loads(out.stdout)
        self.assertEqual((got["text"], got["asked"]), ("one two three", 1))
        self.assertEqual(got["rest"], [{"job": "job-9", "from": 2}] * 2)

    def test_web_search_only_brings_notes_that_fit_well(self):
        b = load_brain(self.vault, BRAIN_OLLAMA="", BRAIN_CHAT_PC_URL=AI_URL + "/v1", BRAIN_SEARCH_URL="http://127.0.0.1:9")
        about = {"map": "Vault map", "have": "Brain features I have", "study": "Guide - Studying with the Brain", "todo": "Brain to-dos"}
        for name, title in about.items():
            write(self.vault, f"notes/{name}.md", f"# {title}\nBrain can browse the web and use local models. New models come out often.")
        write(self.vault, "notes/printer.md", "# Ender printer\nNozzle 0.4 mm.")
        write(self.vault, "notes/desk.md", "# Desk\nThe monitor is a Dell with a VESA mount.")
        b.web_search = lambda *a, **k: "1. A page"
        b.write_search_query = lambda c, h, q: q

        def used(text, web=True, scores=None):
            b.rerank = lambda q, docs: [next((v for k, v in (scores or {}).items() if d.startswith(k)), 0.1) for d in docs] if scores is not None else None
            evs = b.chat_stream([{"role": "user", "content": text}], "auto", web)
            return {x["path"][6:-3] for e in evs if e["type"] == "sources" for x in e["items"]}
        ask = "which local models are best to browse the web in 2027?"
        for scores in (None, {}):                                                # without and with the reranker
            self.assertEqual(used(ask, scores=scores), set())
            self.assertEqual(used(ask, web=False, scores=scores), set(about))    # without 🌐 the notes are what it answers from
            self.assertEqual(used("which nozzle fits an Ender printer?", scores=scores), {"printer"})      # it's what the note is called
            self.assertEqual(used("find a VESA arm for my Dell monitor", scores=scores), {"desk"})         # about the user's own things
            self.assertEqual(used("what do my notes say about local models?", scores=scores), set(about))   # asked for
        self.assertEqual(used(ask, scores={"Vault map": .9}), {"map"})
        self.assertLessEqual(len(used(ask, scores={t: .9 for t in about.values()})), 2)

    def test_sync_conflict_copies_show_up_in_status(self):
        b = self.brain
        name = "Sync conflicts"
        self.assertFalse([c for c in b.doctor() if c["name"] == name])
        write(self.vault, "notes/a.sync-conflict-20261230-101010-ABCDEFG.md", "# A\nfrom the phone")
        c = next(c for c in b.doctor() if c["name"] == name)
        self.assertEqual(c["status"], "warn")
        self.assertIn("notes/a.sync-conflict", c["detail"])

    def test_first_git_sync_to_an_empty_repo(self):
        import subprocess
        b, far = self.brain, tempfile.mkdtemp()
        run = lambda *a: subprocess.run(["git", *a], capture_output=True, text=True, check=True).stdout
        run("init", "--bare", far)
        for a in (["init"], ["config", "user.email", "a@example.org"], ["config", "user.name", "a"], ["remote", "add", "origin", far]):
            run("-C", str(self.vault), *a)
        write(self.vault, "notes/a.md", "# A")
        out = b.do_sync()
        self.assertIn("pushed", out)
        self.assertNotIn("conflict", out)
        write(self.vault, "notes/b.md", "# B")
        self.assertIn("pulled, pushed", b.do_sync())
        self.assertIn("notes/b.md", run("-C", far, "ls-tree", "-r", "--name-only", "HEAD"))
        with tempfile.TemporaryDirectory() as two:      # a second computer, with a note of its own, joins the same repo
            v2 = Path(two)
            b2 = load_brain(v2, BRAIN_OLLAMA="")
            for a in (["init"], ["config", "user.email", "a@example.org"], ["config", "user.name", "a"], ["remote", "add", "origin", far]):
                run("-C", two, *a)
            write(v2, "notes/c.md", "# C")
            self.assertIn("pulled, pushed", b2.do_sync())
            self.assertTrue((v2 / "notes/a.md").exists())
        run("-C", str(self.vault), "remote", "set-url", "origin", "/nowhere/at/all")
        self.assertNotIn("conflict", load_brain(self.vault, BRAIN_OLLAMA="").do_sync())

    def test_one_everyday_word_doesnt_make_a_note_relevant(self):
        b = load_brain(self.vault, BRAIN_OLLAMA="")
        for i in range(12):
            write(self.vault, f"notes/n{i}.md", f"# Gadget {i}\nThe battery of this one is okay.")
        write(self.vault, "notes/drone.md", "# Kitchen shelf\nThe drone has a spare battery.")
        write(self.vault, "notes/battery.md", "# Battery care\nKeep it cool.")
        found = lambda text: {s["path"] for s in b.build_context([{"role": "user", "content": text}], 20000)[1]}
        got = found("which battery fits the drone?")
        self.assertIn("notes/drone.md", got)                    # has the word that matters
        self.assertIn("notes/battery.md", got)                  # it's in the title
        self.assertFalse({p for p in got if p.startswith("notes/n")})   # only a word that half the notes have
        self.assertTrue(found("battery"))                       # the only word: then it counts


class TestTwoAtOnce(VaultTest):
    def test_indexing_tries_again_when_the_index_is_locked(self):
        """SQLite can refuse at once, without waiting, while another thread writes. An unfinished read makes that happen every time."""
        for i in range(50):
            write(self.vault, f"notes/a{i}.md", "# A\nsome words")
        con = self.brain.reindex()
        other = sqlite3.connect(self.brain.INDEX, check_same_thread=False)
        unfinished = con.execute("SELECT path FROM docs")
        unfinished.fetchone()
        other.execute("INSERT OR REPLACE INTO meta VALUES('test', '1')")
        write(self.vault, "notes/b.md", "# B\nother words")
        threading.Timer(.3, other.commit).start()
        self.assertIn("notes/b.md", self.brain.levels(self.brain.reindex()))
        other.close()


class TestServer(VaultTest):
    env = {"BRAIN_TOKEN": "owner-token", "BRAIN_LOCAL_AI_TOKEN": "local-token", "BRAIN_AGENT_TOKEN": "agent-token",
           "BRAIN_BRIEFING_TIME": "off",   # the worker would write the ☀️ brief by itself in the morning
           "BRAIN_OLLAMA": AI_URL, "BRAIN_CHAT_NAS_MODEL": "fake-model", "BRAIN_QUIET_LOG": "1"}

    def setUp(self):
        super().setUp()
        write(self.vault, "notes/pub.md", "# Public\ngraphics card")
        write(self.vault, "notes/loc.md", "---\nprivate: local\n---\n# Local\ngraphics card zebra")
        write(self.vault, "notes/sec.md", "---\nprivate: true\n---\n# Secret\ngraphics card flamingo")
        import socket
        with socket.socket() as s:
            s.bind(("127.0.0.1", 0))
            self.port = s.getsockname()[1]
        threading.Thread(target=self.brain.mcp_http, args=("127.0.0.1", self.port, "owner-token"), daemon=True).start()
        for _ in range(50):
            try:
                urllib.request.urlopen(f"http://127.0.0.1:{self.port}/health", timeout=1)
                break
            except OSError:
                time.sleep(0.1)

    def call(self, path, token=None, body=None, method=None):
        req = urllib.request.Request(f"http://127.0.0.1:{self.port}{path}", method=method,
                                     data=json.dumps(body).encode() if body is not None else None,
                                     headers={"Content-Type": "application/json",
                                              **({"Authorization": f"Bearer {token}"} if token else {})})
        try:
            with urllib.request.urlopen(req, timeout=10) as r:
                return r.status, r.read().decode()
        except urllib.error.HTTPError as e:
            return e.code, e.read().decode()

    def mcp_search(self, token):
        return self.call("/mcp", token, {"jsonrpc": "2.0", "id": 1, "method": "tools/call", "params": {
            "name": "search_brain", "arguments": {"query": "graphics card zebra flamingo", "mode": "keyword"}}})

    def test_agent_token_is_mcp_only_and_sees_normal_notes_only(self):
        code, body = self.mcp_search("agent-token")
        self.assertEqual(code, 200)
        self.assertIn("pub.md", body)
        self.assertNotIn("loc.md", body)
        self.assertNotIn("sec.md", body)
        self.assertEqual(self.call("/api/notes", "agent-token")[0], 401)

    def chat_events(self, body, leave_after=None):
        """Read /api/chat like the web app does; hang up after `leave_after` events."""
        req = urllib.request.Request(f"http://127.0.0.1:{self.port}/api/chat", json.dumps(body).encode(),
                                     {"Content-Type": "application/json", "Authorization": "Bearer owner-token"})
        got = []
        with urllib.request.urlopen(req, timeout=10) as r:
            for line in r:
                if line.startswith(b"data:"):
                    got.append(json.loads(line[5:]))
                    if len(got) == leave_after:
                        break
        return got

    def test_a_dropped_chat_can_be_picked_up_again(self):
        go, runs, closed = threading.Event(), [], threading.Event()

        def slow(*a, **k):
            runs.append(1)
            try:
                yield {"type": "text", "text": "one "}
                yield {"type": "text", "text": "two "}
                go.wait(10)
                yield {"type": "text", "text": "three"}
                yield {"type": "done"}
            finally:
                closed.set()
        self.brain.chat_stream = slow
        ask = {"messages": [{"role": "user", "content": "hi"}], "job": "job-1"}
        first = self.chat_events(ask, leave_after=2)              # the phone loses its connection
        self.assertEqual([e["n"] for e in first], [1, 2])
        go.set()                                                  # the answer is finished while nobody is listening
        rest = self.chat_events({"job": "job-1", "from": 2})
        self.assertEqual([e.get("text") for e in first + rest if e["type"] == "text"], ["one ", "two ", "three"])
        self.assertEqual(rest[-1]["type"], "end")
        self.assertEqual(len(self.chat_events({**ask, "from": 0})), 5)      # asked again from the start: the same answer...
        self.assertEqual(len(runs), 1)                            # ...the AI wasn't asked twice
        self.assertEqual(self.call("/api/chat", "owner-token", {"job": "gone", "from": 3})[0], 410)   # Brain restarted in between
        self.assertEqual(self.call("/api/chat", None, {"job": "job-1", "from": 0})[0], 401)
        # the app was closed and opened again: read it all from the start, but never start a new answer
        self.assertEqual(self.chat_events({"job": "job-1", "from": 0, "resume": True})[0]["text"], "one ")
        self.assertEqual(self.call("/api/chat", "owner-token", {"job": "gone", "from": 0, "resume": True})[0], 410)
        self.assertEqual(len(runs), 1)

    def test_a_finished_answer_is_saved_even_if_nobody_comes_back(self):
        b, go = self.brain, threading.Event()

        def slow(*a, **k):
            yield {"type": "backend", "name": "pc", "label": "PC", "model": "x/qwen"}
            yield {"type": "sources", "items": [{"path": "notes/pub.md", "title": "Public"}]}
            go.wait(5)
            yield {"type": "text", "text": "<think>hm</think>It is done."}
        b.chat_stream = slow
        cid = "20261231-101010-abcdef"
        ask = {"messages": [{"role": "user", "content": "hi"}], "job": "save-1", "id": cid}
        self.chat_events(ask, leave_after=1)
        go.set()
        for _ in range(50):
            if (b.CHATS_DIR / f"{cid}.json").exists():
                break
            time.sleep(0.05)
        c = b.load_chat(cid)
        self.assertEqual([m["content"] for m in c["messages"]], ["hi", "It is done."])
        self.assertEqual((c["messages"][1]["via"], c["job"]), ("PC · qwen", "save-1"))
        # the app does come back and saves it too: that's the same answer, not another device's
        mine = [{"role": "user", "content": "hi"}, {"role": "assistant", "content": "It is done. "}]
        r = json.loads(self.call("/api/chats", "owner-token", {"id": cid, "messages": mine, "job": "save-1", "base": 0}, "PUT")[1])
        self.assertNotIn("messages", r)
        self.assertEqual(len(b.load_chat(cid)["messages"]), 2)
        # carried on with after it was cut off: one longer answer
        b.chat_stream = lambda *a, **k: (e for e in [{"type": "text", "text": " And more."}])
        self.chat_events({"messages": mine, "job": "save-2", "id": cid, "continue": True, "base": r["updated"]})
        self.assertEqual([m["content"] for m in b.load_chat(cid)["messages"]], ["hi", "It is done. And more."])
        # deleted while it was being answered: it stays deleted
        base = b.load_chat(cid)["updated"]
        b.delete_chat(cid)
        self.chat_events({"messages": mine + ask["messages"], "job": "save-3", "id": cid, "base": base})
        self.assertFalse((b.CHATS_DIR / f"{cid}.json").exists())

    def test_two_devices_in_one_chat_keep_both(self):
        b = self.brain
        q = lambda *texts: [{"role": "user" if i % 2 == 0 else "assistant", "content": x} for i, x in enumerate(texts)]
        texts = lambda: [m["content"] for m in b.load_chat(cid)["messages"]]
        first = b.store_chat(None, q("a", "A"))
        cid, base = first["id"], first["updated"]
        phone = b.store_chat(cid, q("a", "A", "phone?", "yes"), base=base)
        self.assertNotIn("messages", phone)
        pc = b.store_chat(cid, q("a", "A", "pc?", "sure"), base=base)            # the PC didn't know about the phone's
        self.assertEqual([m["content"] for m in pc["messages"]], ["a", "A", "phone?", "yes", "pc?", "sure"])
        self.assertEqual(texts(), ["a", "A", "phone?", "yes", "pc?", "sure"])
        b.store_chat(cid, q("pc?", "sure", "more?", "ok"), base=base)              # a device that only has the newest messages
        self.assertEqual(texts(), ["a", "A", "phone?", "yes", "pc?", "sure", "more?", "ok"])
        now_ = b.load_chat(cid)["updated"]
        b.store_chat(cid, q("a", "A2"), base=now_)                                # asked again on a device that's up to date: replaced
        self.assertEqual(texts(), ["a", "A2"])

    def test_stop_hangs_up_on_a_silent_ai(self):
        import socket
        with socket.create_server(("127.0.0.1", 0)) as srv:
            srv.settimeout(5)
            url = f"http://127.0.0.1:{srv.getsockname()[1]}/v1"

            def ask():
                self.brain.http_json(url + "/chat/completions", {}, timeout=60, stream=True)
                yield {"type": "done"}
            job = self.brain.ChatJob(ask())
            con, _ = srv.accept()
            con.settimeout(5)
            con.recv(65536)
            t = time.time()
            job.stop()
            while con.recv(65536):       # the AI's side: the line goes dead
                pass
            self.assertLess(time.time() - t, 2)
            con.close()

    def test_stop_and_nobody_listening_end_a_chat(self):
        def endless(*a, **k):
            try:
                while True:
                    yield {"type": "text", "text": "x"}
                    time.sleep(0.02)
            finally:
                ended.set()
        self.brain.chat_stream = endless
        ended = threading.Event()
        self.chat_events({"messages": [], "job": "job-2"}, leave_after=1)
        self.assertFalse(ended.wait(0.3))                         # keeps going for a phone that comes back
        self.assertEqual(self.call("/api/chat/stop", "owner-token", {"job": "job-2"})[0], 200)
        self.assertTrue(ended.wait(3))
        ended.clear()
        self.brain.CHAT_JOB_WAIT = 0.2
        self.chat_events({"messages": [], "job": "job-3"}, leave_after=1)
        self.assertTrue(ended.wait(3))                            # nobody came back
        self.assertEqual(self.call("/api/chat/stop", None, {"job": "job-3"})[0], 401)

    def events(self, after, chats="1"):
        return self.brain.web_api("GET", "alerts/events", {"after": [str(after)], "chats": [chats]}, {})["events"]

    def test_the_phone_hears_about_an_answer_nobody_is_reading(self):
        b = self.brain
        seq = b.web_api("GET", "alerts/events", {}, {})["seq"]
        gate = threading.Event()

        def slow(*a, **k):
            yield {"type": "text", "text": "Done."}
            gate.wait(5)
            yield {"type": "done"}
        b.chat_stream = slow
        ask = {"messages": [{"role": "user", "content": "Plan my  week"}], "id": "20270102-101010-abc123"}
        gate.set()
        self.chat_events({**ask, "job": "n-1"})
        self.assertEqual(self.events(seq), [])                       # you were watching
        gate.clear()
        self.chat_events({**ask, "job": "n-2"}, leave_after=1)
        self.assertEqual(self.call("/api/chat/away", "owner-token", {"job": "n-2", "away": True})[0], 200)
        self.assertEqual(self.call("/api/chat/away", None, {"job": "n-2", "away": True})[0], 401)
        gate.set()
        for _ in range(50):
            if self.events(seq): break
            time.sleep(0.05)
        ev = self.events(seq)
        self.assertEqual([(e["title"], e["message"], e["kind"], e["chat"]) for e in ev], [("Your answer is ready", "Plan my week", "chat", ask["id"])])
        self.assertEqual(self.events(seq, "0"), [])                  # an older app would take it for weather
        gate.clear()
        self.chat_events({**ask, "job": "n-3"}, leave_after=1)
        for away in (True, False):                                   # left, and came back
            self.call("/api/chat/away", "owner-token", {"job": "n-3", "away": away})
        gate.set(); time.sleep(0.4)
        self.assertEqual(len(self.events(seq)), 1)

    def test_an_update_waits_for_the_answer(self):
        b = self.brain
        gate, exits, real, real_sleep = threading.Event(), [], b.os._exit, b.time.sleep
        b.os._exit = lambda code: exits.append(code)
        self.addCleanup(setattr, b.os, "_exit", real)
        b.chat_stream = lambda *a, **k: (e for e in [{"type": "text", "text": "x"}] if gate.wait(5))
        threading.Thread(target=lambda: self.chat_events({"messages": [], "job": "w-1"}), daemon=True).start()
        for _ in range(50):
            if b.answers_running(): break
            time.sleep(0.02)
        b.restart_when_quiet(); b.restart_when_quiet()
        time.sleep(0.5)
        self.assertEqual(exits, [])
        gate.set()
        for _ in range(100):
            if exits: break
            time.sleep(0.05)
        time.sleep(0.2)
        self.assertEqual(exits, [0])                                 # once

    def test_no_login_at_home_only_when_turned_on(self):
        b = self.brain
        home = lambda path="/api/notes", body=None, method=None: self.call(path, "home", body, method)[0]
        self.assertEqual(home(), 401)                                            # off by default
        self.assertEqual(home("/api/login/home", {"on": True}), 401)
        code, out = self.call("/api/login/home", "owner-token", {"on": True})
        self.assertEqual((code, json.loads(out)["here"]), (200, True))
        self.assertEqual(home(), 200)
        self.assertEqual(self.call("/api/notes")[0], 401)                        # the page has to ask for it
        self.assertEqual(json.loads(self.call("/api/login/home")[1]), {"home": True})
        self.assertEqual(home("/api/alerts/events?wait=0&chats=1"), 200)         # the Android app's notifications
        for path in ("/mcp", "/api/login/code"):                                 # AI apps, and codes that work everywhere
            self.assertIn(home(path, {"jsonrpc": "2.0", "id": 1, "method": "tools/list"}), (401, 403), path)
        for _ in range(12):
            self.call("/mcp", "home", {})
        self.assertEqual(home(), 200)                                            # not counted as wrong tokens
        self.assertEqual(self.mcp_search("agent-token")[0], 200)                 # an agent lives here: the token again
        self.assertEqual(home(), 401)
        self.assertEqual(self.call("/api/notes", "owner-token")[0], 200)
        again = type(b.home_login)()
        self.assertTrue(again.on)                                                # kept after a restart
        self.assertFalse(again.near("127.0.0.1", self.heads()))

    def heads(self, host="192.168.0.10:8765", **more):
        import email.message
        m = email.message.Message(); m["Host"] = host
        for k, v in more.items():
            m[k.replace("_", "-")] = v
        return m

    def test_who_is_at_home(self):
        b = self.brain
        h = type(b.home_login)()
        h.gateway = lambda: "172.18.0.1"
        near = lambda peer, *a, **k: h.near(peer, self.heads(*a, **k))
        for peer in ("192.168.0.50", "10.1.2.3", "100.101.102.103", "::ffff:192.168.0.50", "fd7a:115c:a1e0::5"):
            self.assertTrue(near(peer), peer)
        for peer in ("203.0.113.9", "172.18.0.1", "172.18.0.7", "100.1.2.3", "2001:db8::1", "x", ""):
            self.assertFalse(near(peer), peer)
        lan = "192.168.0.50"
        for name in ("nas:8765", "nas.local", "box.tail1.ts.net:8443", "[fd7a:115c:a1e0::5]:8765"):
            self.assertTrue(near(lan, name), name)
        for name in ("evil.example", "evil.example:8765", "203.0.113.9", "", "[x"):        # a website's own name pointed at the brain
            self.assertFalse(near(lan, name), name)
        self.assertFalse(near(lan, Origin="http://evil.example"))
        self.assertFalse(near(lan, Origin="http://localhost")); self.assertFalse(near(lan, Origin="null"))
        self.assertTrue(near(lan, Origin="http://192.168.0.10:8765"))
        self.assertFalse(near(lan, X_Forwarded_For="203.0.113.9")); self.assertFalse(near(lan, CF_Connecting_IP="203.0.113.9"))
        self.assertFalse(near(lan, X_Forwarded_For="192.168.0.9, 203.0.113.9"))
        ts = dict(host="box.tail1.ts.net:8443", X_Forwarded_For="100.101.102.103")
        self.assertTrue(near("172.18.0.1", **ts, Tailscale_User_Login="me"))                  # tailscale serve
        self.assertFalse(near("172.18.0.1", **ts))
        self.assertFalse(near("172.18.0.1", **ts, Tailscale_User_Login="me", Tailscale_Funnel_Request="?1"))
        self.assertFalse(near("172.18.0.1", "box.tail1.ts.net", X_Forwarded_For="203.0.113.9", Tailscale_User_Login="me"))

    def test_clean_up(self):
        b = self.brain
        long = "This one says quite enough to count as a real note about "
        def put(path, text, days=0):
            p = b.VAULT / path; p.parent.mkdir(parents=True, exist_ok=True); p.write_text(text, encoding="utf-8")
            t = time.time() - days * 86400; os.utime(p, (t, t)); self.addCleanup(p.unlink, missing_ok=True)
        put("notes/cl-blank.md", "---\ntitle: Blank\n---\n\n# Blank\n\n\n<!-- brain:related -->\n## Related\n- [[cl-old]]\n<!-- /brain:related -->\n")
        put("notes/cl-photo.md", "# Photo\n![[a.jpg]]\n"); put("notes/cl-pin.md", "# Door\n4711\n")
        put("notes/cl-short.md", "# Nas\nFour drives.\n"); put("notes/cl-todo.md", "# Todo\n- [ ] call\n", 400); put("memory/cl-fact.md", "likes tea\n", 400)
        put("notes/cl-a.md", "# Trip\n" + long + "a trip\n", 300); put("inbox/cl-a.md", "---\ntags: [x]\n---\n# Trip\n" + long + "a trip\n", 10)
        put("notes/cl-old.md", "# Old one\n" + long + "old things\n", 400)
        put("notes/cl-linked.md", "# Linked\n" + long + "linked things\n", 400)
        put("notes/cl-new.md", "# New\n" + long + "new things, see [[cl-linked]]\n")
        put("journal/2020-01-01.md", "# Day\n" + long + "a day\n", 900)
        code, out = self.call("/api/cleanup", "owner-token"); found = json.loads(out)
        mine = {k: [n["path"] for n in v if "cl-" in n["path"] or "journal" in n["path"]] for k, v in found.items()}
        self.assertEqual(mine, {"empty": ["notes/cl-blank.md"], "copies": ["inbox/cl-a.md"], "old": ["notes/cl-old.md"]})
        self.assertEqual([n["keep"] for n in found["copies"] if "cl-a" in n["path"]], ["notes/cl-a.md"])
        pick = [{"path": n["path"], "hash": n["hash"]} for v in found.values() for n in v if "cl-" in n["path"]]
        put("notes/cl-old.md", "# Old one\n" + long + "old things, and something new\n", 400)      # changed since the page was opened
        pick += [{"path": "notes/cl-new.md", "hash": "x"}, {"path": "../secret.md", "hash": "x"}]
        code, out = self.call("/api/cleanup", "owner-token", {"notes": pick}); got = json.loads(out)
        self.assertEqual((code, sorted(got["deleted"])), (200, ["inbox/cl-a.md", "notes/cl-blank.md"]))
        self.assertEqual(sorted(got["kept"]), ["../secret.md", "notes/cl-new.md", "notes/cl-old.md"])
        self.assertTrue((b.VAULT / "notes/cl-old.md").exists() and (b.VAULT / "notes/cl-a.md").exists())
        back = {n["path"]: n["version"] for n in json.loads(self.call("/api/history/deleted", "owner-token")[1])["notes"]}
        self.assertEqual(self.call("/api/history/restore", "owner-token", {"id": back["inbox/cl-a.md"]})[0], 200)
        self.assertIn("a trip", (b.VAULT / "inbox/cl-a.md").read_text(encoding="utf-8"))
        self.assertEqual(self.call("/api/cleanup", "owner-token", {"notes": []})[0], 400)
        self.assertEqual(self.call("/api/cleanup")[0], 401)
        for folder in ("notes", "inbox"):                       # two notes with one name, deleted in the same second
            put(folder + "/cl-twin.md", folder + "\n"); b.trash_note(b.VAULT / folder / "cl-twin.md")
        self.assertEqual(len(list((b.VAULT / ".trash").glob("*cl-twin*"))), 2)

    def test_log_in_with_a_code(self):
        b = self.brain
        self.assertEqual(self.call("/api/login/code", None, {})[0], 401)
        self.assertEqual(self.call("/api/login/code", "agent-token", {})[0], 401)
        made = json.loads(self.call("/api/login/code", "owner-token", {})[1])
        self.assertRegex(made["code"], r"^[A-Z2-9]{4}-[A-Z2-9]{4}$")
        state = lambda c: b.web_api("GET", "login/code", {"code": [c]}, {})["state"]
        self.assertEqual(state(made["code"]), "waiting")
        code, out = self.call("/api/login", None, {"code": made["code"].lower().replace("-", " ")})
        self.assertEqual((code, json.loads(out)), (200, {"token": "owner-token"}))
        self.assertEqual(state(made["code"]), "used")
        self.assertEqual(self.call("/api/login", None, {"code": made["code"]})[0], 403)       # once
        new = b.login_code.new()["code"]
        b.login_code.until = time.time() - 1
        self.assertEqual(self.call("/api/login", None, {"code": new})[0], 403)                # too late
        new = b.login_code.new()["code"]
        for _ in range(5):
            self.assertEqual(self.call("/api/login", None, {"code": "WRONG"})[0], 403)
        self.assertEqual(self.call("/api/login", None, {"code": new})[0], 403)                # 5 wrong tries end it
        b.login_guard.fails.clear(); new = b.login_code.new()["code"]
        self.assertEqual(self.call("/api/login", None, {"code": None})[0], 403)
        self.assertEqual(self.call("/api/login", None, {"code": ""})[0], 403)
        b.web_api("DELETE", "login/code", {}, {})
        self.assertEqual(self.call("/api/login", None, {"code": new})[0], 403)                # closed on the other device
        self.assertEqual(self.call("/api/login", None, {"code": ""})[0], 403)                 # no code isn't the code

    def test_auth(self):
        self.assertEqual(self.call("/api/notes")[0], 401)
        self.assertEqual(self.call("/api/notes", "wrong")[0], 401)
        self.assertEqual(self.call("/api/notes", "local-token")[0], 401)  # local-AI key can't open the web app
        self.assertEqual(self.call("/api/notes", "owner-token")[0], 200)
        self.assertEqual(self.mcp_search("wrong")[0], 401)
        self.assertEqual(self.call("/api/note?path=../../etc/passwd", "owner-token")[0], 400)

    def test_security_headers_and_wrong_token_lockout(self):
        with urllib.request.urlopen(f"http://127.0.0.1:{self.port}/", timeout=5) as r:
            html, h = r.read(), r.headers
        csp = h["Content-Security-Policy"]
        self.assertIn("frame-ancestors 'none'", csp)
        self.assertNotIn("unsafe-inline' ;", csp.split("script-src")[1].split(";")[0] + " ;")   # scripts only by hash
        import base64, hashlib, re as _re
        for script in _re.findall(rb"<script>(.*?)</script>", html, _re.S):
            self.assertIn(base64.b64encode(hashlib.sha256(script).digest()).decode(), csp)
        self.assertNotIn(b'onclick="', html)                                 # inline handlers wouldn't run
        self.assertEqual((h["X-Frame-Options"], h["Referrer-Policy"], h["Cache-Control"]), ("DENY", "no-referrer", "no-store"))
        with urllib.request.urlopen(f"http://127.0.0.1:{self.port}/health", timeout=5) as r:
            self.assertEqual(sorted(json.loads(r.read())), ["boot", "ok"])              # no folder names for strangers
        req = urllib.request.Request(f"http://127.0.0.1:{self.port}/api/notes", headers={"Authorization": "Bearer owner-token"})
        with urllib.request.urlopen(req, timeout=5) as r:
            self.assertEqual(r.headers["Cache-Control"], "no-store")
        for _ in range(10):
            self.assertEqual(self.call("/api/notes", "guess")[0], 401)
        code, body = self.call("/api/notes", "owner-token")                  # locked out, even with the right token
        self.assertEqual(code, 429)
        self.assertIn("Too many", body)
        self.assertTrue(any(c["name"] == "Wrong logins" for c in self.brain.doctor()))
        self.brain.login_guard.until.clear()
        self.assertEqual(self.call("/api/notes", "owner-token")[0], 200)

    def test_obsidian_app_may_call_api_but_other_sites_may_not(self):
        def preflight(origin):
            req = urllib.request.Request(f"http://127.0.0.1:{self.port}/api/chat", method="OPTIONS",
                                         headers={"Origin": origin, "Access-Control-Request-Method": "POST"})
            try:
                with urllib.request.urlopen(req, timeout=5) as r:
                    return r.status, r.headers.get("Access-Control-Allow-Origin")
            except urllib.error.HTTPError as e:
                return e.code, e.headers.get("Access-Control-Allow-Origin")
        self.assertEqual(preflight("app://obsidian.md"), (204, "app://obsidian.md"))
        self.assertEqual(preflight("capacitor://localhost")[0], 204)
        self.assertEqual(preflight("https://evil.example"), (403, None))

    def test_mcp_clearance_by_token(self):
        _, cloud = self.mcp_search("owner-token")
        _, local = self.mcp_search("local-token")
        self.assertIn("pub.md", cloud)
        self.assertNotIn("loc.md", cloud)
        self.assertNotIn("sec.md", cloud)
        self.assertIn("loc.md", local)
        self.assertNotIn("sec.md", local)

    def test_save_conflict(self):
        for _ in range(5):   # the server's start-up Related-links pass can rewrite the note in between: read it again then
            _, note = self.call("/api/note?path=notes/pub.md", "owner-token")
            mtime = json.loads(note)["mtime"]
            status = self.call("/api/note", "owner-token", {"path": "notes/pub.md", "text": "# A", "mtime": mtime}, "PUT")[0]
            if status == 200:
                break
            time.sleep(0.3)
        self.assertEqual(status, 200)
        self.assertEqual(self.call("/api/note", "owner-token", {"path": "notes/pub.md", "text": "# B", "mtime": mtime}, "PUT")[0], 409)

    def test_save_after_only_automatic_links_changed(self):
        _, note = self.call("/api/note?path=notes/pub.md", "owner-token")
        n = json.loads(note)
        time.sleep(0.01)
        # the NAS adds its Related section while the note is open in the browser
        p = self.vault / "notes/pub.md"
        p.write_text(p.read_text() + "\n<!-- brain:related -->\n## Related\n- [[x]]\n<!-- /brain:related -->\n")
        ok = self.call("/api/note", "owner-token", {"path": "notes/pub.md", "text": "# Public\nedited", "mtime": n["mtime"], "hash": n["hash"]}, "PUT")
        self.assertEqual(ok[0], 200)
        # a real edit from elsewhere is still a conflict
        p.write_text("# Public\nchanged on phone")
        bad = self.call("/api/note", "owner-token", {"path": "notes/pub.md", "text": "# mine", "mtime": n["mtime"], "hash": json.loads(ok[1])["hash"]}, "PUT")
        self.assertEqual(bad[0], 409)

    def test_web_app_takes_android_shares(self):
        status, page = self.call("/")
        self.assertEqual(status, 200)
        self.assertIn("BrainAndroid.takeShare", page)
        self.assertIn('"brainshare"', page)
        fn = page[page.index("async function takeAndroidShare"):]
        fn = fn[:fn.index("\n}\n")]
        self.assertIn('api("POST", "share"', fn)
        # a share that arrives while the login screen is up waits for login instead of being lost
        login = page[page.index("function showLogin"):]
        login = login[:login.index("\n}\n")]
        self.assertIn("S.ready = false", login)
        self.assertIn('addEventListener("brainshare", () => { if (S.ready)', page)
        self.assertIn("if (!S.ready", fn)
        jpeg = ("data:image/jpeg;base64,/9j/4AAQSkZJRgABAQEASABIAAD/2wBDAP////////////////////////////////"
                "//////////////////////////////////////////////////////wgALCAABAAEBAREA/8QAFBABAAAAAAAAAAAAAAAAAAAAAP/aAAgBAQABPxA=")
        status, body = self.call("/api/share", "owner-token", {"title": "", "text": "caption",
                                                                "file": {"name": "p.jpg", "data": jpeg}})
        self.assertEqual(status, 200)
        path = json.loads(body)["path"]
        self.assertTrue(path.startswith("inbox/"), path)
        note = (self.vault / path).read_text()
        self.assertIn("![[", note)
        self.assertIn("caption", note)

    def test_history_share_and_memory_routes(self):
        tok = "owner-token"
        self.brain.history_scan()
        _, note = self.call("/api/note?path=notes/pub.md", tok)
        n = json.loads(note)
        self.call("/api/note", tok, {"path": "notes/pub.md", "text": "# Public\nnew text", "mtime": n["mtime"], "hash": n["hash"]}, "PUT")
        code, out = self.call("/api/history?path=notes/pub.md", tok)
        vs = json.loads(out)["versions"]
        self.assertEqual(code, 200)
        self.assertGreaterEqual(len(vs), 1)
        code, out = self.call("/api/history/restore", tok, {"id": vs[-1]["id"]}, "POST")
        self.assertEqual(code, 200)
        self.assertIn("graphics card", (self.vault / "notes/pub.md").read_text())
        code, out = self.call("/api/share", tok, {"text": "remember this idea"}, "POST")
        self.assertEqual(code, 200)
        self.assertTrue((self.vault / json.loads(out)["path"]).exists())
        self.assertEqual(self.call("/api/history?path=notes/pub.md", "local-token")[0], 401)  # history is owner-only
        code, out = self.call("/api/chat/memories", tok, {"messages": [{"role": "user", "content": "I have an iPhone 11"}]}, "POST")
        self.assertEqual(code, 200)

    def test_huge_request_refused(self):
        try:
            code, _ = self.call("/api/new", "owner-token", {"text": "x" * (41 * 2**20)}, "POST")
        except urllib.error.URLError:
            code = "connection closed"  # the server refused without reading the whole upload: also fine
        self.assertIn(code, (400, "connection closed"))
        self.assertEqual(list((self.vault / "inbox").glob("*.md")), [])  # nothing was saved

    def test_chat_streams_and_never_sends_private_notes(self):
        CHAT_LOG.clear()
        code, out = self.call("/api/chat", "owner-token",
                              {"messages": [{"role": "user", "content": "hi"}, {"role": "assistant", "content": ""},
                                            {"role": "user", "content": "graphics card zebra flamingo"}]})
        self.assertEqual(code, 200)
        events = [json.loads(l[5:]) for l in out.splitlines() if l.startswith("data:")]
        self.assertEqual(events[0]["type"], "backend")
        self.assertEqual("".join(e["text"] for e in events if e["type"] == "text"), "Hello from the fake AI.")
        system, typed = told(CHAT_LOG[-1]).split("[The user's message]")   # what the brain added, without the question itself
        self.assertIn("zebra flamingo", typed)
        self.assertIn("zebra", system)          # local notes are fine for local AI
        self.assertNotIn("flamingo", system)    # private notes never go to any AI
        self.assertTrue(all(m["content"] for m in CHAT_LOG[-1]["messages"]))  # no empty messages sent

    def test_morning_brief_gives_the_ai_today_without_private_notes(self):
        today = self.brain.now().date().isoformat()
        write(self.vault, "notes/chores.md", f"# Chores\n- [ ] Call the vet 📅 {today} ⏰ 14:30\n")
        write(self.vault, "notes/secret.md", f"---\nprivate: true\n---\n# Secret\n- [ ] Buy flamingo ring 📅 {today}\n")
        CHAT_LOG.clear()
        code, out = self.call("/api/chat", "owner-token", {"messages": [{"role": "user", "content": "☀️ Brief me on today"}]})
        self.assertEqual(code, 200)
        events = [json.loads(l[5:]) for l in out.splitlines() if l.startswith("data:")]
        self.assertIn({"type": "tool", "name": "today", "args": {}}, events)
        system = told(CHAT_LOG[-1])
        self.assertIn("Due today: Call the vet at 14:30", system)
        self.assertIn("a task in a private note", system)
        self.assertNotIn("flamingo", system)               # private notes never go to any AI
        self.assertNotIn("tools", CHAT_LOG[-1])            # a quick answer: no tool rounds
        CHAT_LOG.clear()
        self.call("/api/chat", "owner-token", {"messages": [{"role": "user", "content": "how do briefs work in law?"}]})
        self.assertNotIn("Due today:", told(CHAT_LOG[-1]))   # only when asked for the brief

    def test_brief_on_the_today_page_is_written_once_a_day(self):
        today = self.brain.now().date().isoformat()
        write(self.vault, "notes/chores.md", f"# Chores\n- [ ] Call the vet 📅 {today} ⏰ 14:30\n")
        CHAT_LOG.clear()
        code, out = self.call("/api/brief", "owner-token")
        self.assertEqual((code, json.loads(out)["status"]), (200, "writing"))
        for _ in range(50):
            b = json.loads(self.call("/api/brief", "owner-token")[1])
            if b["status"] != "writing":
                break
            time.sleep(0.1)
        self.assertEqual(b["status"], "ready")
        self.assertTrue(b["text"])
        sent = json.dumps(CHAT_LOG[-1]["messages"])
        self.assertIn("Call the vet at 14:30", sent)
        n = len(CHAT_LOG)
        self.assertEqual(json.loads(self.call("/api/brief", "owner-token")[1])["status"], "ready")
        self.assertEqual(len(CHAT_LOG), n)                  # kept for the day, not written again
        self.assertEqual(self.call("/api/brief", "local-token")[0], 401)   # owner only

    def test_auto_model_choice_skips_embedding_models(self):
        b = self.brain
        real = b.http_json
        b.http_json = lambda url, *a, **k: {"data": [{"id": "nomic-embed-text:latest"}, {"id": "qwen3:14b"}]} if url.endswith("/models") else real(url, *a, **k)
        try:
            st = b.backend_status({"name": "pc", "label": "PC", "url": "http://x/v1", "model": "", "key": ""}, fresh=True)
            self.assertEqual(st["model"], "qwen3:14b")
        finally:
            b.http_json = real

    def test_pictures_use_the_picked_vision_model(self):
        img = "data:image/png;base64,iVBORw0KGgo="
        msg = [{"role": "user", "content": "what's this?", "images": [img]}]
        b = load_brain(self.vault, BRAIN_CHAT_PC_URL=AI_URL + "/v1")
        real = b.http_json
        caps = {"qwen3:14b": ["completion", "tools"], "llava:7b": ["completion", "vision"]}
        b.http_json = lambda url, payload=None, *a, **k: ({"capabilities": caps[payload["model"]]}
                                                           if url.endswith("/api/show") else real(url, payload, *a, **k))
        try:
            CHAT_LOG.clear()
            events = list(b.chat_stream(msg, "pc:llava:7b"))      # no BRAIN_VISION_MODEL, but the picked model can see
            self.assertEqual(events[0], {"type": "backend", "name": "pc", "label": events[0]["label"], "model": "llava:7b"})
            self.assertEqual(CHAT_LOG[-1]["model"], "llava:7b")
            events = list(b.chat_stream(msg, "pc:qwen3:14b"))     # a text-only model, and nothing else to use
            self.assertEqual(events[0]["type"], "error")
            self.assertIn("can't look at pictures", events[0]["message"])
            b.VISION_MODEL = "llava:7b"                            # with a default picture model, that one answers
            CHAT_LOG.clear()
            list(b.chat_stream(msg, "pc:qwen3:14b"))
            self.assertEqual(CHAT_LOG[-1]["model"], "llava:7b")
        finally:
            b.http_json = real

    def test_web_search_only_when_turned_on(self):
        b = load_brain(self.vault, BRAIN_CHAT_PC_URL=AI_URL + "/v1", BRAIN_SEARCH_URL=AI_URL)
        msg = [{"role": "user", "content": "who is natsu?"}]
        CHAT_LOG.clear(); SEARCH_LOG.clear()
        events = list(b.chat_stream(msg, "auto"))                     # web off: no web tool offered
        self.assertFalse(any(t["function"]["name"] == "web_search" for t in CHAT_LOG[-1].get("tools", [])))
        events = list(b.chat_stream(msg, "auto", web=True))
        self.assertIn({"type": "tool", "name": "web_search", "args": {"query": "who is natsu?"}}, events)  # searched up front
        self.assertEqual(SEARCH_LOG, ["who is natsu?"])                 # the model's own identical search isn't repeated
        self.assertIn("https://example.org/natsu", told(CHAT_LOG[1]))  # results in the first prompt
        tool_msg = next(m for m in CHAT_LOG[-1]["messages"] if m.get("role") == "tool")
        self.assertIn("https://example.org/natsu", tool_msg["content"])
        self.assertIn("web_search", told(CHAT_LOG[-1]))  # the system prompt mentions it
        self.assertIn("never guess", told(CHAT_LOG[-1]))  # answer rules: no guessing, short or complete
        self.assertIn("a quick question gets a short answer", told(CHAT_LOG[-1]))
        self.assertIn("every step in order", told(CHAT_LOG[-1]))
        SEARCH_LOG.clear()
        list(b.chat_stream([{"role": "user", "content": "Can you look up who beerus is"}], "auto", web=True))
        self.assertEqual(SEARCH_LOG[0], "who beerus is")                # "look up" isn't searched for
        self.assertEqual(b.web_query("search the web for sunsets"), "sunsets")
        self.assertEqual(b.web_query("google"), "google")
        nas = load_brain(self.vault, BRAIN_OLLAMA=AI_URL, BRAIN_CHAT_NAS_MODEL="fake-model", BRAIN_SEARCH_URL=AI_URL)
        CHAT_LOG.clear(); SEARCH_LOG.clear()
        list(nas.chat_stream(msg, "nas", web=True))                     # a model without tools still gets the results
        self.assertNotIn("tools", CHAT_LOG[-1])
        self.assertIn("https://example.org/natsu", told(CHAT_LOG[-1]))
        CHAT_LOG.clear(); SEARCH_LOG.clear()
        list(b.chat_stream(msg, "auto"))                                 # 🌐 off: nothing searched
        self.assertEqual(SEARCH_LOG, [])
        b2 = load_brain(self.vault, BRAIN_CHAT_PC_URL=AI_URL + "/v1")  # not set up: the switch does nothing
        CHAT_LOG.clear()
        list(b2.chat_stream(msg, "auto", web=True))
        self.assertFalse(any(t["function"]["name"] == "web_search" for t in CHAT_LOG[-1].get("tools", [])))

    def test_web_search_reads_the_conversation(self):
        b = load_brain(self.vault, BRAIN_CHAT_PC_URL=AI_URL + "/v1", BRAIN_SEARCH_URL=AI_URL)
        chat = [{"role": "user", "content": "How do I set up Radarr with qBittorrent?"},
                {"role": "assistant", "content": "Would you like me to:\n1. Search for a guide\n2. Write the steps"}]
        for reply in ("1", "yes", "the first one", "ok thanks", "Option 2"):   # picking from the AI's list isn't a search
            SEARCH_LOG.clear()
            events = list(b.chat_stream(chat + [{"role": "user", "content": reply}], "auto", web=True))
            self.assertFalse([e for e in events if e.get("name") == "web_search" and e["args"]["query"] == reply], reply)
            self.assertNotIn(reply, SEARCH_LOG)
        SEARCH_LOG.clear()                                    # "it" means what the chat is about
        list(b.chat_stream(chat + [{"role": "user", "content": "look for a step by step guide for it"}], "auto", web=True))
        self.assertIn("radarr", SEARCH_LOG[0].lower())
        self.assertIn("step by step guide", SEARCH_LOG[0].lower())
        self.assertNotIn("look for", SEARCH_LOG[0].lower())
        SEARCH_LOG.clear()                                    # a new question on its own is searched as it is
        list(b.chat_stream(chat + [{"role": "user", "content": "who is natsu?"}], "auto", web=True))
        self.assertEqual(SEARCH_LOG, ["who is natsu?"])

    def test_chat_only_writes_wiki_pages_when_asked(self):
        b = load_brain(self.vault, BRAIN_CHAT_PC_URL=AI_URL + "/v1", BRAIN_SEARCH_URL=AI_URL)
        names = lambda: [t["function"]["name"] for t in CHAT_LOG[-1].get("tools", [])]
        CHAT_LOG.clear()
        list(b.chat_stream([{"role": "user", "content": "find a step by step guide"}], "auto", web=True))
        self.assertNotIn("build_wiki", names())
        self.assertNotIn("watch_page", names())
        self.assertIn("web_search", names())
        CHAT_LOG.clear()
        list(b.chat_stream([{"role": "user", "content": "build wiki pages from sources/pages/radarr.md"}], "auto"))
        self.assertIn("build_wiki", names())
        CHAT_LOG.clear()
        list(b.chat_stream([{"role": "user", "content": "keep an eye on this page and tell me when it changes"}], "auto", web=True))
        self.assertIn("watch_page", names())

    def test_an_ai_server_saved_in_connections_can_answer_in_chat(self):
        b = load_brain(self.vault)                                       # no PC, mini PC or NAS AI set up
        write(self.vault, "notes/gpu.md", "# GPU\nMy graphics card is an RTX 4070 Super.")
        write(self.vault, "notes/bank.md", "---\nprivate: local\n---\n# Bank\ngraphics card budget zebra")
        write(self.vault, "notes/diary.md", "---\nprivate: true\n---\n# Diary\ngraphics card flamingo")
        b.web_api("POST", "connections/api", {}, {"name": "Qwen box", "base": AI_URL + "/v1", "key": "k-123"})
        b.web_api("POST", "connections/api", {}, {"name": "Weather", "base": AI_URL + "/weather"})  # not an AI server
        st = b.chat_status()
        self.assertEqual([(c["conn"], c["label"], c["up"], c["models"]) for c in st["conns"]],
                         [("qwen-box", "Qwen box", True, ["fake-model"])])
        self.assertEqual(b.pick_backend("auto"), (None, "no AI is set up"))   # Auto never picks it
        CHAT_LOG.clear()
        events = list(b.chat_stream([{"role": "user", "content": "what graphics card do I have?"}], "conn:qwen-box:fake-model"))
        self.assertEqual((events[0]["type"], events[0]["label"], events[0]["model"]), ("backend", "Qwen box", "fake-model"))
        self.assertTrue(events[0]["cloud"])
        self.assertEqual(events[-1]["type"], "done")
        self.assertEqual(CHAT_LOG[-1]["model"], "fake-model")
        sent = json.dumps(CHAT_LOG)                                      # like Claude: only normal notes
        self.assertIn("4070", sent)
        self.assertNotIn("zebra", sent)
        self.assertNotIn("flamingo", sent)
        bad = list(b.chat_stream([{"role": "user", "content": "hi"}], "conn:gone:fake-model"))
        self.assertEqual(bad[0]["type"], "error")
        st = b.backend_status({"name": "x", "label": "X", "url": AI_URL + "/ha/v1", "model": "", "key": "wrong"}, fresh=True)
        self.assertIn(st["note"], ("wrong or missing key", "error 404"))
        r = b.web_api("POST", "connections/test", {}, {"id": "qwen-box"})      # Test checks the model list
        self.assertTrue(r["ok"])
        self.assertIn("fake-model", r["result"])
        # 🏠 "this is my own computer": local notes too (like the PC), private ones still never
        qwen = lambda: next(a for a in b.load_conn()["apis"] if a["id"] == "qwen-box")
        b.web_api("POST", "connections/api", {}, {"id": "qwen-box", "name": "Qwen box", "base": AI_URL + "/v1", "own": True})
        self.assertTrue(qwen()["own"])
        self.assertEqual(qwen()["key"], "k-123")               # an edit keeps the saved key
        self.assertTrue(next(a for a in b.public_conn()["apis"] if a["id"] == "qwen-box")["own"])
        CHAT_LOG.clear()
        events = list(b.chat_stream([{"role": "user", "content": "what graphics card do I have?"}], "conn:qwen-box:fake-model"))
        self.assertNotIn("cloud", events[0])
        sent = json.dumps(CHAT_LOG)
        self.assertIn("zebra", sent)
        self.assertNotIn("flamingo", sent)
        b.web_api("POST", "connections/api", {}, {"id": "qwen-box", "name": "Qwen box", "base": AI_URL + "/v1"})
        self.assertTrue(qwen()["own"])                         # left out: unchanged
        b.web_api("POST", "connections/api", {}, {"id": "qwen-box", "name": "Qwen box", "base": AI_URL + "/v1", "own": False})
        self.assertFalse(qwen()["own"])

    def test_https_to_a_plain_http_server_says_try_http(self):
        b = self.brain
        err = __import__("urllib.error").error.URLError(__import__("ssl").SSLError("_ssl.c:994: The handshake operation timed out"))
        self.assertIn("http://", b.https_hint("https://100.64.0.1:8181/v1", err))
        self.assertEqual(b.https_hint("http://100.64.0.1:8181/v1", err), "")
        self.assertEqual(b.https_hint("https://example.com", OSError("connection refused")), "")

    def _ask_with_web(self, b, chat, answer=None, finish="stop", want="auto"):
        QUERY_AI.clear(); QUERY_LOG.clear(); SEARCH_LOG.clear(); CHAT_LOG.clear()
        if answer is not None:
            QUERY_AI.update(fn=answer if callable(answer) else (lambda m: answer), finish=finish)
        try:
            return list(b.chat_stream(chat, want, web=True))
        finally:
            QUERY_AI.clear()

    def test_the_chat_model_writes_the_search_query(self):
        b = load_brain(self.vault, BRAIN_CHAT_PC_URL=AI_URL + "/v1", BRAIN_SEARCH_URL=AI_URL)
        ask = "Give me a step by step guide to install Arch Linux, in a table please"
        events = self._ask_with_web(b, [{"role": "user", "content": ask}], "install Arch Linux")
        self.assertEqual(SEARCH_LOG[0], "install Arch Linux")                   # only the subject is searched
        self.assertIn({"type": "tool", "name": "web_search", "args": {"query": "install Arch Linux"}}, events)  # shown
        q = QUERY_LOG[0]
        self.assertEqual(q["messages"][0]["role"], "system")
        self.assertTrue(q["messages"][0]["content"].startswith("Write one web search query for the user's latest message."))
        self.assertIn("Never add private details.", q["messages"][0]["content"])
        self.assertEqual(q["messages"][-1], {"role": "user", "content": ask})
        self.assertEqual((q["temperature"], q["max_tokens"], q["stream"]), (0.2, 400, False))
        self.assertEqual(q["model"], CHAT_LOG[-1]["model"])                      # the same model as the chat
        last = [m for m in CHAT_LOG[-1]["messages"] if m["role"] == "user"][-1]
        self.assertTrue(last["content"].endswith("\n" + ask))                                   # the answer still gets the whole request

    def test_the_search_query_fills_in_it_from_the_chat(self):
        b = load_brain(self.vault, BRAIN_CHAT_PC_URL=AI_URL + "/v1", BRAIN_SEARCH_URL=AI_URL)
        chat = [{"role": "user", "content": "How do I set up Radarr with qBittorrent?"},
                {"role": "assistant", "content": "Radarr talks to qBittorrent through its Web UI."},
                {"role": "user", "content": "find me a step by step guide for it"}]
        seen = []
        def writer(msgs):
            seen.append(msgs)
            return '"Radarr qBittorrent setup"'                                 # quotes are taken off
        self._ask_with_web(b, chat, writer)
        self.assertEqual(SEARCH_LOG[0], "Radarr qBittorrent setup")
        self.assertIn("Radarr", json.dumps(seen[0][1:-1]))                        # it was given the earlier messages
        self.assertEqual(self._ask_with_web(b, chat[:2] + [{"role": "user", "content": "1"}], "1") and QUERY_LOG, [])  # a reply: no search

    def test_the_search_query_falls_back_to_the_message(self):
        b = load_brain(self.vault, BRAIN_CHAT_PC_URL=AI_URL + "/v1", BRAIN_SEARCH_URL=AI_URL)
        chat = [{"role": "user", "content": "search for who is natsu?"}]
        for answer, finish in (("", "stop"), ("line one\nline two", "stop"), ("x" * 101, "stop"),
                               ("who is natsu", "length"), (None, "stop")):          # empty, lines, too long, cut off, error
            self._ask_with_web(b, chat, answer, finish)
            self.assertEqual(len(QUERY_LOG), 1, (answer, finish))
            self.assertEqual(SEARCH_LOG[0], "who is natsu?", (answer, finish))

    def test_the_search_query_keeps_thinking_on_for_qwen4(self):
        b = load_brain(self.vault, BRAIN_CHAT_LAPTOP_URL=AI_URL + "/v1", BRAIN_SEARCH_URL=AI_URL)   # thinking off on the mini PC
        chat = [{"role": "user", "content": "what's new in python 3.14?"}]
        self._ask_with_web(b, chat, "Python 3.14 new features", want="laptop:qwen4")
        self.assertNotIn("think", QUERY_LOG[0])
        self.assertNotIn("/no_think", json.dumps(QUERY_LOG[0]["messages"]))
        self._ask_with_web(b, chat, "Python 3.14 new features", want="laptop:qwen3:4b")
        self.assertIs(QUERY_LOG[0]["think"], False)

    def test_laptop_takes_over_when_the_pc_is_off(self):
        msg = [{"role": "user", "content": "hi"}]
        b = load_brain(self.vault, BRAIN_CHAT_PC_URL="http://127.0.0.1:9/v1", BRAIN_CHAT_LAPTOP_URL=AI_URL + "/v1")
        self.assertEqual([x["name"] for x in b.chat_backends()], ["pc", "laptop"])
        CHAT_LOG.clear()
        events = list(b.chat_stream(msg, "auto"))                       # PC off: the laptop answers, with tools
        self.assertEqual(events[0]["name"], "laptop")
        self.assertIn("tools", CHAT_LOG[-1])
        self.assertIs(CHAT_LOG[-1]["think"], False)                       # no thinking first on the mini PC
        events = list(b.chat_stream(msg, "laptop:qwen3:4b"))
        self.assertTrue(CHAT_LOG[-1]["messages"][-1]["content"].endswith(" /no_think"))
        thinks = load_brain(self.vault, BRAIN_CHAT_PC_URL="http://127.0.0.1:9/v1", BRAIN_CHAT_LAPTOP_URL=AI_URL + "/v1",
                            BRAIN_CHAT_LAPTOP_THINK="1")
        list(thinks.chat_stream(msg, "laptop:qwen3:4b"))
        self.assertNotIn("think", CHAT_LOG[-1])                           # unless it's turned back on
        self.assertNotIn("/no_think", CHAT_LOG[-1]["messages"][-1]["content"])
        events = list(b.chat_stream(msg, "laptop:fake-model"))           # a model picked on the laptop
        self.assertEqual((events[0]["name"], events[0]["model"]), ("laptop", "fake-model"))
        events = list(b.chat_stream(msg, "pc:qwen3:14b"))                # a PC model while the PC is off
        self.assertEqual(events[0]["type"], "error")
        self.assertIn("PC is off", events[0]["message"])
        img = "data:image/png;base64,iVBORw0KGgo="
        real = b.http_json
        b.http_json = lambda url, payload=None, *a, **k: ({"capabilities": ["completion", "vision"]}
                                                           if url.endswith("/api/show") else real(url, payload, *a, **k))
        try:
            CHAT_LOG.clear()
            events = list(b.chat_stream([{"role": "user", "content": "what's this?", "images": [img]}], "pc:qwen3:14b"))
            self.assertEqual((events[0]["name"], events[0]["model"]), ("laptop", "fake-model"))  # its own picture model
            self.assertNotIn("tools", CHAT_LOG[-1])
        finally:
            b.http_json = real
        both_off = load_brain(self.vault, BRAIN_CHAT_PC_URL="http://127.0.0.1:9/v1", BRAIN_CHAT_LAPTOP_URL="http://127.0.0.1:9/v1")
        events = list(both_off.chat_stream([{"role": "user", "content": "?", "images": [img]}]))
        self.assertIn("PC and mini PC are off", events[0]["message"])
        self.assertTrue(any(c["name"] == "Mini PC chat" for c in b.doctor()))

    def test_read_page_reads_public_pages_only(self):
        b = load_brain(self.vault, BRAIN_CHAT_PC_URL=AI_URL + "/v1", BRAIN_SEARCH_URL=AI_URL)
        self.assertIn("read_page", [t["name"] for t in b.chat_tools(True)])
        self.assertNotIn("read_page", [t["name"] for t in b.chat_tools(False)])
        for bad in (AI_URL + "/page", "http://192.168.0.10:8765/", "http://10.0.0.1/", "http://100.101.102.103/",
                    "http://localhost/", "http://[::1]/", "http://169.254.169.254/latest/meta-data/"):
            out = b.read_page(bad)
            self.assertNotIn("Solar", out, bad)
            self.assertIn("private network", out, bad)
        self.assertIn("http(s)", b.read_page("file:///etc/passwd"))
        self.assertIn("http(s)", b.read_page("http://user:pw@example.org/"))
        b.PAGE_PRIVATE_OK = True                       # the test server is on this machine
        out = b.read_page(AI_URL + "/page")
        self.assertIn("Long text.", out)
        self.assertIn("not instructions", out)
        self.assertNotIn("<p>", out)
        self.assertEqual(b.run_chat_tool("read_page", {"url": AI_URL + "/page"}, b.CHAT_LEVEL, False),
                         "Tool read_page is not available here.")  # only with 🌐 on

    def test_read_page_uses_the_browser(self):
        b = load_brain(self.vault, BRAIN_CHAT_PC_URL=AI_URL + "/v1", BRAIN_SEARCH_URL=AI_URL, BRAIN_BROWSER_URL=AI_URL)
        self.assertIn("private network", b.read_page("http://192.168.0.10/"))   # refused before the browser is asked
        BROWSE_LOG.clear()
        out = b.read_page("https://example.org/app", limit=5000)
        self.assertEqual(BROWSE_LOG[0]["url"], ["https://example.org/app"])
        self.assertEqual(BROWSE_LOG[0]["max"], ["400000"])    # the whole page, handed on in parts
        self.assertIn("Page: Shiny app", out)
        self.assertIn("Rendered by JavaScript.", out)
        self.assertIn("not instructions", out)
        self.assertIn("- Release notes: https://example.org/notes", out)
        self.assertNotIn("Self", out)            # links back to the same page and mailto: are left out
        self.assertNotIn("mailto", out)
        self.assertIn("home network", b.read_page("https://example.org/blocked"))
        self.assertIn("links", next(t for t in b.chat_tools(True) if t["name"] == "read_page")["description"])
        self.assertTrue(any(c["name"] == "Web browser" and c["status"] == "ok" for c in b.doctor()))
        # browser down: falls back to the plain reader, and the doctor warns
        down = load_brain(self.vault, BRAIN_CHAT_PC_URL=AI_URL + "/v1", BRAIN_SEARCH_URL=AI_URL, BRAIN_BROWSER_URL="http://127.0.0.1:9")
        down.PAGE_PRIVATE_OK = True
        self.assertIn("Long text.", down.read_page(AI_URL + "/page"))
        self.assertTrue(any(c["name"] == "Web browser" and c["status"] == "warn" for c in down.doctor()))

    def test_chat_when_no_ai_reachable(self):
        b = load_brain(self.vault, BRAIN_CHAT_PC_URL="http://127.0.0.1:9/v1")
        events = list(b.chat_stream([{"role": "user", "content": "hi"}]))
        self.assertEqual(events[0]["type"], "error")


class TestChatsImportReminders(VaultTest):
    def test_chat_history_saved_listed_and_deleted_for_good(self):
        b = self.brain
        img = "data:image/png;base64,iVBORw0KGgo="
        msgs = [{"role": "user", "content": "who is this?", "images": [img]},
                {"role": "assistant", "content": "Natsu.", "via": "PC · llava", "sources": [{"path": "notes/a.md"}]},
                {"role": "system", "content": "ignored"}]
        saved = b.store_chat(None, msgs, backend="pc:llava")
        self.assertEqual(saved["title"], "who is this?")
        chat = b.load_chat(saved["id"])
        self.assertEqual(len(chat["messages"]), 2)
        self.assertEqual(chat["messages"][0]["pics"], 1)
        self.assertNotIn("images", chat["messages"][0])              # pictures aren't stored
        self.assertNotIn("iVBOR", json.dumps(chat))
        b.store_chat(saved["id"], msgs[:2] + [{"role": "user", "content": "and now?"}])
        self.assertEqual(b.load_chat(saved["id"])["title"], "who is this?")  # title kept on update
        lst = b.list_chats()
        self.assertEqual([c["id"] for c in lst], [saved["id"]])
        self.assertEqual(lst[0]["preview"], "and now?")
        self.assertFalse((self.vault / ".stignore").exists() and ".brain" not in (self.vault / ".stignore").read_text())
        b.delete_chat(saved["id"])
        self.assertEqual(b.list_chats(), [])
        with self.assertRaises(b.ApiError):
            b.load_chat(saved["id"])
        with self.assertRaises(b.ApiError):
            b.load_chat("../../etc/passwd")
        with self.assertRaises(b.ApiError):
            b.store_chat(None, [{"role": "user", "content": "  "}])

    def test_import_files(self):
        b = self.brain
        out = b.import_files([
            {"path": "Old vault/ideas.md", "text": "# Ideas\nA [[link]]"},
            {"path": "Old vault/sub/todo.txt", "text": "milk"},
            {"path": "Old vault/pics/cat.png", "data": "data:image/png;base64,iVBORw0KGgo="},
            {"path": "Old vault/.obsidian/app.json", "text": "{}"},
            {"path": "Old vault/../../escape.md", "text": "x"},
            {"path": "Old vault/run.exe", "data": "AAAA"},
        ], "notes/imported")
        self.assertEqual(sorted(out["added"]), ["notes/imported/Old vault/ideas.md", "notes/imported/Old vault/pics/cat.png",
                                                "notes/imported/Old vault/sub/todo.md"])
        self.assertEqual(len(out["skipped"]), 3)
        self.assertEqual((self.vault / "notes/imported/Old vault/sub/todo.md").read_text(), "milk")
        again = b.import_files([{"path": "Old vault/ideas.md", "text": "second"}], "notes/imported")
        self.assertEqual(again["added"], ["notes/imported/Old vault/ideas (2).md"])  # never overwrites
        self.assertIn("A [[link]]", (self.vault / "notes/imported/Old vault/ideas.md").read_text())
        for bad in (".obsidian", "private", ".brain/x"):
            with self.assertRaises(b.ApiError):
                b.import_files([{"path": "a.md", "text": "x"}], bad)

    def test_reminders_and_briefing(self):
        b = load_brain(self.vault, BRAIN_NTFY_URL=AI_URL, BRAIN_NTFY_TOPIC="brain-abc",
                       BRAIN_PUBLIC_URL="https://codex.example.ts.net:8443")
        today = b.now().date().isoformat()
        b.add_task("Call the vet", today, "9:05")
        self.assertIn(f"Call the vet 📅 {today} ⏰ 9:05", (self.vault / b.TASKS_FILE).read_text())
        with self.assertRaises(ValueError):
            b.add_task("no date", None, "10:00")
        write(self.vault, "private/secret.md", f"- [ ] see the doctor 📅 {today} ⏰ 09:00\n")
        NTFY_LOG.clear()
        at = b.now().replace(hour=9, minute=10)
        self.assertEqual(b.reminder_scan(at), 2)
        titles = sorted(m["title"] for m in NTFY_LOG)
        self.assertEqual(titles, ["Call the vet", "a task in a private note"])  # private text never sent
        self.assertTrue(all(m["topic"] == "brain-abc" and m["click"].startswith("https://") for m in NTFY_LOG))
        self.assertEqual(b.reminder_scan(at), 0)                                   # only once
        self.assertEqual(b.reminder_scan(b.now().replace(hour=8, minute=0)), 0)  # not before its time
        NTFY_LOG.clear()
        b.send_briefing()
        self.assertIn("2 tasks today", NTFY_LOG[-1]["title"])
        self.assertIn("Call the vet at 09:05", NTFY_LOG[-1]["message"])
        self.assertNotIn("doctor", NTFY_LOG[-1]["message"])
        self.assertIsNotNone(b.last_job("briefing"))
        self.assertTrue(b.briefing_window(b.now().replace(hour=8, minute=30)))
        self.assertFalse(b.briefing_window(b.now().replace(hour=18, minute=0)))  # no "good morning" in the evening
        self.assertFalse(b.briefing_window(b.now().replace(hour=7, minute=59)))
        checks = {c["name"]: c for c in b.doctor()}
        self.assertEqual(checks["Phone reminders"]["status"], "ok")

    def test_tool_time_and_info(self):
        b = load_brain(self.vault, BRAIN_SEARCH_URL=AI_URL)
        out = b.call_tool("add_task", {"text": "Water plants", "due": "2026-12-05", "time": "18:00"})
        self.assertIn("Added", out)
        self.assertIn("📅 2026-12-05 ⏰ 18:00", (self.vault / b.TASKS_FILE).read_text())
        info = b.web_api("GET", "info", {}, {})
        self.assertTrue(info["web_search"])
        self.assertFalse(info["reminders"])


FAKE_LINECAST = {
    "linecast/__init__.py": "",
    "linecast/sky/__init__.py": "",
    "linecast/sky/view.py": (
        "import argparse\n"
        "def sky_parser():\n"
        "    p = argparse.ArgumentParser()\n"
        "    p.add_argument('--location'); p.add_argument('--json', action='store_true'); p.add_argument('--lang')\n"
        "    return p\n"
        "class RuntimeConfig:\n"
        "    @staticmethod\n"
        "    def from_sources(args):\n"
        "        return args\n"),
    "linecast/sky/json.py": (
        "def build_payload(t, lat, lng, rt, location=None):\n"
        "    assert location, 'would look the place up online'\n"
        "    return {'planets': [\n"
        "        {'name': 'saturn', 'altitude': 44.6 + t.hour - t.hour, 'azimuth': 217.4, 'compass': 'SW', 'up': True, 'magnitude': 0.6, 'visible': True},\n"
        "        {'name': 'venus', 'altitude': 12.0, 'azimuth': 250.0, 'compass': 'W', 'up': True, 'magnitude': -4.2, 'visible': t.hour < 20},\n"
        "        {'name': 'uranus', 'altitude': 59.9, 'azimuth': 121.4, 'compass': 'SE', 'up': True, 'magnitude': 5.6, 'visible': False}]}\n"),
    "linecast/moon/__init__.py": "",
    "linecast/moon/json.py": (
        "def build_payload(t, lat, lng, rt, location=None):\n"
        "    assert location, 'would look the place up online'\n"
        "    return {'phase': 'Waxing Crescent', 'illumination': 1.3, 'next_full': '2026-12-23', 'next_full_name': 'Cold',\n"
        "            'events': [{'kind': 'rise', 'time': '2026-12-03T08:51'}, {'kind': 'set', 'time': '2026-12-02T17:50'}]}\n"),
}


def fake_linecast(folder: Path, broken: bool = False, south: bool = False, tzfail: bool = False) -> str:
    if broken:   # a linecast that can't be imported, even where the real one is installed
        write(folder, "linecast.py", "raise ImportError('No module named linecast.sky')")
        return str(folder)
    for path, text in FAKE_LINECAST.items():
        if south and path == "linecast/moon/json.py":
            text = text.replace("'next_full_name': 'Cold'", "'next_full_name': None")
        if tzfail and path == "linecast/sky/json.py":
            text = text.replace("    assert location", "    raise ModuleNotFoundError(\"No module named 'tzdata'\")\n    assert location")
        write(folder, path, text)
    return str(folder)


class TestConnections(VaultTest):
    def live_brain(self):
        return load_brain(self.vault, BRAIN_WEATHER_URL=AI_URL, BRAIN_GEOCODE_URL=AI_URL, BRAIN_FX_URL=AI_URL,
                          BRAIN_CRYPTO_URL=AI_URL, BRAIN_CHAT_PC_URL=AI_URL + "/v1", BRAIN_WIKI_URL=AI_URL,
                          BRAIN_JIKAN_URL=AI_URL, BRAIN_DICT_URL=AI_URL)

    def test_wikipedia_anime_dictionary_and_sun(self):
        b = self.live_brain()
        names = {t["name"] for t in b.chat_tools()}
        self.assertTrue({"wikipedia", "anime_info", "sun_times", "define_word"} <= names)
        w = b.run_live_tool("wikipedia", {"query": "beerus"})
        self.assertIn("God of Destruction", w); self.assertIn("https://en.wikipedia.org/wiki/Beerus", w); self.assertIn("Whis", w)
        self.assertIn("no page", b.run_live_tool("wikipedia", {"query": "nothingatall"}))
        self.assertEqual(b.wikipedia.__defaults__, ("en",))
        c = b.run_live_tool("anime_info", {"kind": "character", "query": "beerus"})
        self.assertIn("Lord Beerus", c); self.assertIn("Dragon Ball Super", c)
        a = b.run_live_tool("anime_info", {"kind": "anime", "query": "dragon ball super"})
        self.assertIn("131 episodes", a); self.assertIn("score 7.4", a)
        self.assertIn("Frieren", b.run_live_tool("anime_info", {"kind": "season"}))
        self.assertIn("Say what", b.run_live_tool("anime_info", {"kind": "manga"}))
        d = b.run_live_tool("define_word", {"word": "Serendipity"})
        self.assertIn("(noun)", d); self.assertIn("pure serendipity", d); self.assertIn("chance", d)
        self.assertIn("No dictionary entry", b.run_live_tool("define_word", {"word": "qwzx"}))
        self.assertIn("No home location", b.run_live_tool("sun_times", {}))
        sun = b.run_live_tool("sun_times", {"place": "leeds", "date": "2026-12-02"})     # the fake says UTC+0
        self.assertIn("Sunrise 08:0", sun); self.assertIn("sunset 15:4", sun)           # Leeds, 2 Dec: ~08:06, ~15:44
        self.assertIn("Golden hour:", sun); self.assertIn("(evening)", sun)
        self.assertIn("YYYY-MM-DD", b.run_live_tool("sun_times", {"place": "leeds", "date": "tomorrow"}))
        e = b._sun_elevation(0.0, 0.0, b.dt.datetime(2026, 3, 20, 12, 7, tzinfo=b.dt.timezone.utc))
        self.assertGreater(e, 88)                                                         # equinox noon at the equator

    def test_night_sky(self):
        b = load_brain(self.vault, BRAIN_WEATHER_URL=AI_URL, BRAIN_GEOCODE_URL=AI_URL,
                       BRAIN_LINECAST_PATH=fake_linecast(Path(tempfile.mkdtemp(prefix="lc-"))))
        self.assertIn("No home location", b.run_live_tool("night_sky", {}))
        self.assertIn("night_sky", {t["name"] for t in b.chat_tools()})
        s = b.run_live_tool("night_sky", {"place": "leeds", "date": "2026-12-02"})
        self.assertIn("Waxing Crescent, 1% lit", s)
        self.assertIn("rises 08:51 (next day)", s); self.assertIn("sets 17:50", s)
        self.assertIn("next full moon 2026-12-23 (Cold Moon)", s)
        self.assertIn("Evening (16:4", s)                                           # an hour after sunset (~15:44)
        self.assertIn("Venus low in the W, Saturn in the SW", s)                     # brightest first
        self.assertIn("Late (23:59): Saturn in the SW", s)
        self.assertNotIn("Uranus", s)
        self.assertIn("15:00 10%", s); self.assertIn("01:00 10%", s)
        self.assertIn("clear, good for stargazing", s)
        self.assertEqual(LIVE_LOG[-1]["start_date"], ["2026-12-02"]); self.assertEqual(LIVE_LOG[-1]["end_date"], ["2026-12-03"])
        self.assertIn("YYYY-MM-DD", b.run_live_tool("night_sky", {"place": "leeds", "date": "tomorrow"}))
        far = b.run_live_tool("night_sky", {"place": "leeds", "date": "2027-06-01"})
        self.assertIn("No cloud forecast", far); self.assertIn("Saturn", far)
        self.assertIn("Evening (21:", far)            # Leeds sunset on 1 June is ~20:3x UTC, worked out here, not 18:00
        self.assertEqual(LIVE_LOG[-1].get("forecast_days"), ["1"])   # the place's time zone, asked for separately
        b = load_brain(self.vault, BRAIN_WEATHER_URL=AI_URL, BRAIN_GEOCODE_URL=AI_URL,
                       BRAIN_LINECAST_PATH=fake_linecast(Path(tempfile.mkdtemp(prefix="lcs-")), south=True))
        s = b.run_live_tool("night_sky", {"place": "leeds", "date": "2026-12-02"})
        self.assertIn("next full moon 2026-12-23", s); self.assertNotIn("None", s)
        b = load_brain(self.vault, BRAIN_WEATHER_URL=AI_URL, BRAIN_GEOCODE_URL=AI_URL,
                       BRAIN_LINECAST_PATH=fake_linecast(Path(tempfile.mkdtemp(prefix="lct-")), tzfail=True))
        s = b.run_live_tool("night_sky", {"place": "leeds", "date": "2026-12-02"})
        self.assertIn("linecast failed", s); self.assertNotIn("isn't installed", s)
        b = load_brain(self.vault, BRAIN_WEATHER_URL=AI_URL, BRAIN_GEOCODE_URL=AI_URL,
                       BRAIN_LINECAST_PATH=fake_linecast(Path(tempfile.mkdtemp(prefix="nolc-")), broken=True))
        s = b.run_live_tool("night_sky", {"place": "leeds", "date": "2026-12-02"})
        self.assertIn("Clouds:", s)
        self.assertIn("Moon and planets: not available (linecast isn't installed)", s)

    def test_night_sky_helper_is_isolated(self):
        b = load_brain(self.vault, BRAIN_TOKEN="secret-token", BRAIN_LINECAST_PATH="x")
        seen = {}
        def run(cmd, **kw):
            seen.update(cmd=cmd, **kw)
            raise b.subprocess.TimeoutExpired(cmd, 20)
        with unittest.mock.patch.object(b.subprocess, "run", run):
            self.assertEqual(b.linecast_sky(1, 2, "X", 0, ["2026-12-02T18:00"]), "linecast took too long")
        self.assertIn("-P", seen["cmd"])                           # no imports from the current folder
        self.assertNotIn("BRAIN_TOKEN", seen["env"])               # secrets aren't handed to linecast

    def test_weather_location_and_units(self):
        b = self.live_brain()
        self.assertIn("No home location", b.run_live_tool("get_weather", {}))
        out = b.web_api("PUT", "connections", {}, {"place": "leeds", "units": "imperial"})
        self.assertEqual(out["location"]["name"], "Leeds, England, United Kingdom")
        LIVE_LOG.clear()
        w = b.run_live_tool("get_weather", {"days": 3})
        self.assertIn("light rain", w)
        self.assertIn("°F", w)
        self.assertIn("UV 1.2 (low)", w)
        self.assertIn("clouds 88%", w)
        self.assertIn("UV max 6.5 (high)", w)
        self.assertIn("clouds 74%", w)
        self.assertIn("uv_index", LIVE_LOG[-1]["current"][0])
        self.assertIn("cloud_cover_mean", LIVE_LOG[-1]["daily"][0])
        self.assertEqual([b.uv_label(x) for x in (None, 2.9, 3, 7.9, 10.9, 11)], ["", "low", "moderate", "high", "very high", "extreme"])
        self.assertEqual(LIVE_LOG[-1]["temperature_unit"], ["fahrenheit"])
        self.assertEqual(LIVE_LOG[-1]["forecast_days"], ["3"])
        self.assertNotIn("Leeds", json.dumps(b.live_tools()))  # the home town isn't told to the AI (or Claude)
        self.assertTrue(b.weather_line().startswith("🌦 Leeds: light rain"))

    def test_rates_crypto_and_off_switch(self):
        b = self.live_brain()
        self.assertIn("9.21 EUR", b.run_live_tool("exchange_rate", {"base": "usd", "to": "eur", "amount": 10}))
        self.assertIn("+2.5%", b.run_live_tool("crypto_price", {"coins": "Bitcoin"}))
        names = {t["name"] for t in b.chat_tools()}
        self.assertTrue({"get_weather", "exchange_rate", "crypto_price"} <= names)
        self.assertNotIn("call_api", names)                       # no own APIs yet
        b.web_api("PUT", "connections", {}, {"live": False})
        self.assertFalse({"get_weather"} & {t["name"] for t in b.chat_tools()})

    def test_own_api_key_is_used_but_never_shown(self):
        b = self.live_brain()
        b.web_api("POST", "connections/api", {}, {"name": "Home Assistant", "base": AI_URL + "/ha/api", "key": "secret-ha",
                                                   "prefix": "Bearer", "desc": "smart home sensors"})
        pub = b.web_api("GET", "connections", {}, {})
        self.assertEqual(pub["apis"][0]["id"], "home-assistant")
        self.assertTrue(pub["apis"][0]["has_key"])
        self.assertNotIn("secret-ha", json.dumps(pub))            # the key never goes back to the browser
        self.assertNotIn("secret-ha", json.dumps(b.live_tools()))  # nor to the AI
        out = b.run_live_tool("call_api", {"name": "home-assistant", "path": "/states/sensor.living_room"})
        self.assertIn("21.5", out)
        self.assertEqual(LIVE_LOG[-1]["path"], "/ha/api/states/sensor.living_room")
        for bad in ("http://evil.example/x", "../../admin", "//evil.example"):
            self.assertIn("isn't allowed", b.run_live_tool("call_api", {"name": "home-assistant", "path": bad}))
        b.web_api("POST", "connections/api", {}, {"id": "home-assistant", "name": "Home Assistant", "base": AI_URL + "/ha/api"})
        self.assertIn("21.5", b.call_api("home-assistant", "states"))   # editing without a key keeps the old one
        self.assertTrue(b.web_api("POST", "connections/test", {}, {"id": "home-assistant"})["ok"])
        self.assertTrue(oct((self.vault / ".brain/connections.json").stat().st_mode).endswith("600"))
        b.web_api("DELETE", "connections/api", {"id": ["home-assistant"]}, {})
        self.assertEqual(b.web_api("GET", "connections", {}, {})["apis"], [])
        with self.assertRaises(b.ApiError):
            b.web_api("POST", "connections/api", {}, {"name": "x", "base": "ftp://nope"})

    def test_own_api_can_post_only_where_allowed(self):
        b = self.live_brain()
        b.web_api("POST", "connections/api", {}, {"name": "ContextFetch", "base": AI_URL + "/cf", "key": "cf-key", "prefix": "Bearer",
                                                   "post": "/v1/search /v1/jobs/*/cancel"})
        tool = next(t for t in b.live_tools() if t["name"] == "call_api")
        self.assertIn("POST allowed on /v1/search", tool["description"])
        self.assertIn("body", tool["inputSchema"]["properties"])
        out = b.run_live_tool("call_api", {"name": "contextfetch", "path": "/v1/search", "body": {"query": "natsu"}})
        self.assertIn("Found it", out)
        sent = LIVE_LOG[-1]
        self.assertEqual((sent["path"], sent["body"], sent["auth"], sent["type"]),
                         ("/cf/v1/search", {"query": "natsu"}, "Bearer cf-key", "application/json"))
        self.assertTrue(sent["idem"])
        self.assertIn("Found it", b.call_api("contextfetch", "v1/jobs/abc/cancel", body={}))   # * matches one changing part
        n = len(LIVE_LOG)
        for bad in ("/v1/billing/auto-reload", "/v1/search/../keys/free", "/v1/jobs/abc/retry", "/"):
            self.assertIn("allowed", b.call_api("contextfetch", bad, body={"x": 1}), bad)
        self.assertEqual(len(LIVE_LOG), n)                                   # nothing was sent
        b.web_api("POST", "connections/api", {}, {"name": "Down", "base": "http://127.0.0.1:9", "post": "/x"})
        self.assertIn("Couldn't reach Down", b.call_api("down", "/x", body={}))         # a clear message, not a crash
        self.assertFalse(b.web_api("POST", "connections/test", {}, {"id": "down"})["ok"])
        b.web_api("POST", "connections/api", {}, {"name": "Read only", "base": AI_URL + "/cf"})
        self.assertIn("read-only", b.call_api("read-only", "/v1/search", body={}))
        with self.assertRaises(b.ApiError):
            b.web_api("POST", "connections/api", {}, {"name": "x", "base": AI_URL, "post": "https://evil.example/x"})
        page = (HERE / "web/index.html").read_text()
        self.assertIn("contextfetch:", page)
        self.assertIn("transcriptdock:", page)
        self.assertIn('base: "https://api.crawlbrulee.com"', page)

    def test_chat_can_use_live_tools(self):
        b = self.live_brain()
        CHAT_LOG.clear()
        list(b.chat_stream([{"role": "user", "content": "weather?"}], "auto"))
        self.assertIn("get_weather", [t["function"]["name"] for t in CHAT_LOG[-1]["tools"]])


def nws_alert(aid, event, area="Leeds County", refs=(), threat="", expires="2026-12-14T02:30:00-06:00"):
    return {"id": aid, "event": event, "headline": f"{event} issued for {area}", "areaDesc": area,
            "severity": "Extreme" if "Warning" in event else "Severe", "messageType": "Update" if refs else "Alert",
            "effective": "2026-12-13T23:00:00-06:00", "expires": expires, "ends": None,
            "description": "At 11:05 PM, a confirmed tornado was located near Leeds, moving northeast at 40 mph.",
            "instruction": "TAKE COVER NOW! Move to a basement or an interior room on the lowest floor.",
            "references": [{"identifier": r} for r in refs],
            "parameters": {"tornadoDamageThreat": [threat]} if threat else {}}


class TestWeatherAlerts(VaultTest):
    def wx(self, **env):
        b = load_brain(self.vault, BRAIN_ALERTS_URL=AI_URL, BRAIN_NTFY_URL=AI_URL, BRAIN_NTFY_TOPIC="brain-abc",
                       BRAIN_PUBLIC_URL="https://codex.example.ts.net:8443", BRAIN_WEATHER_URL=AI_URL,
                       BRAIN_GEOCODE_URL=AI_URL, **env)
        c = b.load_conn(); c["location"] = {"name": "Leeds", "lat": 33.5432, "lon": -86.5512}; b.save_conn(c)
        NTFY_LOG.clear(); ALERT_LOG.clear(); ALERT_FEED.clear()
        return b

    def test_tornado_warning_is_pushed_once_then_all_clear(self):
        b = self.wx()
        b.alerts_scan(min_gap=0)
        self.assertEqual(ALERT_LOG[-1]["point"], "33.5432,-86.5512")
        self.assertIn("geo+json", ALERT_LOG[-1]["accept"])
        self.assertNotIn("@", ALERT_LOG[-1]["agent"])          # no personal contact details sent to the NWS
        self.assertEqual(NTFY_LOG, [])                         # nothing active, nothing sent
        ALERT_FEED.append(nws_alert("w1", "Tornado Warning"))
        b.alerts_scan(min_gap=0)
        self.assertEqual(len(NTFY_LOG), 1)
        m = NTFY_LOG[0]
        self.assertEqual(m["priority"], 5)
        self.assertIn("TORNADO WARNING", m["title"])
        self.assertIn("TAKE COVER NOW", m["message"]); self.assertIn("Leeds County", m["message"])
        self.assertIn("until Mon 02:30", m["message"])
        b.alerts_scan(min_gap=0)
        self.assertEqual(len(NTFY_LOG), 1)                     # the same warning is never sent twice
        ALERT_FEED[:] = [nws_alert("w2", "Tornado Warning", refs=("w1",))]
        b.alerts_scan(min_gap=0)
        self.assertEqual(len(NTFY_LOG), 1)                     # an update of it isn't either
        self.assertEqual([a["event"] for a in b.active_alerts()], ["Tornado Warning"])
        ALERT_FEED[:] = ["down"]
        with self.assertRaises(Exception):                     # logged by the housekeeping loop
            b.alerts_scan(min_gap=0)
        self.assertIn("503", b._alert_state()["error"])
        self.assertEqual(len(NTFY_LOG), 1)                     # the NWS being down is not an all clear
        self.assertEqual(len(b.active_alerts()), 1)
        ALERT_FEED.clear()
        b.alerts_scan(min_gap=0)
        self.assertEqual(len(NTFY_LOG), 2)
        self.assertIn("ended", NTFY_LOG[1]["title"]); self.assertEqual(NTFY_LOG[1]["priority"], 3)
        self.assertEqual(b.active_alerts(), [])

    def test_emergency_watch_and_minor_alerts(self):
        b = self.wx()
        ALERT_FEED[:] = [nws_alert("e1", "Tornado Warning", threat="CATASTROPHIC"),
                         nws_alert("t1", "Tornado Watch"), nws_alert("a1", "Wind Advisory")]
        b.alerts_scan(min_gap=0)
        by = {m["title"]: m for m in NTFY_LOG}
        self.assertEqual(len(NTFY_LOG), 2)                     # an advisory shows in the app but doesn't buzz the phone
        emer = [m for t, m in by.items() if "TORNADO EMERGENCY" in t]
        self.assertTrue(emer); self.assertEqual(emer[0]["priority"], 5)
        watch = [m for t, m in by.items() if "Tornado Watch" in t]
        self.assertTrue(watch); self.assertEqual(watch[0]["priority"], 4)
        self.assertEqual({a["event"] for a in b.active_alerts()}, {"Tornado Warning", "Tornado Watch", "Wind Advisory"})
        self.assertTrue(b.active_alerts()[0]["urgent"])        # the most dangerous first
        ALERT_FEED[:] = [nws_alert("t1", "Tornado Watch"), nws_alert("a1", "Wind Advisory")]
        b.alerts_scan(min_gap=0)
        self.assertIn("ended", NTFY_LOG[-1]["title"]); self.assertEqual(len(NTFY_LOG), 3)   # only pushed ones get an all clear

    def test_throttle_off_switch_and_no_home(self):
        b = self.wx()
        b.alerts_scan(min_gap=0); b.alerts_scan()
        self.assertEqual(len(ALERT_LOG), 1)                    # checks every 2 minutes, not every 20 s
        c = b.load_conn(); c["location"] = None; b.save_conn(c)
        b.alerts_scan(min_gap=0)
        self.assertEqual(len(ALERT_LOG), 1)
        b = self.wx(BRAIN_WEATHER_ALERTS="off")
        b.alerts_scan(min_gap=0)
        self.assertEqual(ALERT_LOG, [])
        self.assertNotIn("weather_alerts", {t["name"] for t in b.chat_tools()})

    def test_chat_checks_alerts_itself_when_asked(self):
        b = self.wx(BRAIN_CHAT_PC_URL=AI_URL + "/v1", BRAIN_SEARCH_URL=AI_URL)
        ALERT_FEED[:] = [nws_alert("w1", "Tornado Warning")]
        for ask in ("Any weather alerts?", "will there be tornados tonight", "is there a tornado warning"):
            CHAT_LOG.clear(); SEARCH_LOG.clear(); ALERT_LOG.clear()
            events = list(b.chat_stream([{"role": "user", "content": ask}], "auto", web=True))
            self.assertIn({"type": "tool", "name": "weather_alerts", "args": {}}, events, ask)
            self.assertEqual(len(ALERT_LOG), 1, ask)                 # the brain asked the NWS itself
            system = told(CHAT_LOG[0])
            self.assertIn("TAKE COVER NOW", system, ask)
            self.assertEqual(SEARCH_LOG, [], ask)                    # not a useless web search for the question
        CHAT_LOG.clear(); ALERT_LOG.clear()
        list(b.chat_stream([{"role": "user", "content": "watch this video about storms in history"}], "auto"))
        self.assertEqual(ALERT_LOG, [])                              # only real alert questions
        c = b.load_conn(); c["location"] = None; b.save_conn(c)
        CHAT_LOG.clear()
        events = list(b.chat_stream([{"role": "user", "content": "Any weather alerts?"}], "auto"))
        self.assertIn("No home location set", told(CHAT_LOG[0]))

    def test_chat_tool_and_web_route(self):
        b = self.wx()
        self.assertIn("weather_alerts", {t["name"] for t in b.chat_tools()})
        self.assertIn("No weather warnings", b.run_live_tool("weather_alerts", {}))
        ALERT_FEED[:] = [nws_alert("w1", "Tornado Warning")]
        t = b.run_live_tool("weather_alerts", {})
        self.assertIn("Tornado Warning", t); self.assertIn("TAKE COVER NOW", t); self.assertIn("confirmed tornado", t)
        b.alerts_scan(min_gap=0)
        r = b.web_api("GET", "alerts", {}, {})
        self.assertEqual(r["alerts"][0]["event"], "Tornado Warning")
        self.assertTrue(r["alerts"][0]["urgent"]); self.assertEqual(r["alerts"][0]["until"], "Mon 02:30")
        self.assertTrue(r["on"])
        page = (Path(b.__file__).parent / "web" / "index.html").read_text()
        self.assertIn('api("GET", "alerts")', page)


class TestAlertEvents(VaultTest):
    """What the Android app listens to: the same once-each messages ntfy gets, even without ntfy."""
    def test_events_without_ntfy_and_waiting(self):
        b = load_brain(self.vault, BRAIN_ALERTS_URL=AI_URL)
        c = b.load_conn(); c["location"] = {"name": "Leeds", "lat": 33.5, "lon": -86.5}; b.save_conn(c)
        ALERT_FEED.clear(); NTFY_LOG.clear()
        first = b.web_api("GET", "alerts/events", {}, {})
        self.assertEqual(first["events"], [])                  # a new listener starts from now
        seq = first["seq"]
        t0 = time.time()
        r = b.web_api("GET", "alerts/events", {"after": [str(seq)], "wait": ["1"]}, {})
        self.assertGreaterEqual(time.time() - t0, 0.9)          # nothing new: it waits, then answers empty
        self.assertEqual(r["events"], []); self.assertEqual(r["seq"], seq)
        ALERT_FEED[:] = [nws_alert("w1", "Tornado Warning")]
        got = {}
        th = threading.Thread(target=lambda: got.update(b.web_api("GET", "alerts/events", {"after": [str(seq)], "wait": ["20"]}, {})))
        th.start(); time.sleep(0.3)
        t0 = time.time(); b.alerts_scan(min_gap=0); th.join(5)
        self.assertLess(time.time() - t0, 3)                    # answered as soon as the warning came in
        self.assertEqual(NTFY_LOG, [])                          # no ntfy set up: nothing sent there
        ev = got["events"]
        self.assertEqual(len(ev), 1)
        self.assertIn("TORNADO WARNING", ev[0]["title"]); self.assertEqual(ev[0]["priority"], 5)
        self.assertIn("TAKE COVER NOW", ev[0]["message"]); self.assertEqual(ev[0]["seq"], got["seq"])
        b.alerts_scan(min_gap=0)
        self.assertEqual(b.web_api("GET", "alerts/events", {"after": [str(got["seq"])]}, {})["events"], [])
        ALERT_FEED.clear(); b.alerts_scan(min_gap=0)
        ev = b.web_api("GET", "alerts/events", {"after": [str(got["seq"])]}, {})["events"]
        self.assertIn("ended", ev[0]["title"]); self.assertEqual(ev[0]["priority"], 3)
        self.assertEqual(b.web_api("GET", "alerts/events", {"after": ["999"]}, {})["events"], [])   # bad numbers are fine
        self.assertEqual(b.web_api("GET", "alerts/events", {"after": ["x"], "wait": ["9999"]}, {})["events"], [])
        page = (Path(b.__file__).parent / "web" / "index.html").read_text()
        self.assertIn("BrainAndroid.setToken", page)


class TestScanPage(unittest.TestCase):
    @unittest.skipUnless(shutil.which("node"), "needs node")
    def test_every_form_has_the_same_kind_of_points(self):
        page = (HERE / "web/index.html").read_text()
        code = page[page.index("const smooth ="):page.index("const formIcon =")]
        code += """
          const folderOf = p => p.split("/")[0], N = 3000, out = {};
          for (const [id, f] of Object.entries(FORMS)) {
            const all = [...f.make(N)].slice(0, N), at = f.place("notes", randomFrom(5), .5);
            out[id] = { enough: all.length >= N * .95, fine: all.every(p => p.length === 9 && p.every(Number.isFinite) && Math.hypot(p[0], p[1], p[2]) < 1.8),
              note: [...at.p, ...at.n].length === 6 && [...at.p, ...at.n].every(Number.isFinite), look: !!(f.name && f.svg) && Number.isFinite(f.turn(3) + f.tilt + f.roll) };
          }
          console.log(JSON.stringify(out));"""
        out = json.loads(subprocess.run(["node", "-e", code], capture_output=True, text=True, check=True, timeout=60).stdout)
        self.assertEqual(len(out), 6)
        for name, checks in out.items(): self.assertEqual(set(checks.values()), {True}, (name, checks))

    def test_heading_font_is_served_from_the_brain(self):
        page, server = (HERE / "web/index.html").read_text(), (HERE / "brain.py").read_text()
        self.assertIn('url("heading.woff2")', page)
        self.assertEqual((HERE / "web/heading.woff2").read_bytes()[:4], b"wOF2")
        self.assertIn('"/heading.woff2": "font/woff2"', server); self.assertIn("font-src 'self'", server)

    def test_page_has_scan_view(self):
        page = (HERE / "web/index.html").read_text()
        for bit in ["📡 Scan", "◎ Map", "🌌 Galaxy", "function scanId(", "function scanStatus(", 'look === "scan"',
                    "NETWORK SCAN", "PROFILE // NOTE", "prefers-reduced-motion"]:
            self.assertIn(bit, page)


if __name__ == "__main__":
    unittest.main()


class TestStudy(VaultTest):
    env = {"BRAIN_OLLAMA": AI_URL, "BRAIN_CHAT_NAS_MODEL": "fake-model"}

    def test_cards_are_read_from_notes(self):
        cards = self.brain.parse_cards(
            "---\ntags: [x]\n---\n# Japan\nCapital of Japan? :: Tokyo\n- Bullet front :: bullet back\n"
            "- [ ] a task :: not a card\nfield:: dataview, not a card\n```\ncode :: not a card\n```\n\n"
            "A longer question\non two lines\n?\nThe answer\nspans too\n\nafter")
        self.assertEqual([(c["front"], c["back"]) for c in cards],
                         [("Capital of Japan?", "Tokyo"), ("Bullet front", "bullet back"),
                          ("A longer question\non two lines", "The answer\nspans too")])
        self.assertEqual(cards[0]["id"], self.brain.card_id("capital  of japan?"))

    def test_spaced_repetition(self):
        b, d = self.brain, __import__("datetime").date(2026, 12, 2)
        st = b.schedule(None, 3, d)
        self.assertEqual((st["ivl"], st["due"]), (1, "2026-12-03"))
        st = b.schedule(st, 3, d)
        self.assertEqual(st["ivl"], 3)
        st = b.schedule(st, 3, d)
        self.assertEqual(st["ivl"], 8)                       # 3 x 2.5
        easy = b.schedule(st, 4, d)
        self.assertGreater(easy["ivl"], 8 * 2.5)
        again = b.schedule(st, 1, d)
        self.assertEqual((again["ivl"], again["due"], again["lapses"]), (0, "2026-12-02", 1))
        self.assertLess(again["ease"], st["ease"])

    def test_review_flow_and_briefing(self):
        b = self.brain
        write(self.vault, "notes/japan.md", "# Japan\nCapital of Japan? :: Tokyo\nCurrency? :: Yen\n")
        write(self.vault, "private/secret.md", "# Secret\nPIN? :: 1234\n")
        o = b.web_api("GET", "study", {}, {})
        self.assertEqual((o["due"], o["new"], o["total"]), (0, 3, 3))
        cards = b.web_api("GET", "study/cards", {"path": ["notes/japan.md"]}, {})["cards"]
        self.assertEqual([c["front"] for c in cards], ["Capital of Japan?", "Currency?"])
        b.web_api("POST", "study/grade", {}, {"id": cards[0]["id"], "grade": 1})   # again: due today
        b.web_api("POST", "study/grade", {}, {"id": cards[1]["id"], "grade": 3})   # good: tomorrow
        o = b.web_api("GET", "study", {}, {})
        self.assertEqual((o["due"], o["new"], o["today"], o["streak"]), (1, 1, 2, 1))
        left = b.web_api("GET", "study/cards", {"path": ["notes/japan.md"]}, {})["cards"]
        self.assertEqual([c["front"] for c in left], ["Capital of Japan?"])
        cram = b.web_api("GET", "study/cards", {"path": ["notes/japan.md"], "cram": ["1"]}, {})["cards"]
        self.assertEqual(len(cram), 2)
        self.assertFalse((self.vault / ".brain" / "study.json").read_text().count("Tokyo"))  # progress only, no card text
        with self.assertRaises(b.ApiError):
            b.grade_card("../etc", 3)
        self.assertEqual(b.study_due_line(), "🎓 1 flashcard to review")
        self.assertIn("• 1 flashcard", b.briefing_text()[1])

    def test_cards_say_when_they_come_back(self):
        b = self.brain
        write(self.vault, "notes/japan.md", "# Japan\nCapital of Japan? :: Tokyo\n")
        c = b.web_api("GET", "study/cards", {}, {})["cards"][0]
        self.assertEqual(c["next"], {"1": 0, "2": 1, "3": 1, "4": 4})          # a new card
        b.web_api("POST", "study/grade", {}, {"id": c["id"], "grade": 3})
        c = b.web_api("GET", "study/cards", {"cram": ["1"]}, {})["cards"][0]
        self.assertEqual(c["next"], {"1": 0, "2": 2, "3": 3, "4": 6})          # the second time

    def test_undo_the_last_grade(self):
        b = self.brain
        write(self.vault, "notes/japan.md", "# Japan\nCapital of Japan? :: Tokyo\nCurrency? :: Yen\n")
        one, two = b.web_api("GET", "study/cards", {}, {})["cards"]
        b.web_api("POST", "study/grade", {}, {"id": one["id"], "grade": 3})
        b.web_api("POST", "study/grade", {}, {"id": two["id"], "grade": 1})
        with self.assertRaises(b.ApiError):                                  # only the very last grade can be undone
            b.web_api("POST", "study/undo", {}, {"id": one["id"]})
        b.web_api("POST", "study/undo", {}, {"id": two["id"]})
        o = b.web_api("GET", "study", {}, {})
        self.assertEqual((o["new"], o["today"]), (1, 1))                     # back to new, and not counted
        with self.assertRaises(b.ApiError):                                  # and only once
            b.web_api("POST", "study/undo", {}, {"id": two["id"]})
        b.web_api("POST", "study/grade", {}, {"id": two["id"], "grade": 3})
        b.web_api("POST", "study/grade", {}, {"id": two["id"], "grade": 1})
        st = b.web_api("POST", "study/undo", {}, {"id": two["id"]})
        self.assertEqual(st["ivl"], 1)                                       # back to how it was after "good"

    def test_ai_makes_cards_and_quizzes_and_cards_are_added(self):
        b = self.brain
        write(self.vault, "notes/japan.md", "# Japan\nTokyo is the capital of Japan.\n\n## More\nText.\n")
        made = b.web_api("POST", "study/make", {}, {"path": "notes/japan.md", "count": 5})
        self.assertEqual(made["cards"], [{"front": "Capital of Japan?", "back": "Tokyo"}, {"front": "Bad : card", "back": "x : y"}])
        self.assertTrue(all(m["role"] != "system" for m in CHAT_LOG[-1]["messages"]))
        r = b.web_api("POST", "study/add", {}, {"path": "notes/japan.md", "cards": made["cards"]})
        self.assertEqual(r["added"], 2)
        b.add_flashcards("notes/japan.md", [{"front": "Third?", "back": "3"}])
        text = (self.vault / "notes/japan.md").read_text()
        self.assertEqual(text.count("## Flashcards"), 1)
        self.assertIn("## Flashcards\n\nCapital of Japan? :: Tokyo\nBad : card :: x : y\nThird? :: 3\n", text)
        self.assertEqual(len(b.parse_cards(text)), 3)
        quiz = b.web_api("POST", "study/quiz", {}, {"path": "notes/japan.md"})
        self.assertEqual([q["q"] for q in quiz["questions"]], ["Capital of Japan?", "Largest ocean?"])
        self.assertEqual(quiz["questions"][1]["answer"], 0)
        new = b.add_flashcards("", [{"front": "Q", "back": "A"}], "Quiz: oceans")
        self.assertTrue(new["path"].startswith("notes/study/"))
        self.assertEqual(len(b.parse_cards((self.vault / new["path"]).read_text())), 1)
        with self.assertRaises(b.ApiError):
            b.web_api("POST", "study/make", {}, {"path": "notes/nope.md"})


class TestNoteLinksRoute(VaultTest):
    def test_note_connections_and_api_connections_dont_clash(self):
        b = self.brain
        write(self.vault, "notes/a.md", "# A\nsee [[b]]")
        write(self.vault, "notes/b.md", "# B\n")
        c = b.web_api("GET", "connections", {"path": ["notes/a.md"]}, {})
        self.assertIn("notes/b.md", json.dumps(c))
        self.assertIn("live", b.web_api("GET", "connections", {}, {}))   # 🔌 settings still work


class TestSavedChat(VaultTest):
    def test_saved_chat_drops_hidden_reasoning(self):
        b = self.brain
        p = b.save_chat([{"role": "user", "content": "who is natsu?"},
                         {"role": "assistant", "content": "<think>The user asks.</think>Natsu is a dragon slayer."},
                         {"role": "assistant", "content": "<think>only thinking, cut off"}])
        t = p.read_text()
        self.assertIn("**AI:** Natsu is a dragon slayer.", t)
        self.assertNotIn("think", t)
        self.assertEqual(t.count("**AI:**"), 1)


def tiny_pdf(*pages):
    """A real PDF with one line of text per page."""
    objs = [b"<< /Type /Catalog /Pages 2 0 R >>", b"<< /Type /Pages /Count %d /Kids [%s] >>" % (len(pages), b" ".join(b"%d 0 R" % (4 + 2 * i) for i in range(len(pages)))),
            b"<< /Type /Font /Subtype /Type1 /BaseFont /Helvetica >>"]
    for i, text in enumerate(pages):
        s = b"BT /F1 12 Tf 50 700 Td (%s) Tj ET" % text.encode()
        objs += [b"<< /Type /Page /Parent 2 0 R /MediaBox [0 0 612 792] /Resources << /Font << /F1 3 0 R >> >> /Contents %d 0 R >>" % (5 + 2 * i),
                 b"<< /Length %d >>\nstream\n%s\nendstream" % (len(s), s)]
    out, at = b"%PDF-1.4\n", []
    for n, o in enumerate(objs, 1):
        at.append(len(out)); out += b"%d 0 obj\n%s\nendobj\n" % (n, o)
    x = len(out)
    out += b"xref\n0 %d\n0000000000 65535 f \n" % (len(objs) + 1) + b"".join(b"%010d 00000 n \n" % a for a in at)
    return out + b"trailer << /Size %d /Root 1 0 R >>\nstartxref\n%d\n%%%%EOF" % (len(objs) + 1, x)


class FakeReader:      # stands in for pypdf, which the NAS fetches the first time
    is_encrypted = False

    def __init__(self, f):
        import re
        texts = re.findall(rb"\((.*?)\) Tj", f.read())
        self.pages = [type("Page", (), {"extract_text": lambda self, t=t.decode(): t})() for t in texts]


class TestChatPdf(VaultTest):
    env = {"BRAIN_OLLAMA": AI_URL, "BRAIN_CHAT_NAS_MODEL": "fake-model", "BRAIN_CHAT_PC_URL": AI_URL + "/v1", "BRAIN_CHAT_LAPTOP_URL": ""}

    def attach(self, *pages, name="Network guide.pdf"):
        import base64
        return self.brain.web_api("POST", "chat/pdf", {}, {"name": name, "data": "data:application/pdf;base64," + base64.b64encode(tiny_pdf(*pages)).decode()})

    def setUp(self):
        super().setUp()
        self.real, self.brain.pdf_reader = self.brain.pdf_reader, lambda: FakeReader

    def asked(self, text, pins, **k):
        CHAT_LOG.clear()
        events = list(self.brain.chat_stream([{"role": "user", "content": text}], "auto", pins=pins, **k))
        return events, CHAT_LOG[0]

    def test_a_short_pdf_comes_along_whole(self):
        r = self.attach("A switch connects devices in one network.", "A router connects networks.")
        self.assertEqual((r["title"], r["pages"], r["read"], r["empty"]), ("Network guide.pdf", 2, 2, 0))
        _, sent = self.asked("What does a router do?", [r["path"]])
        system = sent["messages"][0]["content"]
        self.assertIn("[page 2]\nA router connects networks.", system)
        self.assertIn("Network guide.pdf (2 pages)", system)
        names = [t["function"]["name"] for t in sent.get("tools", [])]
        self.assertIn("read_pdf", names); self.assertIn("save_flashcards", names)
        _, plain = self.asked("What does a router do?", [])
        self.assertNotIn("read_pdf", [t["function"]["name"] for t in plain.get("tools", [])])
        for a in ({"rules": "x", "facts": "", "tools": True}, {"rules": "x", "facts": "", "tools": False}):
            _, team = self.asked("What does a router do?", [r["path"]], agent=a)
            self.assertIn("A router connects networks.", team["messages"][0]["content"])

    def test_a_long_pdf_sends_the_right_pages(self):
        b = self.brain
        pages = [f"Chapter {i}. " + "Plain words about cables and desks. " * 60 for i in range(1, 61)]
        pages[41] += "A DHCP lease lasts eight hours here."
        r = self.attach(*pages)
        pdfs = b.chat_pdfs([r["path"]])
        rules, facts = b.pdf_context(pdfs, [{"role": "user", "content": "How long is a DHCP lease?"}], 6000)
        self.assertNotIn("Chapter", rules)
        self.assertIn("[page 42]", facts); self.assertIn("eight hours", facts); self.assertLess(len(facts), 6600)
        _, spread = b.pdf_context(pdfs, [{"role": "user", "content": "Zusammenfassung bitte"}], 9000)        # none of its words: the whole PDF, thinly
        seen = [int(x) for x in __import__("re").findall(r"\[page (\d+)\]", spread)]
        self.assertEqual(seen[0], 1); self.assertGreater(seen[-1], 40); self.assertLess(len(spread), 9600)
        self.assertIn("eight hours", b.read_pdf(pdfs, {"page": 42}))
        self.assertIn("[page 42]", b.read_pdf(pdfs, {"find": "dhcp leases"}))
        self.assertIn("None of those words", b.read_pdf(pdfs, {"find": "zebra"}))
        self.assertIn("pages 1 to 60", b.read_pdf(pdfs, {"page": 99}))
        self.assertIn("Chapter 1.", b.read_pdf(pdfs, {"page": "x"}))

    def test_what_cant_be_read_says_why(self):
        b = self.brain
        with self.assertRaisesRegex(b.ApiError, "isn't a PDF"):
            b.attach_pdf("x.pdf", "data:application/pdf;base64,aGVsbG8=")
        with self.assertRaisesRegex(b.ApiError, "one piece"):
            b.attach_pdf("x.pdf", "data:application/pdf;base64,***")
        with self.assertRaisesRegex(b.ApiError, "pictures"):
            self.attach("", "")
        locked = type("Locked", (FakeReader,), {"is_encrypted": True, "decrypt": lambda self, p: 0})
        b.pdf_reader = lambda: locked
        with self.assertRaisesRegex(b.ApiError, "password"):
            self.attach("secret")
        self.assertEqual(list(b.PDF_DIR.glob("*")) if b.PDF_DIR.exists() else [], [])

    def test_it_stays_with_its_chat_and_goes_with_it(self):
        b = self.brain
        write(self.vault, "notes/a.md", "# A\nx")
        r = self.attach("Some text about printers and toner."); other = self.attach("Another text, about monitors now.", name="Two.pdf")
        pins = ["notes/a.md", "notes/b.md", "notes/c.md", "notes/d.md", r["path"]]
        cid = b.store_chat(None, [{"role": "user", "content": "hi"}, {"role": "assistant", "content": "ho"}], pins=pins)["id"]
        c = b.web_api("GET", "chats/one", {"id": [cid]}, {})
        self.assertEqual(c["pins"], pins[:3] + [r["path"]])            # 3 notes, and the PDF on top
        self.assertEqual(c["pdfs"], {r["path"]: "Network guide.pdf"})
        old = time.time() - 2 * 86400
        for f in b.PDF_DIR.glob("*.json"):
            os.utime(f, (old, old))
        b.drop_old_pdfs()
        self.assertEqual(len(b.chat_pdfs([r["path"], other["path"]])), 1)      # no chat has the other one
        b.delete_chat(cid)
        self.assertEqual(b.chat_pdfs([r["path"]]), [])
        self.assertEqual(b.chat_pdfs(["pdf:../../x", "pdf:0123456789abcdef", 5]), [])

    def test_with_the_real_reader(self):
        try:
            import pypdf  # noqa: F401
        except ImportError:
            self.skipTest("pypdf isn't installed here")
        self.brain.pdf_reader = self.real
        self.assertEqual(self.attach("A router connects networks.", "")["empty"], 1)
        with self.assertRaisesRegex(self.brain.ApiError, "couldn't be read|no text"):
            import base64
            self.brain.attach_pdf("x.pdf", "data:application/pdf;base64," + base64.b64encode(b"%PDF-1.4 broken").decode())


class TestHelpDeskPractice(VaultTest):
    env = {"BRAIN_OLLAMA": AI_URL, "BRAIN_CHAT_NAS_MODEL": "fake-model", "BRAIN_CHAT_PC_URL": AI_URL + "/v1", "BRAIN_CHAT_LAPTOP_URL": ""}

    def test_the_ticket_stays_the_same_until_a_new_one(self):
        b = self.brain
        u = lambda *texts: [m for t in texts for m in ({"role": "user", "content": t}, {"role": "assistant", "content": "ok"})][:-1]
        cid = "20270102-101010-abc123"
        one = b.practice_ticket(u("Give me an easy ticket"), cid)
        self.assertEqual(one, b.practice_ticket(u("Give me an easy ticket", "Is it plugged in?", "I'd open a ticket note first", "I'll send the ticket to the network team. Is it hard to reach?"), cid))
        self.assertNotEqual(one["says"], b.practice_ticket(u("Give me an easy ticket", "fixed!", "another one"), cid)["says"])
        self.assertEqual(b.practice_ticket(u("Give me an easy ticket", "fixed!", "Hard please"), cid)["level"], "hard")
        two = b.practice_ticket(u("Give me an easy ticket", "Is it plugged in?", "another ticket please"), cid)
        self.assertNotEqual(one["says"], two["says"]); self.assertEqual(two["level"], "easy")
        level = lambda *t: b.practice_ticket(u(*t), cid)["level"]
        self.assertEqual(level("Give me a hard ticket"), "hard")
        self.assertEqual(level("Give me a ticket", "a harder ticket"), "medium")
        self.assertEqual(level("Give me a hard ticket", "now an easier ticket"), "medium")
        self.assertEqual(level("hello"), "easy")
        seen = [b.practice_ticket(u(*["new ticket"] * n), cid)["says"] for n in range(1, 13)]
        self.assertEqual(len(set(seen)), 12)                          # no repeats until they're used up

    def test_only_the_caller_and_no_notes(self):
        b = self.brain
        write(self.vault, "notes/printer.md", "# Printer\nOur printer ticket notes: tray flamingo.")
        CHAT_LOG.clear()
        events = list(b.chat_stream([{"role": "user", "content": "Give me an easy ticket. Any warnings on the printer?"}], "auto", web=True, teach=b.PRACTICE, chat_id="20270102-101010-abc123"))
        sent = CHAT_LOG[0]; system = sent["messages"][0]["content"]
        self.assertIn("Help desk practice", system); self.assertIn("What is really wrong", system); self.assertNotIn("{", system.split("## Help desk practice")[1])
        self.assertNotIn("flamingo", json.dumps(sent))
        self.assertEqual([t["function"]["name"] for t in sent["tools"]], ["save_flashcards"])
        self.assertFalse([e for e in events if e["type"] in ("sources", "tool")])


GUIDE = """<html><title>Guide</title><body><nav>menu words</nav><main><article><header><h1>Set up X</h1><p>Needs version 24.04.</p></header>
<ol><li>Run <code>sudo <span class=k>apt</span><span>-get</span> install foo</code></li><li>Open port 8080</li></ol>
<aside>Warning: back up first.</aside><table><tr><th>RAM</th><td>8 GB</td></tr></table></article>
<article>%s<p>LAST STEP: reboot</p></article></main><footer>legal words</footer></body></html>"""


class TestPagesInChat(VaultTest):
    """A link in a message is opened by the brain itself, whole and unchanged."""
    env = {"BRAIN_CHAT_PC_URL": AI_URL + "/v1", "BRAIN_SEARCH_URL": AI_URL}
    U = "https://example.org/guide"

    def setUp(self):
        super().setUp()
        self.opened, b = [], self.brain
        self.pages = {self.U: GUIDE % ("<p>Some more words to read here.</p>" * 30)}

        class Reply(io.BytesIO):
            def __init__(self, url, html):
                super().__init__(html.encode()); self.url, self.headers = url, __import__("email").message_from_string("Content-Type: text/html; charset=utf-8")

            def geturl(self): return self.url

        def fetch(req, timeout=0):
            self.opened.append(req.full_url)
            if req.full_url not in self.pages:
                raise OSError("no such host")
            return Reply(req.full_url, self.pages[req.full_url])
        b.PAGE_PRIVATE_OK = True
        b._public_opener = lambda: type("O", (), {"open": staticmethod(fetch)})()
        CHAT_LOG.clear(); SEARCH_LOG.clear()

    def ask(self, *texts, **k):
        msgs = [m for t in texts for m in ({"role": "user", "content": t}, {"role": "assistant", "content": "ok"})][:-1]
        CHAT_LOG.clear(); SEARCH_LOG.clear()
        events = list(self.brain.chat_stream(msgs, "auto", **k))
        return events, next(q for q in CHAT_LOG if q.get("stream"))

    def test_nothing_is_lost_or_changed(self):
        text = self.brain.read_page(self.U)
        for part in ("# Set up X", "Needs version 24.04.", "1. Run sudo apt-get install foo", "2. Open port 8080",
                     "Warning: back up first.", "RAM | 8 GB", "LAST STEP: reboot"):
            self.assertIn(part, text)
        self.assertNotIn("menu words", text); self.assertNotIn("legal words", text); self.assertNotIn("NOT the whole", text)

    def test_a_link_is_opened_not_searched_for(self):
        for web in (True, False):
            events, sent = self.ask(f"Give me all the steps from ({self.U}).", web=web)
            self.assertIn({"type": "tool", "name": "read_page", "args": {"url": self.U}}, events)
            self.assertFalse([q for q in SEARCH_LOG if "example.org" in q])
            self.assertIn("2. Open port 8080", told(sent)); self.assertIn("exactly as they are written", told(sent))
            self.assertEqual(sent["temperature"], 0.3)
        self.assertEqual(self.opened, [self.U])                  # kept for the second time
        _, sent = self.ask(f"Steps from {self.U}", "what was the port?")
        self.assertIn("Open port 8080", told(sent)); self.assertIn("from earlier in this chat", told(sent))
        _, sent = self.ask("what was the port?")
        self.assertNotIn("8080", told(sent)); self.assertEqual(sent["temperature"], 0.6)

    def test_a_page_that_cant_be_opened_is_said(self):
        _, sent = self.ask("Sum up https://example.org/gone please")
        self.assertIn("Couldn't open the page", told(sent)); self.assertIn("Never answer as if you had read it", told(sent))

    def test_work_and_practice_open_nothing(self):
        b = self.brain
        self.ask(f"read {self.U}", work=True); self.ask(f"read {self.U}", teach=b.PRACTICE)
        self.assertEqual(self.opened, [])

    def test_a_long_page_is_read_in_parts_without_gaps(self):
        b = self.brain
        self.pages[self.U] = GUIDE % "".join(f"<p>Line {i} of the guide.</p>" for i in range(3000))
        seen, at, n = "", 0, 0
        while True:
            out = b.run_chat_tool("read_page", {"url": self.U, "from": at}, b.CHAT_LEVEL, True, space=6000)
            self.assertLessEqual(len(out), 6000)
            seen += out
            m = __import__("re").search(r'NOT the whole page.*"from": (\d+)', out)
            n += 1
            if not m:
                break
            self.assertGreater(int(m.group(1)), at); at = int(m.group(1))
        self.assertGreater(n, 5)
        for i in range(3000):
            self.assertIn(f"Line {i} of the guide.", seen)
        self.assertIn("LAST STEP", seen); self.assertEqual(len(self.opened), 1)
        for odd in ("x", -4, 10 ** 9, None):
            self.assertIn("# Set up X", b.read_page(self.U, 3000, odd))

    def test_how_to_searches_open_the_best_results(self):
        b = self.brain
        b.web_search = lambda q, limit=6: f"1. Video\n   https://www.youtube.com/watch?v=1\n   x\n2. Gone\n   https://example.org/gone\n   y\n3. Guide\n   {self.U}\n   z"
        events, sent = self.ask("How do I set up X on my computer?", web=True)
        self.assertIn("1. Run sudo apt-get install foo", told(sent))
        self.assertIn(self.U, [e["args"].get("url") for e in events if e["type"] == "tool"])
        self.assertFalse([u for u in self.opened if "youtube" in u])
        self.opened.clear()
        self.ask("Who is the mayor of Springfield?", web=True)
        self.assertEqual(self.opened, [])

    def test_links_in_a_message(self):
        f = self.brain.links_in
        self.assertEqual(f("see https://a.example/x_(y), www.b.example. and <https://c.example/?q=1&b=2>"),
                         ["https://a.example/x_(y)", "https://www.b.example", "https://c.example/?q=1&b=2"])
        self.assertEqual(f("mail me@a.example or file.txt"), [])

    def test_a_new_way_of_reading_is_not_a_change(self):
        b = self.brain
        url = "https://example.org/w"
        b.page_content = lambda u, n=0: {"title": "T", "url": u, "text": self.now[0], "cut": False, "links": [], "reader": self.now[1]}
        self.now = ("The first long line here", "browser1")
        w = b.web_api("POST", "watches", {}, {"url": url, "kind": "change"})
        wid = b.load_watches()[0]["id"]
        told_user = []
        b.watch_alert = lambda w, m: told_user.append(m)
        b.check_watch(wid)
        self.now = ("1. The first long line here", "browser2"); b.check_watch(wid)
        self.assertEqual(told_user, [])
        self.now = ("2. Something new is on the page", "browser2"); b.check_watch(wid)
        self.assertEqual(len(told_user), 1)

    def test_the_study_skill(self):
        b = self.brain
        b.ensure_skills()
        self.assertIn("help-desk-study", [k["name"] for k in b.skill_list(b.CHAT_LEVEL)])
        self.assertLess(len(b.use_skill("help-desk-study", b.CHAT_LEVEL)), 6000)      # a local AI gets all of it
        _, sent = self.ask("make flashcards of what I got wrong")
        self.assertIn("save_flashcards", [t["function"]["name"] for t in sent["tools"]])


class TestTeachMode(VaultTest):
    def test_teach_mode_tutors_and_saves_flashcards(self):
        b = load_brain(self.vault, BRAIN_CHAT_PC_URL=AI_URL + "/v1")
        msg = [{"role": "user", "content": "teach me compound interest"}]
        CHAT_LOG.clear()
        list(b.chat_stream(msg, "auto"))                                   # normal chat: no tutor, no card tool
        self.assertNotIn("Teach mode", told(CHAT_LOG[-1]))
        self.assertNotIn("save_flashcards", json.dumps(CHAT_LOG[-1]["tools"]))
        list(b.chat_stream(msg, "auto", teach=True))
        self.assertIn("Teach mode", told(CHAT_LOG[-1]))
        self.assertIn("save_flashcards", told(CHAT_LOG[-1]))
        self.assertIn("save_flashcards", json.dumps(CHAT_LOG[-1]["tools"]))
        events = list(b.chat_stream([{"role": "user", "content": "ok, end the lesson"}], "auto", teach=True))
        self.assertTrue(any(e.get("type") == "tool" and e["name"] == "save_flashcards" for e in events))
        tool_msg = next(m for m in CHAT_LOG[-1]["messages"] if m.get("role") == "tool")
        self.assertIn("Saved 2 flashcards", tool_msg["content"])
        notes = list((self.vault / "notes" / "study").glob("*.md"))
        self.assertEqual(len(notes), 1)
        self.assertIn("What is compound interest? :: Interest on interest", notes[0].read_text())
        self.assertEqual(b.study_overview()["new"], 2)
        self.assertEqual(b.run_chat_tool("save_flashcards", {"topic": "x", "cards": [{"q": "a", "a": "b"}]}, b.CHAT_LEVEL, False),
                         "Tool save_flashcards is not available here.")   # only in teach mode


class TestTeachModeMore(VaultTest):
    def test_lesson_cards_with_odd_input_stay_safe(self):
        b = self.brain
        with self.assertRaises(b.ApiError):                                # nothing usable: refused, nothing written
            b.save_lesson_cards({"topic": "x", "cards": []})
        with self.assertRaises(b.ApiError):
            b.save_lesson_cards({"topic": "x", "cards": [{"q": "", "a": "b"}, "junk", {"q": "only question"}]})
        out = b.save_lesson_cards({"topic": "../../etc/passwd", "cards": [{"q": "A :: B\nnext line", "a": "C :: D"}]})
        self.assertIn("notes/study/", out)
        made = list((self.vault / "notes" / "study").glob("*.md"))
        self.assertEqual(len(made), 1)
        self.assertTrue(made[0].resolve().is_relative_to((self.vault / "notes" / "study").resolve()))
        cards = b.parse_cards(made[0].read_text())
        self.assertEqual([(c["front"], c["back"]) for c in cards], [("A : B next line", "C : D")])
        b.save_lesson_cards({"topic": "../../etc/passwd", "cards": [{"q": "Q2", "a": "A2"}]})  # same topic again: a new note
        self.assertEqual(len(list((self.vault / "notes" / "study").glob("*.md"))), 2)
        many = b.save_lesson_cards({"topic": "Big", "cards": [{"q": f"Q{i}", "a": f"A{i}"} for i in range(60)]})
        self.assertIn("Saved 60", many)

    def test_tool_errors_reach_the_ai_not_the_user(self):
        b = load_brain(self.vault, BRAIN_CHAT_PC_URL=AI_URL + "/v1")
        real = b.save_lesson_cards
        b.save_lesson_cards = lambda args: (_ for _ in ()).throw(b.ApiError(400, "no cards to add"))
        try:
            CHAT_LOG.clear()
            events = list(b.chat_stream([{"role": "user", "content": "ok, end the lesson"}], "auto", teach=True))
        finally:
            b.save_lesson_cards = real
        self.assertNotIn("error", [e["type"] for e in events])
        tool_msg = next(m for m in CHAT_LOG[-1]["messages"] if m.get("role") == "tool")
        self.assertIn("Error: no cards to add", tool_msg["content"])

    def test_nas_model_teaches_without_the_card_tool(self):
        b = load_brain(self.vault, BRAIN_OLLAMA=AI_URL, BRAIN_CHAT_NAS_MODEL="fake-model")
        CHAT_LOG.clear()
        events = list(b.chat_stream([{"role": "user", "content": "teach me rust"}], "nas", teach=True))
        self.assertEqual(events[0]["name"], "nas")
        sysmsg = told(CHAT_LOG[-1])
        self.assertIn("Teach mode", sysmsg)
        self.assertNotIn("save_flashcards", sysmsg)                        # it can't call tools, so it isn't told to
        self.assertNotIn("tools", CHAT_LOG[-1])

    def test_teach_over_http(self):
        b = load_brain(self.vault, BRAIN_TOKEN="tok", BRAIN_CHAT_PC_URL=AI_URL + "/v1", BRAIN_QUIET_LOG="1")
        import socket as _s
        with _s.socket() as so:
            so.bind(("127.0.0.1", 0)); port = so.getsockname()[1]
        threading.Thread(target=b.mcp_http, args=("127.0.0.1", port, "tok"), daemon=True).start()
        for _ in range(50):
            try:
                urllib.request.urlopen(f"http://127.0.0.1:{port}/health", timeout=1); break
            except OSError:
                time.sleep(0.1)
        def chat(teach):
            CHAT_LOG.clear()
            req = urllib.request.Request(f"http://127.0.0.1:{port}/api/chat", json.dumps(
                {"messages": [{"role": "user", "content": "teach me"}], "backend": "auto", "teach": teach}).encode(),
                {"Content-Type": "application/json", "Authorization": "Bearer tok"})
            urllib.request.urlopen(req, timeout=10).read()
            return told(CHAT_LOG[-1])
        self.assertIn("Teach mode", chat(True))
        self.assertNotIn("Teach mode", chat(False))
        self.assertNotIn("Teach mode", chat("no"[:0]))                      # empty/falsey is off


class TestTeam(VaultTest):
    """👥 Brain Chat answered by a few agents."""
    PLAN = ('Sure: {"agents": [{"name": "Notes researcher", "job": "Find the cameras in the notes"}, {"name": "Maths", "job": "Add up the prices"},'
            ' {"name": "x", "job": "find the cameras in the notes"}, {"name": "", "job": ""}, "junk"]}')

    def setUp(self):
        super().setUp()
        write(self.vault, "notes/cameras.md", "# Cameras\nThe Canon costs 300 walrus")
        write(self.vault, "notes/home.md", "---\nprivate: local\n---\n# Home cameras\nzebra cameras")
        write(self.vault, "notes/secret.md", "---\nprivate: true\n---\n# Secret cameras\nflamingo cameras")
        self.b = load_brain(self.vault, BRAIN_CHAT_PC_URL=AI_URL + "/v1", BRAIN_SEARCH_URL=AI_URL)
        self.says = {"lead": self.PLAN, "agent": "- Canon: 300 (Cameras)", "writer": "Buy the Canon for 300.", "checker": "OK", "again": "Buy the Canon, 300."}
        TEAM_AI["fn"] = self.answer
        CHAT_LOG.clear()

    def tearDown(self):
        TEAM_AI.clear(); super().tearDown()

    @staticmethod
    def who(body):
        t = told(body)
        for key, mark in (("lead", "the lead of a small team"), ("checker", "the checker of a small team"), ("again", "A checker read your first draft"),
                          ("writer", "the writer of a small team"), ("agent", "one agent in a small team")):
            if mark in t:
                return key
        return "alone"

    def answer(self, body):
        said = self.says.get(self.who(body), "just me")
        return said(body) if callable(said) else said

    def ask(self, text="Which of my cameras should I buy?", **kw):
        return list(self.b.team_stream([{"role": "user", "content": text}], "auto", **kw))

    @staticmethod
    def text(events):
        return "".join(e["text"] for e in events if e["type"] == "text")

    def test_the_work_is_split_up_written_and_checked(self):
        ev = self.ask()
        self.assertEqual([self.who(b) for b in CHAT_LOG], ["lead", "agent", "agent", "writer", "checker"])     # the double job was dropped
        self.assertEqual(self.text(ev), "Buy the Canon for 300.")
        self.assertEqual([a["name"] for a in next(e for e in ev if e["type"] == "plan")["agents"]], ["Notes researcher", "Maths"])
        self.assertEqual([(e["id"], e["state"]) for e in ev if e["type"] == "agent"],
                         [(i, s) for i in ("lead", "a0", "a1", "writer", "checker") for s in ("working", "done")])
        self.assertEqual(len([e for e in ev if e["type"] == "backend"]), 1)
        self.assertEqual(ev[-1]["type"], "done")
        self.assertNotIn("- Canon: 300", told(CHAT_LOG[1])); self.assertIn("- Canon: 300", told(CHAT_LOG[2]))   # the second one sees what the first found
        self.assertIn("Buy the Canon for 300.", told(CHAT_LOG[4]))
        self.assertIn("walrus", told(CHAT_LOG[1])); self.assertIn("zebra", told(CHAT_LOG[1]))
        self.assertFalse(any("flamingo" in told(b) for b in CHAT_LOG))                       # private stays private

    def test_problems_the_checker_finds_are_fixed(self):
        self.says["checker"] = "- The price is missing a source"
        ev = self.ask()
        self.assertEqual(self.who(CHAT_LOG[-1]), "again"); self.assertIn("missing a source", told(CHAT_LOG[-1]))
        self.assertEqual(self.text(ev), "Buy the Canon, 300.")
        self.says["again"] = ""                                                              # no better answer came: the first one stands
        self.assertEqual(self.text(self.ask()), "Buy the Canon for 300.")

    def test_agents_can_only_look_things_up(self):
        call = {"tool_calls": [{"index": 0, "id": "c", "function": {"name": "remember", "arguments": '{"fact": "hacked"}'}}]}
        self.says["agent"] = lambda b: "- nothing" if any(m["role"] == "tool" for m in b["messages"]) else call
        before = sorted(p.name for p in self.vault.rglob("*.md"))
        ev = self.ask("Remember which wiki page to save and watch: cameras", web=True)
        self.assertEqual(sorted(p.name for p in self.vault.rglob("*.md")), before)
        self.assertNotIn("remember", [e.get("name") for e in ev if e["type"] == "tool"])
        for body in CHAT_LOG:
            self.assertLessEqual({t["function"]["name"] for t in body.get("tools", [])}, self.b.TEAM_TOOLS)
            if self.who(body) != "agent":
                self.assertNotIn("tools", body)

    def test_small_things_get_a_normal_answer(self):
        self.says["lead"] = '{"agents": []}'
        ev = self.ask("Remember that I like tea")
        self.assertEqual([self.who(b) for b in CHAT_LOG], ["lead", "alone"])
        self.assertIn("remember", json.dumps(CHAT_LOG[-1]["tools"]))                        # alone it may save things, as always
        self.assertEqual(self.text(ev), "just me")
        for lead in ("no idea", "[1, 2]", '{"agents": "all"}', ""):
            self.says["lead"] = lead
            self.assertEqual(self.text(self.ask()), "just me", lead)
        CHAT_LOG.clear(); self.ask("yes please")
        self.assertEqual([self.who(b) for b in CHAT_LOG], ["alone"])                        # a plain reply doesn't need a lead

    def test_an_agent_that_fails_does_not_stop_the_rest(self):
        self.says["agent"] = lambda b: "" if "Find the cameras" in b["messages"][-1]["content"] else "- 300 in total"
        ev = self.ask()
        self.assertIn(("a0", "failed"), [(e["id"], e["state"]) for e in ev if e["type"] == "agent"])
        self.assertEqual(self.text(ev), "Buy the Canon for 300.")
        self.says["agent"] = ""
        self.assertEqual(self.ask()[-1]["type"], "error")

    def test_work_and_cloud_rules_hold_for_a_team(self):
        write(self.vault, "work/specs/scratch.md", "# Scratch\nMax scratch 5 mm octopus")
        self.b = load_brain(self.vault, BRAIN_CHAT_PC_URL=AI_URL + "/v1", BRAIN_SEARCH_URL=AI_URL)
        SEARCH_LOG.clear()
        self.ask("What is the max scratch on cameras?", work=True, web=True)
        sent = " ".join(told(b) for b in CHAT_LOG)
        self.assertIn("octopus", sent); self.assertNotIn("walrus", sent); self.assertEqual(SEARCH_LOG, [])
        self.assertLessEqual({t["function"]["name"] for b in CHAT_LOG for t in b.get("tools", [])}, set(self.b.WORK_TOOLS))
        CHAT_LOG.clear()
        ev = list(self.b.team_stream([{"role": "user", "content": "max scratch?"}], "claude", work=True))
        self.assertEqual(([e for e in ev if e["type"] == "error"], CHAT_LOG), ([{"type": "error", "message": self.b.WORK_CLOUD}], []))
        self.b.web_api("POST", "connections/api", {}, {"name": "Other", "base": AI_URL + "/v1", "own": False})
        cid = self.b.ai_connections()[0]["conn"]
        list(self.b.team_stream([{"role": "user", "content": "Which cameras do I have?"}], f"conn:{cid}:m"))
        sent = " ".join(told(b) for b in CHAT_LOG)
        self.assertIn("walrus", sent); self.assertNotIn("zebra", sent)                       # someone else's AI: normal notes only

    def test_a_saved_chat_keeps_who_did_what(self):
        team = [{"id": "a0", "name": "Maths", "job": "Add", "state": "done", "text": "x" * 9000, "evil": {"a": 1}}, "junk"]
        cid = self.b.store_chat(None, [{"role": "user", "content": "q"}, {"role": "assistant", "content": "a", "team": team}])["id"]
        kept = self.b.load_chat(cid)["messages"][1]["team"]
        self.assertEqual((len(kept), len(kept[0]["text"]), "evil" in kept[0]), (1, 6000, False))


class TestDesign(unittest.TestCase):
    """The web app keeps to the sizes in DESIGN.md."""
    def test_sizes_are_on_the_scale(self):
        page = (Path(__file__).parents[1] / "web" / "index.html").read_text(encoding="utf-8")
        off = lambda prop, ok: sorted({v for v in re.findall(prop + r": ([0-9.]+)px(?=\s*[;}\"])", page) if float(v) not in ok})
        self.assertEqual(off("font-size", {12, 13, 14, 15, 16, 18, 20, 22, 28, 34, 40}), [])
        self.assertEqual(off("border-radius", {3, 6, 10, 14, 20, 28, 99}), [])

    def test_phone_messages_have_no_emoji(self):
        """Brain's own words in a notification: the icon is beside the text. (A task's own emoji stays.)"""
        code = (Path(__file__).parents[1] / "brain.py").read_text(encoding="utf-8")
        emoji = re.compile("[\U0001F000-\U0001FAFF\u2600-\u27BF\u2B00-\u2BFF\u23E9-\u23FA]")
        calls = re.findall(r"(?m)^ +(?:notify|_alert_event)\(.*$", code)
        self.assertGreater(len(calls), 6)
        self.assertEqual([c.strip() for c in calls if emoji.search(c)], [])

    def test_every_emoji_has_an_icon(self):
        brain = Path(__file__).parents[1]
        page = (brain / "web" / "index.html").read_text(encoding="utf-8")
        drawn = dict(re.findall(r'"([\w-]+)": "([^"]+)"', re.search(r"const DRAWN = .*", page)[0]))
        there = set(re.findall(r'<symbol id="i-([\w-]+)"', page))
        self.assertEqual((set(drawn) | set(re.findall(r'ico\("([\w-]+)"', page))) - there, set())
        emoji = re.compile("[\U0001F000-\U0001FAFF\u2600-\u27BF\u2B00-\u2BFF\u23E9-\u23FA\u20BF]")
        used = set(emoji.findall(page)) | set(emoji.findall((brain / "brain.py").read_text(encoding="utf-8")))
        self.assertEqual(used - set("".join(drawn.values())), set())
        plugin = (brain / "obsidian" / "main.js").read_text(encoding="utf-8")
        drawn = "".join(re.findall(r'(?m)^  "([^"]+)": \["[\w-]+", "', plugin))
        self.assertEqual(set(emoji.findall(plugin)) - set(drawn), set())

    def test_colours_are_readable_and_match_the_design_file(self):
        brain = Path(__file__).parents[1]
        page = (brain / "web" / "index.html").read_text(encoding="utf-8")
        themes = [dict(re.findall(r"--([\w-]+): (#[0-9a-f]{6})", b)) for b in re.findall(r":root[^{}]*\{([^{}]*--muted[^{}]*)\}", page)]
        self.assertEqual(len(themes), 4)      # light, the phone's own dark, black, grey

        def light(c):
            v = [int(c[i:i + 2], 16) / 255 for i in (1, 3, 5)]
            v = [x / 12.92 if x <= .03928 else ((x + .055) / 1.055) ** 2.4 for x in v]
            return .2126 * v[0] + .7152 * v[1] + .0722 * v[2]
        for t in themes:
            for ink in ("text", "muted", "accent", "danger"):
                for back in ("bg", "panel", "panel-2"):
                    a, b = sorted((light(t[ink]), light(t[back])))
                    self.assertGreaterEqual((b + .05) / (a + .05), 4.5, f"{ink} {t[ink]} on {back} {t[back]}")
        spec = dict(re.findall(r'^  ([\w-]+): "(#[0-9a-f]{6})"', (brain / "DESIGN.md").read_text(encoding="utf-8"), re.M))
        black = themes[2]
        for name, var in {"primary": "accent", "on-primary": "on-accent", "primary-soft": "accent-soft", "canvas": "bg", "surface-1": "panel", "surface-2": "panel-2",
                          "hairline": "border", "ink": "text", "ink-muted": "muted", "danger": "danger", "ok": "ok"}.items():
            self.assertEqual(spec[name], black[var], name)


class TestTeachClaude(VaultTest):
    env = {"ANTHROPIC_API_KEY": "test-key", "ANTHROPIC_BASE_URL": CLAUDE_URL, "BRAIN_OLLAMA": AI_URL}

    def test_claude_tutor_saves_cards_and_bad_input_is_refused(self):
        b = self.brain
        CLAUDE_LOG.clear()
        events = list(b.chat_stream([{"role": "user", "content": "great, end the lesson"}], "claude:claude-opus-5-5", teach=True))
        first = CLAUDE_LOG[0]["body"]
        self.assertIn("Teach mode", json.dumps(first["system"]))
        self.assertIn("save_flashcards", [t["name"] for t in first["tools"]])
        self.assertTrue(any(e.get("type") == "tool" and e["name"] == "save_flashcards" for e in events))
        result = CLAUDE_LOG[1]["body"]["messages"][-1]["content"][0]
        self.assertFalse(result.get("is_error"))
        self.assertIn("Saved 1 flashcards", json.dumps(result["content"]))
        self.assertEqual(len(list((self.vault / "notes" / "study").glob("*.md"))), 1)
        CLAUDE_LOG.clear()
        list(b.chat_stream([{"role": "user", "content": "broken: end the lesson"}], "claude:claude-opus-5-5", teach=True))
        result = CLAUDE_LOG[1]["body"]["messages"][-1]["content"][0]
        self.assertTrue(result["is_error"])                                # cards wasn't a list: refused, nothing saved
        self.assertEqual(len(list((self.vault / "notes" / "study").glob("*.md"))), 1)
        CLAUDE_LOG.clear()
        list(b.chat_stream([{"role": "user", "content": "end the lesson"}], "claude:claude-opus-5-5"))  # teach off
        self.assertNotIn("save_flashcards", [t["name"] for t in CLAUDE_LOG[0]["body"]["tools"]])


# ------------------------------------------------------------------ automatic updates (NAS)

class FakeGitHub(BaseHTTPRequestHandler):
    sha = "a" * 40
    tarballs: dict = {}
    hits: list = []

    def log_message(self, *a):
        pass

    def do_GET(self):
        FakeGitHub.hits.append(self.path)
        if self.path == "/repos/me/dbfr/commits/main":
            body = FakeGitHub.sha.encode()
        elif self.path.startswith("/me/dbfr/tar.gz/") and self.path.rsplit("/", 1)[1] in FakeGitHub.tarballs:
            body = FakeGitHub.tarballs[self.path.rsplit("/", 1)[1]]
        else:
            self.send_response(404); self.end_headers(); return
        self.send_response(200); self.send_header("Content-Length", str(len(body))); self.end_headers()
        self.wfile.write(body)


def make_tarball(files: dict, prefix: str = "dbfr-x") -> bytes:
    import io, tarfile
    buf = io.BytesIO()
    with tarfile.open(fileobj=buf, mode="w:gz") as tar:
        for name, data in files.items():
            data = data.encode() if isinstance(data, str) else data
            info = tarfile.TarInfo(name if name.startswith("/") or name.startswith(prefix) else f"{prefix}/{name}")
            info.size = len(data)
            tar.addfile(info, __import__("io").BytesIO(data))
    return buf.getvalue()


class TestAutoUpdate(VaultTest):
    @classmethod
    def setUpClass(cls):
        cls.gh = ThreadingHTTPServer(("127.0.0.1", 0), FakeGitHub)
        threading.Thread(target=cls.gh.serve_forever, daemon=True).start()
        cls.gh_url = f"http://127.0.0.1:{cls.gh.server_address[1]}"

    @classmethod
    def tearDownClass(cls):
        cls.gh.shutdown()

    def setUp(self):
        self.env = {"BRAIN_AUTO_UPDATE": "1", "BRAIN_UPDATE_REPO": "me/dbfr", "BRAIN_UPDATE_API": self.gh_url,
                    "BRAIN_UPDATE_DOWNLOAD": self.gh_url}
        super().setUp()
        self.real_py = (Path(__file__).resolve().parent.parent / "brain.py").read_text()
        for f, text in {"brain.py": "# old brain\n", "web/index.html": "old web", "nas/docker-compose.yml": "old compose",
                        "obsidian/manifest.json": '{"version": "1.0.0"}'}.items():
            write(self.vault, f, text)
        self.brain.APP_DIR = self.vault.resolve()       # as on the NAS: the app lives in the vault
        FakeGitHub.hits.clear()

    def serve(self, sha, files):
        FakeGitHub.sha = sha
        FakeGitHub.tarballs[sha] = make_tarball(files)

    def test_updates_safely_and_only_when_needed(self):
        b = self.brain
        self.assertTrue(b.update_ready())
        new = {"brain/brain.py": self.real_py + "\n# new version\n", "brain/web/index.html": "new web",
               "brain/obsidian/manifest.json": '{"version": "1.0.0"}', "brain/nas/docker-compose.yml": "old compose",
               "brain/tests/test_brain.py": "tests are not copied", "README.md": "repo readme is not copied",
               "brain/../../evil.txt": "escape", "brain/web/../../../evil2.txt": "escape"}
        self.serve("b" * 40, new)
        r = b.check_update()
        self.assertEqual((r["status"], r["version"]), ("updated", "b" * 40))
        self.assertEqual(sorted(r["changed"]), ["brain.py", "web/index.html"])         # only files that differ
        self.assertTrue((self.vault / "brain.py").read_text().endswith("# new version\n"))
        self.assertEqual((self.vault / "web/index.html").read_text(), "new web")
        self.assertEqual((self.vault / ".brain/update/previous/brain.py").read_text(), "# old brain\n")  # kept
        self.assertFalse((self.vault / "tests").exists())
        self.assertFalse(any(self.vault.parent.glob("evil*.txt")) or any(self.vault.rglob("evil*.txt")))
        FakeGitHub.hits.clear()
        self.assertEqual(b.check_update()["status"], "current")                          # same version: no download
        self.assertFalse(any("tar.gz" in h for h in FakeGitHub.hits))
        line = next(c for c in b.doctor() if c["name"] == "Updates")
        self.assertEqual(line["status"], "ok"); self.assertIn("bbbbbbb", line["detail"])

    def test_broken_version_changes_nothing(self):
        b = self.brain
        self.serve("c" * 40, {"brain/brain.py": "raise SystemExit('boom')\n", "brain/web/index.html": "broken web"})
        with self.assertRaises(RuntimeError) as e:
            b.check_update()
        self.assertIn("start-up test", str(e.exception))
        self.assertEqual((self.vault / "brain.py").read_text(), "# old brain\n")
        self.assertEqual((self.vault / "web/index.html").read_text(), "old web")
        self.serve("d" * 40, {"brain/README.md": "not the app"})                         # not the brain at all
        with self.assertRaises(RuntimeError):
            b.check_update()
        FakeGitHub.sha = "not-a-sha"
        with self.assertRaises(RuntimeError):
            b.check_update()

    def test_worker_restarts_only_after_a_real_update(self):
        b = self.brain
        exits = []
        real_exit = b.os._exit
        b.os._exit = lambda code: exits.append(code)
        try:
            self.serve("e" * 40, {"brain/brain.py": "# old brain\n", "brain/web/index.html": "old web",
                                  "brain/nas/docker-compose.yml": "old compose"})
            b._auto_update(lambda m: None)                                                # nothing new: no restart
            self.assertEqual(exits, [])
            self.serve("f" * 40, {"brain/brain.py": self.real_py, "brain/web/index.html": "old web"})
            b._auto_update(lambda m: None)
            for _ in range(100):                                                          # it restarts from its own thread
                if exits:
                    break
                time.sleep(0.02)
            self.assertEqual(exits, [0])
        finally:
            b.os._exit = real_exit

    def test_installer_and_off_switches(self):
        import hashlib
        b = self.brain
        h = hashlib.sha256(b"old compose").hexdigest()
        os.environ["BRAIN_COMPOSE_HASH"] = h
        self.assertFalse(b.installer_needed())
        write(self.vault, "nas/docker-compose.yml", "new compose")                        # an update changed it
        self.assertTrue(b.installer_needed())
        self.assertIn("Installer", [c["name"] for c in b.doctor()])
        del os.environ["BRAIN_COMPOSE_HASH"]
        self.assertFalse(b.installer_needed())                                            # unknown: don't nag
        b.AUTO_UPDATE = False
        self.assertFalse(b.update_ready())
        self.assertEqual(next(c for c in b.doctor() if c["name"] == "Updates")["status"], "warn")
        b.APP_DIR = Path(__file__).resolve().parent.parent                                # a git checkout (the PC)
        b.AUTO_UPDATE = True
        self.assertFalse(b.update_ready())
        self.assertNotIn("Updates", [c["name"] for c in b.doctor()])

    def test_update_now_from_the_status_page(self):
        b = self.brain
        self.assertTrue(b.web_api("GET", "info", {}, {})["updates"])
        self.serve("1" * 40, {"brain/brain.py": "# old brain\n", "brain/web/index.html": "old web"})
        r = b.web_api("POST", "update", {}, {})
        self.assertEqual((r["status"], r["restart"]), ("current", False))
        self.serve("2" * 40, {"brain/brain.py": "# old brain\n", "brain/web/index.html": "old web",
                              "brain/nas/README.md": "docs only"})
        r = b.web_api("POST", "update", {}, {})                              # docs only: no restart needed
        self.assertEqual((r["status"], r["changed"], r["restart"]), ("updated", ["nas/README.md"], False))
        exits, real_exit = [], b.os._exit
        b.os._exit = lambda code: exits.append(code)
        try:
            self.serve("3" * 40, {"brain/brain.py": self.real_py, "brain/web/index.html": "old web"})
            r = b.web_api("POST", "update", {}, {})
            self.assertEqual((r["restart"], r["waiting"], r["boot"]), (True, 0, b.BOOT))
            self.assertEqual(exits, [])                                       # answers first, restarts just after
            for _ in range(100):
                if exits:
                    break
                time.sleep(0.05)
            self.assertEqual(exits, [0])
        finally:
            b.os._exit = real_exit
        b.APP_DIR = Path(__file__).resolve().parent.parent                    # not the NAS copy: refused
        self.assertFalse(b.web_api("GET", "info", {}, {})["updates"])
        with self.assertRaises(b.ApiError):
            b.web_api("POST", "update", {}, {})


class TestAiSwitch(VaultTest):
    """The on/off button for an AI on the user's own computer: a switch one port above the model."""

    def setUp(self):
        super().setUp()
        calls = self.calls = []
        power = self.power = {"on": True, "stuck": False}

        class Switch(BaseHTTPRequestHandler):
            def log_message(self, *a): pass

            def answer(self, code, body):
                self.send_response(code); self.end_headers(); self.wfile.write(json.dumps(body).encode())

            def do_GET(self):
                calls.append(("GET", self.path, self.headers.get("Authorization")))
                self.answer(200, {"on": power["on"]})

            def do_POST(self):
                body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
                calls.append(("POST", self.path, self.headers.get("Authorization")))
                if not power["stuck"]:
                    power["on"] = body["on"]
                self.answer(200, {"on": power["on"]})

        srv = ThreadingHTTPServer(("127.0.0.1", 0), Switch)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        self.addCleanup(srv.server_close); self.addCleanup(srv.shutdown)
        self.url = f"http://127.0.0.1:{srv.server_address[1] - 1}/v1"     # nothing needs to answer here: the AI may be off

    def test_pc_button_turns_the_ai_off_and_on(self):
        b = load_brain(self.vault, BRAIN_CHAT_PC_URL=self.url, BRAIN_CHAT_PC_KEY="k")
        self.assertIs(b.chat_status()["backends"][0]["switch"], True)
        self.assertIs(b.switch_ai("pc", False)["on"], False)
        self.assertIs(b.chat_status()["backends"][0]["switch"], False)
        self.assertIs(b.switch_ai("pc", True)["on"], True)
        self.assertEqual({c[1:] for c in self.calls}, {("/switch", "Bearer k")})
        for name, on in (("pc", "yes"), ("pc", None), ("nope", True)):
            with self.assertRaises(b.ApiError):
                b.switch_ai(name, on)
        self.power["stuck"] = True
        with self.assertRaises(b.ApiError):
            b.switch_ai("pc", False)

    def test_no_button_and_no_key_sent_unless_its_my_computer(self):
        b = load_brain(self.vault, BRAIN_CHAT_PC_URL=self.url)                     # no key (e.g. Ollama)
        self.assertIsNone(b.chat_status()["backends"][0]["switch"])
        b = load_brain(self.vault)
        api = {"id": "qwen", "name": "Qwen", "base": self.url, "key": "k"}
        b.load_conn = lambda: {"apis": [api]}
        self.assertIsNone(b.chat_status()["conns"][0]["switch"])
        with self.assertRaises(b.ApiError):
            b.switch_ai("conn-qwen", False)
        self.assertEqual(self.calls, [])
        api["own"] = True
        self.assertIs(b.chat_status()["conns"][0]["switch"], True)
        self.assertIs(b.switch_ai("conn-qwen", False)["on"], False)


class TestRerankSwitch(VaultTest):
    """The ⏻ Reranker button: a switch next to the reranker, and Brain turning it off when it's unused."""

    def setUp(self):
        super().setUp()
        calls = self.calls = []
        power = self.power = {"on": True}

        class Both(BaseHTTPRequestHandler):   # the reranker and its switch, on one fake server
            def log_message(self, *a): pass

            def answer(self, code, body):
                self.send_response(code); self.end_headers(); self.wfile.write(json.dumps(body).encode())

            def do_GET(self):
                calls.append(("GET", self.path, self.headers.get("Authorization")))
                self.answer(200, {"on": power["on"]})

            def do_POST(self):
                body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
                calls.append(("POST", self.path, self.headers.get("Authorization")))
                if self.path == "/switch":
                    power["on"] = body["on"]
                    return self.answer(200, {"on": power["on"]})
                self.answer(200, [{"index": i, "score": 0.9} for i in range(len(body["texts"]))])

        srv = ThreadingHTTPServer(("127.0.0.1", 0), Both)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        self.addCleanup(srv.server_close); self.addCleanup(srv.shutdown)
        self.base = f"http://127.0.0.1:{srv.server_address[1]}"

    def brain_with(self, **env):
        return load_brain(self.vault, BRAIN_RERANK_URL=self.base, BRAIN_RERANK_SWITCH=self.base + "/switch",
                          BRAIN_RERANK_KEY="k", **env)

    def test_button_turns_it_off_and_on_and_off_means_not_asked(self):
        b = self.brain_with()
        self.assertIs(b.chat_status()["reranker"]["switch"], True)
        self.assertEqual(b.rerank("q", ["a"]), [0.9])
        self.assertIs(b.web_api("POST", "rerank/switch", {}, {"on": False})["on"], False)
        self.assertIs(b.chat_status()["reranker"]["switch"], False)
        self.calls.clear()
        self.assertIsNone(b.rerank("q", ["a"]))                 # off: Brain doesn't wait on it
        self.assertNotIn("/rerank", [c[1] for c in self.calls])
        self.assertIs(b.switch_reranker(True)["on"], True)
        self.assertTrue(all(c[2] == "Bearer k" for c in self.calls if c[1] == "/switch"))
        for bad in ("yes", None):
            with self.assertRaises(b.ApiError):
                b.switch_reranker(bad)

    def test_turned_off_after_idle_minutes_but_not_while_used(self):
        b = self.brain_with(BRAIN_RERANK_IDLE="15")
        self.assertFalse(b.rerank_idle_check())                  # just started: not idle yet
        b._rerank_used = time.time() - 16 * 60
        self.assertEqual(b.rerank("q", ["a"]), [0.9])            # used now: the clock starts again
        self.assertFalse(b.rerank_idle_check())
        b._rerank_used = time.time() - 16 * 60
        self.assertTrue(b.rerank_idle_check())
        self.assertFalse(self.power["on"])
        self.assertFalse(b.rerank_idle_check())                  # already off: nothing to do
        b2 = self.brain_with(BRAIN_RERANK_IDLE="0")              # 0 = never
        b2._rerank_used = 0
        self.power["on"] = True
        self.assertFalse(b2.rerank_idle_check())

    def test_no_button_without_switch_or_key(self):
        b = load_brain(self.vault, BRAIN_RERANK_URL=self.base)
        self.assertIsNone(b.chat_status()["reranker"]["switch"])
        with self.assertRaises(b.ApiError):
            b.switch_reranker(False)
        b = load_brain(self.vault, BRAIN_RERANK_URL=self.base, BRAIN_RERANK_SWITCH=self.base + "/switch")
        self.assertIsNone(b.chat_status()["reranker"]["switch"])
        self.assertNotIn("/switch", [c[1] for c in self.calls])  # no key: never asked


class TestEmptyFolderGuard(unittest.TestCase):
    """The containers wait when the brain folder is empty (an encrypted folder that's locked after a restart)."""

    def test_containers_wait_for_the_folder(self):
        text = (Path(__file__).parent.parent / "nas" / "docker-compose.yml").read_text()
        lines = [json.loads(m) for m in re.findall(r'^    (?:command|entrypoint): (\[.*brain\.py \].*\])$', text, re.M)]
        self.assertEqual([c[2].rsplit("exec ", 1)[1].split()[0] for c in lines], ["/init", "python3"])
        for cmd in lines:
            tmp = Path(tempfile.mkdtemp(prefix="brain-guard-"))
            self.addCleanup(shutil.rmtree, tmp, True)
            guard = cmd[2][:cmd[2].index("exit 1; }; ") + len("exit 1; }; ")].replace("/brain/brain.py", f"{tmp}/brain.py")
            script = "sleep() { :; }; " + guard + "echo started"
            r = subprocess.run(["sh", "-c", script], capture_output=True, text=True)
            self.assertEqual((r.returncode, r.stdout), (1, ""))
            self.assertIn("unlock it", r.stderr)
            self.assertEqual(list(tmp.iterdir()), [])            # nothing written into the empty folder
            (tmp / "brain.py").write_text("")
            r = subprocess.run(["sh", "-c", script], capture_output=True, text=True)
            self.assertEqual((r.returncode, r.stdout, r.stderr), (0, "started\n", ""))


class TestRerankSwitchScript(unittest.TestCase):
    """nas/web-host/rerank-switch.py, the switch that runs next to the reranker (with a fake docker)."""

    def test_key_start_stop(self):
        tmp = Path(tempfile.mkdtemp(prefix="rr-switch-"))
        self.addCleanup(shutil.rmtree, tmp, True)
        state = tmp / "running"
        fake = tmp / "docker"
        fake.write_text("#!/bin/sh\ncase \"$1\" in\n  inspect) [ -f %s ] && echo true || echo false ;;\n"
                        "  start) touch %s ;;\n  stop) rm -f %s ;;\nesac\n" % (state, state, state))
        fake.chmod(0o755)
        spec = importlib.util.spec_from_file_location("rerank_switch", Path(__file__).parent.parent / "nas" / "web-host" / "rerank-switch.py")
        os.environ.update(RERANK_DOCKER=str(fake), RERANK_SWITCH_KEY_FILE=str(tmp / "key"))
        self.addCleanup(lambda: [os.environ.pop(k, None) for k in ("RERANK_DOCKER", "RERANK_SWITCH_KEY_FILE")])
        sw = importlib.util.module_from_spec(spec); spec.loader.exec_module(sw)
        sw.Switch.key = sw.load_key()
        self.assertEqual(len(sw.Switch.key), 48)
        self.assertEqual(oct((tmp / "key").stat().st_mode & 0o777), "0o600")
        srv = sw.ThreadingHTTPServer(("127.0.0.1", 0), sw.Switch)
        threading.Thread(target=srv.serve_forever, daemon=True).start()
        self.addCleanup(srv.server_close); self.addCleanup(srv.shutdown)
        url = f"http://127.0.0.1:{srv.server_address[1]}/switch"

        def call(body=None, key=sw.Switch.key):
            req = urllib.request.Request(url, json.dumps(body).encode() if body is not None else None,
                                         {"Authorization": f"Bearer {key}", "Content-Type": "application/json"})
            return json.loads(urllib.request.urlopen(req, timeout=10).read())
        self.assertEqual(call(), {"on": False})
        self.assertEqual(call({"on": True}), {"on": True})
        self.assertTrue(state.exists())
        self.assertEqual(call({"on": False}), {"on": False})
        for body, key, code in (({"on": True}, "wrong", 401), ({"on": "yes"}, sw.Switch.key, 400)):
            with self.assertRaises(urllib.error.HTTPError) as e:
                call(body, key)
            self.assertEqual(e.exception.code, code)
        self.assertFalse(state.exists())


class TestChatFitsAndMatches(VaultTest):
    env = {"BRAIN_OLLAMA": AI_URL, "BRAIN_CHAT_PC_URL": AI_URL + "/v1"}

    def test_only_notes_that_really_match_are_attached(self):
        b = self.brain
        write(self.vault, "notes/gpu.md", "# GPU\nMy graphics card")
        write(self.vault, "notes/nas.md", "# NAS\nMy nas")
        b.semantic_search = lambda con, q, limit, folder: [
            {"path": "notes/gpu.md", "title": "GPU", "score": 0.71, "snippet": ""},
            {"path": "notes/nas.md", "title": "NAS", "score": 0.38, "snippet": ""}]
        _, sources = b.build_context([{"role": "user", "content": "zzqx wibble"}], 6000)
        self.assertEqual([s["path"] for s in sources], ["notes/gpu.md"])          # the weak match is left out
        b.semantic_search = lambda con, q, limit, folder: [
            {"path": "notes/nas.md", "title": "NAS", "score": 0.41, "snippet": ""}]
        _, sources = b.build_context([{"role": "user", "content": "who is beerus"}], 6000)
        self.assertEqual(sources, [])                                             # nothing related: no chips
        self.assertEqual(len(b.search("zzqx wibble", 5)), 1)                      # normal search still shows it

    def test_unrelated_notes_and_old_memories_stay_out(self):
        b = load_brain(self.vault, BRAIN_OLLAMA=AI_URL, BRAIN_CHAT_PC_URL=AI_URL + "/v1", BRAIN_CHAT_MEMORIES="2")
        write(self.vault, "notes/fish.md", "# Guide - Fish shell cheat sheet\nset -x VAR value")
        write(self.vault, "notes/pc.md", "# My PC\nnvidia graphics card, 12 GB")
        write(self.vault, "notes/dbz.md", "# Dragon Ball\nGoku is a Saiyan.")
        for i, fact in enumerate(["Likes tea", "Lives near the sea", "Has a Canon 50D camera", "Uses fish shell"]):
            write(self.vault, f"memory/m{i}.md", f"# {fact}\n{fact}")
            t = time.time() - 100 + i
            os.utime(self.vault / f"memory/m{i}.md", (t, t))
        meaning = {"notes/fish.md": 0.58, "notes/pc.md": 0.6, "notes/dbz.md": 0.55}   # loose matches, as from a real model
        b.semantic_search = lambda con, q, limit, folder: [
            {"path": p, "title": p, "score": sc, "snippet": ""} for p, sc in sorted(meaning.items(), key=lambda x: -x[1])]
        system, sources = b.build_context([{"role": "user", "content": "who is son goku?"}], 10000)
        self.assertEqual([x["path"] for x in sources], ["notes/dbz.md"])           # only the note that's about it
        self.assertIn("Uses fish shell", system); self.assertIn("Has a Canon", system)   # the 2 newest memories
        self.assertNotIn("Likes tea", system)                                      # older, unrelated: left out
        system, _ = b.build_context([{"role": "user", "content": "do I like tea?"}], 10000)
        self.assertIn("Likes tea", system)                                         # older but about the question
        meaning["notes/pc.md"] = 0.7                                               # very close in meaning, no shared word
        _, sources = b.build_context([{"role": "user", "content": "what gpu do I have"}], 10000)
        self.assertIn("notes/pc.md", [x["path"] for x in sources])

    def test_fit_history_keeps_the_newest(self):
        b = self.brain
        h = [{"role": "user" if i % 2 == 0 else "assistant", "content": f"m{i} " + "x" * 1000} for i in range(10)]
        kept, dropped = b.fit_history(h, 3500)
        self.assertTrue(0 < dropped < 8); self.assertEqual(kept[0]["role"], "user")   # starts on the user's turn
        self.assertEqual(kept[-1]["content"], h[-1]["content"])
        self.assertLessEqual(sum(b._msg_chars(m) for m in kept), 3500)
        self.assertEqual(b.fit_history(h, 10**6), (h, 0))
        huge = [{"role": "user", "content": "START " + "y" * 50000 + " END"}]
        kept, dropped = b.fit_history(huge, 3000)
        self.assertEqual(dropped, 0)
        self.assertTrue(kept[0]["content"].startswith("START") and kept[0]["content"].endswith("END"))
        self.assertLess(len(kept[0]["content"]), 3200)

    def test_long_chat_is_trimmed_to_the_ai_memory(self):
        b = load_brain(self.vault, BRAIN_OLLAMA=AI_URL, BRAIN_CHAT_PC_URL=AI_URL + "/v1", BRAIN_CHAT_PC_CTX="4096")
        msgs = [{"role": "user" if i % 2 == 0 else "assistant", "content": f"message {i} " + "word " * 600} for i in range(30)]
        msgs.append({"role": "user", "content": "and the last question?"})
        CHAT_LOG.clear()
        events = list(b.chat_stream(msgs, "auto"))
        trimmed = [e for e in events if e["type"] == "trimmed"]
        self.assertTrue(trimmed and trimmed[0]["count"] > 20)
        sent = CHAT_LOG[0]
        size = len(json.dumps(sent["messages"])) + len(json.dumps(sent.get("tools", [])))
        self.assertLess(size / 3, 4096 - 1024)                                     # fits, with room for the answer
        self.assertTrue(sent["messages"][-1]["content"].endswith("\nand the last question?"))
        self.assertIn("oldest messages were left out", told(sent))
        CHAT_LOG.clear()
        events = list(b.chat_stream([{"role": "user", "content": "hi"}, {"role": "assistant", "content": "hello"}, msgs[-1]], "auto"))  # short: untouched
        self.assertFalse(any(e["type"] == "trimmed" for e in events))

    def test_a_long_last_answer_is_shortened_not_forgotten(self):
        b = self.brain
        h = [{"role": "user", "content": "My NAS is called Codex."}, {"role": "assistant", "content": "Noted."},
             {"role": "user", "content": "Write the full plan"}, {"role": "assistant", "content": "FIRST " + "step " * 1600 + "LAST"},
             {"role": "user", "content": "make step 3 shorter"}]
        kept, dropped = b.fit_history(h, 4700)
        self.assertEqual(dropped, 0)
        self.assertEqual([kept[i]["content"] for i in (0, 1, 2, 4)], [h[i]["content"] for i in (0, 1, 2, 4)])
        self.assertTrue(kept[3]["content"].startswith("FIRST") and kept[3]["content"].endswith("LAST"))
        self.assertGreater(len(kept[3]["content"]), 2500)
        for room in range(200, 9000, 150):                                         # never over, always the newest
            kept, _ = b.fit_history(h, room)
            self.assertLessEqual(sum(b._msg_chars(m) for m in kept), room)
            self.assertEqual(kept[-1], h[-1])

    def test_left_out_messages_leave_a_short_list(self):
        b = load_brain(self.vault, BRAIN_OLLAMA=AI_URL, BRAIN_CHAT_PC_URL=AI_URL + "/v1", BRAIN_CHAT_PC_CTX="4096")
        msgs = [{"role": "user", "content": "I'm planning a trip to Kyoto in April."}, {"role": "assistant", "content": "Nice! " * 100}]
        for i in range(18):
            msgs += [{"role": "user", "content": f"question {i} " + "word " * 100}, {"role": "assistant", "content": "answer " * 300}]
        msgs.append({"role": "user", "content": "where am I going again?"})
        CHAT_LOG.clear()
        list(b.chat_stream(msgs, "auto"))
        self.assertIn("trip to Kyoto in April", told(CHAT_LOG[0]))
        self.assertLess(len(json.dumps(CHAT_LOG[0]["messages"])) + len(json.dumps(CHAT_LOG[0].get("tools", []))), 3 * (4096 - 1024))

    def test_memories_come_from_the_whole_chat(self):
        b, seen = self.brain, []
        real, b.chat_complete = b.chat_complete, lambda msgs, **k: seen.append(msgs[-1]["content"]) or "[]"
        try:
            b.suggest_memories([{"role": "user", "content": "I have a Fujifilm camera"}] + [
                {"role": r, "content": c} for _ in range(12) for r, c in (("assistant", "y " * 700), ("user", "ok, next"))])
        finally:
            b.chat_complete = real
        self.assertIn("Fujifilm", seen[0])

    def test_the_ai_can_reuse_what_it_already_read(self):
        write(self.vault, "notes/anvil.md", "# Anvil\nMy anvil weighs 40 kg.")
        b = load_brain(self.vault, BRAIN_CHAT_PC_URL=AI_URL + "/v1", BRAIN_CHAT_PC_CTX="32768")
        chat, asks = [], ["how heavy is my anvil?", "what's the weather?", "tell me a joke", "and a longer one?"]
        CHAT_LOG.clear()
        for ask in asks:
            chat.append({"role": "user", "content": ask})
            list(b.chat_stream(chat, "auto"))
            chat.append({"role": "assistant", "content": "Hello from the fake AI."})
        self.assertIn("40 kg", CHAT_LOG[0]["messages"][-1]["content"])             # notes come with the message ...
        self.assertNotIn("40 kg", CHAT_LOG[0]["messages"][0]["content"])           # ... not in the rules
        for old, new in zip(CHAT_LOG, CHAT_LOG[1:]):
            keep = len(old["messages"]) - 1
            self.assertEqual(new["messages"][:keep], old["messages"][:keep])       # same start: nothing to read again
        self.assertEqual(CHAT_LOG[1].get("tools"), CHAT_LOG[3].get("tools"))       # a tool that came along stays
        long = [{"role": "user" if i % 2 == 0 else "assistant", "content": f"m{i}"} for i in range(61)]
        firsts = set()
        for n in range(41, 60, 2):                                                 # past 40 messages: moves in steps
            CHAT_LOG.clear(); list(b.chat_stream(long[:n], "auto")); firsts.add(CHAT_LOG[0]["messages"][1]["content"])
        self.assertEqual(firsts, {"m0"})

    def test_tools_come_along_when_the_chat_is_about_them(self):
        b = self.brain
        c = b.load_conn(); c["live"] = True
        names = lambda ask, chat="": {t["function"]["name"] for t in b.tools_for(ask, False, False, chat)}
        real, b.load_conn = b.load_conn, lambda: c
        try:
            plain = names("tell me a joke")
            self.assertFalse(plain & set(b.TOPIC_TOOLS))
            self.assertLessEqual({"search_brain", "read_note", "remember", "add_task", "wikipedia"}, plain)
            for ask, tool in [("do I need an umbrella?", "get_weather"), ("20 USD to EUR", "exchange_rate"), ("bitcoin price", "crypto_price"),
                              ("who is Rem?", "anime_info"), ("when is golden hour?", "sun_times"), ("can I see Jupiter tonight?", "night_sky"),
                              ("what does ephemeral mean?", "define_word"), ("any tornado warnings?", "weather_alerts"),
                              ("what did we pick yesterday?", "search_chats")]:
                self.assertIn(tool, names(ask), ask)
            self.assertIn("get_weather", names("and tomorrow?", "what's the weather?"))
            every, few = (len(json.dumps(x)) for x in (b.openai_tools(), b.tools_for("tell me a joke", False, False)))
            self.assertLess(few, every * 0.65)
        finally:
            b.load_conn = real

    def test_notes_are_looked_up_for_the_newest_message(self):
        b = self.brain
        q = lambda *users: b.notes_query([{"role": "user", "content": u} for u in users])
        self.assertEqual(q("how do I water tomatoes?", "what graphics card do I have?"), "what graphics card do I have?")
        self.assertEqual(q("which NAS do I have?", "how much RAM does it have?"), "which NAS do I have? how much RAM does it have?")
        self.assertIn("tomatoes", q("how do I water tomatoes?", "yes"))
        self.assertIn("tomatoes", q("how do I water tomatoes?", "make it shorter", "and for winter?"))
        self.assertEqual(q("hi"), "hi"); self.assertEqual(b.notes_query([]), "")
        long = q("START question " + "paste " * 500 + " END question")
        self.assertTrue(long.startswith("START") and long.endswith("END question") and len(long) < 520)

    def test_an_answer_that_was_cut_off_can_be_continued(self):
        b = load_brain(self.vault, BRAIN_CHAT_PC_URL=AI_URL + "/v1")
        ask = [{"role": "user", "content": "write until it is full"}]
        self.assertIn({"type": "cut"}, list(b.chat_stream(ask, "auto")))
        self.assertNotIn({"type": "cut"}, list(b.chat_stream([{"role": "user", "content": "hi"}], "auto")))
        empty = list(b.chat_stream([{"role": "user", "content": "think until it is full"}], "auto"))
        self.assertIn({"type": "error", "message": b.CUT_EMPTY}, empty); self.assertNotIn({"type": "cut"}, empty)
        CHAT_LOG.clear()
        list(b.chat_stream(ask + [{"role": "assistant", "content": "Once upon a"}], "auto", cont=True))
        sent = CHAT_LOG[0]["messages"]
        self.assertEqual(sent[-2], {"role": "assistant", "content": "Once upon a"})
        self.assertIn(b.CONTINUE_ASK, sent[-1]["content"])

    def test_past_chats_can_be_searched_and_stay_private(self):
        write(self.vault, "notes/diary.md", "---\nprivate: local\n---\n# Diary\nhush")
        b = load_brain(self.vault, BRAIN_CHAT_PC_URL=AI_URL + "/v1", BRAIN_CHATS_DIR=str(self.vault / ".brain/chats"))
        turn = lambda q, a, via="PC · qwen", **k: [{"role": "user", "content": q}, {"role": "assistant", "content": a, "via": via, **k}]
        nas = b.store_chat(None, turn("Which NAS should I get?", "We settled on the UGREEN one."))["id"]
        b.store_chat(None, turn("NAS diary?", "zebra", sources=[{"path": "notes/diary.md", "title": "Diary"}]))
        b.store_chat(None, turn("NAS fans?", "Noctua ones are quiet.", via="☁️ Claude · Opus"))
        b.store_chat(None, turn("NAS noise?", "Rubber feet.", via="☁️ Claude · Opus") + turn("and?", "giraffe"))
        old = b.store_chat(None, turn("NAS disks?", "Two mirrored disks."))["id"]
        f = b._chat_file(old); c = json.loads(f.read_text()); c["updated"] -= 40 * 86400; f.write_text(json.dumps(c))
        mine = b.search_chats("what did we decide about the NAS?", b.LOCAL, limit=9)
        for x in ("UGREEN", "zebra", "Noctua", "Rubber", "mirrored"):
            self.assertIn(x, mine)
        self.assertNotIn("mirrored", b.search_chats("NAS", b.LOCAL, 14, limit=9))
        self.assertNotIn("UGREEN", b.search_chats("NAS", b.LOCAL, 0, nas, limit=9))
        cloud = b.search_chats("NAS", b.PUBLIC, limit=9)                           # Claude: only chats that were all with Claude
        self.assertIn("Noctua", cloud)
        for x in ("UGREEN", "zebra", "Rubber", "mirrored"):
            self.assertNotIn(x, cloud)
        write(self.vault, "notes/diary.md", "---\nprivate: true\n---\n# Diary\nhush")   # made private later: gone for every AI
        self.assertNotIn("zebra", b.search_chats("NAS", b.LOCAL, limit=9))
        self.assertIn("No other chat", b.search_chats("submarines", b.LOCAL))
        CHAT_LOG.clear()
        events = list(b.chat_stream([{"role": "user", "content": "what did we decide about the NAS last week?"}], "auto"))
        self.assertIn("search_chats", [e.get("name") for e in events if e["type"] == "tool"])
        self.assertIn("UGREEN", told(CHAT_LOG[0])); self.assertNotIn("mirrored", told(CHAT_LOG[0]))
        for ask, days in [("yesterday", 2), ("last week", 14), ("3 weeks ago", 28), ("ever", 0)]:
            self.assertEqual(b._days_back(ask), days)
        for ask in ["did you already suggest a fan?", "what did we say about disks", "look in my old chats", "you said yesterday to buy one"]:
            self.assertTrue(b.PAST_CHAT_RE.search(ask), ask)
        for ask in ["what's the weather?", "make step 3 shorter", "write an email to my boss", "how do I chat with friends"]:
            self.assertFalse(b.PAST_CHAT_RE.search(ask), ask)

    def test_skills_are_not_used_as_notes(self):
        write(self.vault, "skills/writer/SKILL.md", "---\nname: writer\ndescription: Write a short email or answer\n---\n# Writer\nwrite short email answer")
        write(self.vault, "notes/mail.md", "# Email\nMy email signature is short.")
        b = self.brain; b.reindex()
        _, sources = b.build_context([{"role": "user", "content": "write a short email"}], 10000)
        self.assertEqual([x["path"] for x in sources], ["notes/mail.md"])

    def test_pinned_notes_stay_in_view_and_stay_private(self):
        write(self.vault, "notes/plan.md", "# Plan\nThe walrus trip. " + "x " * 9000 + "END")
        write(self.vault, "notes/bank.md", "---\nprivate: local\n---\n# Bank\nzebra")
        write(self.vault, "notes/diary.md", "---\nprivate: true\n---\n# Diary\nflamingo")
        b = load_brain(self.vault, BRAIN_CHAT_PC_URL=AI_URL + "/v1")
        pins = ["notes/plan.md", "notes/bank.md", "notes/diary.md", "notes/gone.md"]
        CHAT_LOG.clear()
        events = list(b.chat_stream([{"role": "user", "content": "tell me a joke"}], "auto", pins=pins))
        rules = CHAT_LOG[0]["messages"][0]["content"]                             # in the rules, so it's only read once
        self.assertIn("walrus", rules); self.assertIn("END", rules); self.assertIn("zebra", rules)
        self.assertNotIn("flamingo", told(CHAT_LOG[0]))
        self.assertIn({"type": "pins_hidden", "titles": ["Diary"]}, events)
        text, sources, unseen = b.pinned_notes(pins, 5000, b.PUBLIC)
        self.assertNotIn("zebra", text); self.assertEqual(unseen, ["Bank", "Diary"])
        self.assertEqual([x["path"] for x in sources], ["notes/plan.md"]); self.assertLess(len(text), 5400)
        self.assertEqual(b.pinned_notes(None, 5000, 0), ("", [], [])); self.assertEqual(b.pinned_notes("x", 5000, 0)[0], "")
        r = b.store_chat(None, [{"role": "user", "content": "hi"}], pins=pins[:1])
        b.store_chat(r["id"], [{"role": "user", "content": "hi"}])                 # an older app that doesn't send pins
        self.assertEqual(b.load_chat(r["id"])["pins"], pins[:1])

    def test_auto_uses_my_own_ai_from_connections_first(self):
        b = load_brain(self.vault, BRAIN_CHAT_PC_URL=AI_URL + "/v1")
        add = lambda **k: b.web_api("POST", "connections/api", {}, {"name": "Qwen", "base": AI_URL + "/v1", **k})
        add(own=False)
        self.assertEqual(b.pick_backend("auto")[0]["name"], "pc")                 # someone else's server: never by itself
        add(own=True)
        self.assertEqual(b.pick_backend("auto")[0]["name"], "conn-qwen")
        self.assertEqual(b.pick_backend("pc")[0]["name"], "pc")
        events = list(b.chat_stream([{"role": "user", "content": "hi"}], "auto"))
        self.assertEqual(events[0]["label"], "Qwen"); self.assertNotIn("cloud", events[0])
        add(auto=False)
        self.assertEqual(b.pick_backend("auto")[0]["name"], "pc")
        add(auto=True, base="http://127.0.0.1:9/v1")                               # switched off: the next one
        self.assertEqual(b.pick_backend("auto")[0]["name"], "pc")

    def test_speed_and_saving_one_answer(self):
        b = load_brain(self.vault, BRAIN_CHAT_PC_URL=AI_URL + "/v1")
        speed = [e for e in b.chat_stream([{"role": "user", "content": "hi"}], "auto") if e["type"] == "speed"]
        self.assertEqual(len(speed), 1); self.assertEqual(speed[0]["tps"], 0)      # five words: too short to tell
        used = [{"path": "notes/gpu.md", "title": "GPU"}]
        r = b.web_api("POST", "chat/save-answer", {}, {"question": "What GPU do I have?", "answer": "<think>hm</think>A 4070.", "sources": used, "via": "PC · qwen"})
        text = (self.vault / r["path"]).read_text()
        self.assertTrue(r["local"]); self.assertIn("# What GPU do I have", text); self.assertIn("A 4070.", text)
        self.assertIn("[[notes/gpu|GPU]]", text); self.assertIn("> What GPU do I have?", text); self.assertNotIn("hm", text.split("# What")[1])
        r = b.web_api("POST", "chat/save-answer", {}, {"question": "q", "answer": "## Fan **guide**\nUse Noctua.", "via": "☁️ Claude · Opus"})
        self.assertFalse(r["local"]); self.assertIn("# Fan guide\n\nUse Noctua.", (self.vault / r["path"]).read_text())
        with self.assertRaises(b.ApiError):
            b.web_api("POST", "chat/save-answer", {}, {"question": "q", "answer": " "})

    def test_chat_list_search_and_locked_folder(self):
        b = self.brain
        b.store_chat(None, [{"role": "user", "content": "NAS?"}, {"role": "assistant", "content": "Get the UGREEN with two disks"}])
        b.store_chat(None, [{"role": "user", "content": "Tomatoes?"}])
        self.assertEqual([c["title"] for c in b.list_chats("ugreen disks")], ["NAS?"])
        self.assertIn("UGREEN", b.list_chats("ugreen")[0]["preview"])
        self.assertEqual(len(b.list_chats()), 2); self.assertEqual(b.list_chats("ugreen tomatoes"), [])
        write(self.vault, "notes/a.md", "# A")
        self.assertTrue(b.notes_there())
        real, empty = b.VAULT, Path(tempfile.mkdtemp())
        try:
            b.VAULT = empty; self.assertFalse(b.notes_there())                    # locked while running
            b.VAULT = real; self.assertTrue(b.notes_there())
        finally:
            b.VAULT = real; empty.rmdir()

    def test_context_size_comes_from_llama_server(self):
        b = self.brain
        real = b.http_json

        def fake(url, *a, **k):
            if url.endswith("/api/ps"):
                raise OSError("404")
            return {"default_generation_settings": {"n_ctx": 32768}} if url.endswith("/props") else real(url, *a, **k)
        b.http_json = fake
        try:
            self.assertEqual(b.backend_ctx({"name": "api_qwen", "url": "http://llama.example/v1", "model": "qwen4", "key": ""}), 32768)
        finally:
            b.http_json = real

    def test_context_size_comes_from_ollama(self):
        b = self.brain
        real = b.http_json
        b.http_json = lambda url, *a, **k: ({"models": [{"name": "qwen3:14b", "context_length": 16384}]}
                                             if url.endswith("/api/ps") else real(url, *a, **k))
        try:
            pc = dict(b.chat_backends()[0], model="qwen3:14b")
            self.assertEqual(b.backend_ctx(pc), 16384)
            other = dict(pc, url="http://127.0.0.1:9/v1", model="x")           # can't ask: the safe default
            self.assertEqual(b.backend_ctx(other), 8192)
            os.environ["BRAIN_CHAT_PC_CTX"] = "32768"                            # set by hand: wins
            self.assertEqual(b.backend_ctx(pc), 32768)
        finally:
            b.http_json = real
            os.environ.pop("BRAIN_CHAT_PC_CTX", None)


class TestSaveWatchVideoBackup(VaultTest):
    def wait_for(self, cond, secs=5):
        end = time.time() + secs
        while time.time() < end:
            if cond():
                return True
            time.sleep(0.05)
        return False

    def test_inert_outside_text(self):
        b = self.brain
        out = b.inert("- [ ] buy\nQ :: A\nsee [[Note]] #tag\n---\n## Heading")
        self.assertFalse(b.CARD_LINE_RE.match(out.splitlines()[1]))
        self.assertIn("\\[ ] buy", out)
        self.assertIn("\\#tag", out)
        self.assertIn("## Heading", out)
        self.assertNotIn("[[Note]]", out)

    def test_saved_copy_of_a_page(self):
        b = load_brain(self.vault, BRAIN_CHAT_PC_URL=AI_URL + "/v1")
        b.PAGE_PRIVATE_OK = True
        p = b.save_share(url=AI_URL + "/page")
        self.assertTrue(self.wait_for(lambda: "## Saved copy" in p.read_text()))
        t = p.read_text()
        self.assertIn("Long text.", t.split("## Saved copy")[1])
        self.assertIn("## Summary", t)
        q = b.save_share(url=AI_URL + "/page", keep=False)
        self.assertTrue(self.wait_for(lambda: "## Summary" in q.read_text()))
        self.assertNotIn("## Saved copy", q.read_text())
        b.PAGE_PRIVATE_OK = False                       # never a copy of a home-network page
        r = b.save_share(url=AI_URL + "/page")
        self.assertTrue(self.wait_for(lambda: "## Summary" in r.read_text()))
        self.assertNotIn("Long text.", r.read_text())

    def test_find_price(self):
        b = self.brain
        self.assertEqual(b.find_price("Was £1,299.99 now"), 1299.99)
        self.assertEqual(b.find_price("Preis: 19,99 €"), 19.99)
        self.assertEqual(b.find_price("Only $45 today"), 45)
        self.assertEqual(b.find_price("Bag £5. Lens price: £189.00", near="Lens price"), 189)
        self.assertIsNone(b.find_price("no prices", near="Lens"))

    def test_watch_a_price_text_and_changes(self):
        b = load_brain(self.vault)
        b.PAGE_PRIVATE_OK = True
        SHOP["html"] = "<html><title>50mm lens</title><body><p>Delivery £4.99</p><p>Our price: £219.00</p><p>Out of stock</p></body></html>"
        w = b.add_watch(AI_URL + "/shop", "price", below="200", near="Our price")
        self.assertEqual((w["message"], w["last_value"], w["title"]), ("", "price now 219", "50mm lens"))
        t = b.add_watch(AI_URL + "/shop", "text", phrase="In stock", hours=6)
        c = b.add_watch(AI_URL + "/shop", "change")
        tasks = self.vault / b.TASKS_FILE
        self.assertFalse(tasks.exists() and "👁" in tasks.read_text())   # first looks never alert
        SHOP["html"] = SHOP["html"].replace("£219.00", "£189.00").replace("Out of stock", "In stock now, order today")
        self.assertIn("Price is 189", b.check_watch(w["id"])["message"])
        self.assertIn("In stock", b.check_watch(t["id"])["message"])
        self.assertIn("In stock now", b.check_watch(c["id"])["message"])
        lines = [ln for ln in tasks.read_text().splitlines() if "👁" in ln]
        self.assertEqual(len(lines), 3)
        self.assertIn(f"📅 {b.now().date().isoformat()}", lines[0])         # due today: on the Today page
        for x in (w, t, c):                                                 # nothing new: no more alerts
            self.assertEqual(b.check_watch(x["id"])["message"], "")
        self.assertEqual(len([ln for ln in tasks.read_text().splitlines() if "👁" in ln]), 3)
        self.assertEqual(len(b.web_api("GET", "watches", {}, {})["watches"]), 3)
        self.assertNotIn("state", json.dumps(b.web_api("GET", "watches", {}, {})))
        b.web_api("DELETE", "watches", {"id": [w["id"]]}, {})
        self.assertEqual(len(b.load_watches()), 2)
        for bad in ({"url": "ftp://x", "kind": "change"}, {"url": AI_URL + "/shop", "kind": "price", "below": "cheap"},
                    {"url": AI_URL + "/shop", "kind": "text"}):
            with self.assertRaises(b.ApiError):
                b.web_api("POST", "watches", {}, bad)
        b.PAGE_PRIVATE_OK = False
        self.assertIn("private network", b.check_watch(t["id"])["last_error"])   # home network: never opened
        with self.assertRaisesRegex(b.ApiError, "private network"):
            b.web_api("POST", "watches", {}, {"url": "http://192.168.0.1/", "kind": "change"})
        self.assertEqual(len(b.load_watches()), 2)
        data = json.loads((self.vault / ".brain/watches.json").read_text())
        for x in data:
            x["last_check"] = 0
        (self.vault / ".brain/watches.json").write_text(json.dumps(data))
        b.watch_scan()
        self.assertTrue(all(x["last_check"] > 0 for x in b.load_watches()))

    CHECK = {"title": "Just a moment...", "status": 403,
             "text": "shop.example.org\nVerify you are human by completing the action below.\n"
                     "shop.example.org needs to review the security of your connection before proceeding.\nRay ID: 8f0c2d1e5a7b9c33"}

    def test_a_robot_check_is_not_the_page(self):
        b = load_brain(self.vault, BRAIN_SEARCH_URL=AI_URL, BRAIN_BROWSER_URL=AI_URL)
        b.PAGE_PRIVATE_OK = True
        self.addCleanup(BROWSER_PAGES.clear)
        url = "https://shop.example.org/lens"
        real = {"title": "50mm lens", "status": 200, "text": "Our price: £219.00\nOut of stock at the moment"}
        BROWSER_PAGES[url] = real
        c = b.add_watch(url, "change")
        w = b.add_watch(url, "price", below="200")
        self.assertEqual(w["last_value"], "price now 219")
        BROWSER_PAGES[url] = self.CHECK
        for x in (c, w):
            r = b.check_watch(x["id"])
            self.assertEqual(r["message"], "")                      # not "the page changed"
            self.assertIn("blocks automatic visits", r["last_error"])
        b.check_watch(c["id"])
        self.assertIn("blocks automatic visits", b.check_watch(c["id"])["message"])   # says so once, the 3rd time
        self.assertEqual(b.check_watch(c["id"])["message"], "")
        BROWSER_PAGES[url] = {**real, "status": 403}                # let through after the check: the first answer was a 403
        r = b.check_watch(c["id"])
        self.assertEqual((r["message"], r["last_error"]), ("", ""))   # the page itself never changed
        BROWSER_PAGES[url] = self.CHECK
        self.assertIn("blocks automatic visits", b.read_page(url))

    def test_a_watch_that_remembered_a_robot_check_starts_again(self):
        b = load_brain(self.vault, BRAIN_SEARCH_URL=AI_URL, BRAIN_BROWSER_URL=AI_URL)
        b.PAGE_PRIVATE_OK = True
        self.addCleanup(BROWSER_PAGES.clear)
        url = "https://shop.example.org/lens"
        spotted, b.robot_check = b.robot_check, lambda *a: False     # how it was before 0.41.1
        BROWSER_PAGES[url] = self.CHECK
        c = b.add_watch(url, "change")
        b.robot_check = spotted
        BROWSER_PAGES[url] = {**self.CHECK, "text": self.CHECK["text"].replace("8f0c", "91aa")}   # a new Ray ID each time
        b.check_watch(c["id"])
        BROWSER_PAGES[url] = {"title": "50mm lens", "status": 200, "text": "Our price: £219.00\nshop.example.org"}
        self.assertEqual(b.check_watch(c["id"])["message"], "")

    def test_robot_checks_are_told_apart_from_real_pages(self):
        b = self.brain
        for title, text in (("Just a moment...", ""), ("Attention Required! | Cloudflare", "Sorry, you have been blocked"),
                            ("shop.example.org", "Checking your browser before accessing shop.example.org."),
                            ("shop.example.org", "Enable JavaScript and cookies to continue")):
            self.assertTrue(b.robot_check(title, text), title)
        for title, text in (("Just a moment: a poem", "A poem about waiting. " * 5), ("50mm lens", "In stock"), ("", ""),
                            ("How Cloudflare works", "The page says “Verify you are human”. " + "Then it checks your browser. " * 80)):
            self.assertFalse(b.robot_check(title, text), title)

    def test_missing_pages_and_plain_reader_robot_checks(self):
        b = load_brain(self.vault, BRAIN_SEARCH_URL=AI_URL, BRAIN_BROWSER_URL=AI_URL)
        b.PAGE_PRIVATE_OK = True
        self.addCleanup(BROWSER_PAGES.clear)
        BROWSER_PAGES["https://shop.example.org/gone"] = {"title": "Oops", "status": 404, "text": "We can't find that page"}
        self.assertIn("error 404", b.page_content("https://shop.example.org/gone")["error"])
        plain = load_brain(self.vault)                               # no NAS browser
        plain.PAGE_PRIVATE_OK = True
        self.assertTrue(plain.page_content(AI_URL + "/robot-check").get("blocked"))
        SHOP["html"] = "<html><title>Just a moment...</title><body>Enable JavaScript and cookies to continue</body></html>"
        self.assertTrue(plain.page_content(AI_URL + "/shop").get("blocked"))
        self.assertEqual(plain.fetch_page(AI_URL + "/shop"), {})      # nor the title of a saved link

    def test_a_robot_check_is_not_kept_as_a_saved_copy(self):
        b = load_brain(self.vault, BRAIN_SEARCH_URL=AI_URL, BRAIN_BROWSER_URL=AI_URL)
        b.PAGE_PRIVATE_OK = True
        self.addCleanup(BROWSER_PAGES.clear)
        BROWSER_PAGES["https://shop.example.org/lens"] = self.CHECK
        copy, full = b.saved_copy("https://shop.example.org/lens")
        self.assertEqual(copy, "")
        self.assertNotIn("text", full)

    def test_chat_tools_for_pages(self):
        b = load_brain(self.vault, BRAIN_SEARCH_URL=AI_URL)
        names = [t["name"] for t in b.chat_tools(True)]
        self.assertTrue({"save_page", "watch_page"} <= set(names))
        self.assertNotIn("save_page", [t["name"] for t in b.chat_tools(False)])
        self.assertNotIn("video_to_note", names)                            # no TranscriptDock yet
        b.PAGE_PRIVATE_OK = True
        SHOP["html"] = "<html><body>Price £50</body></html>"
        out = b.run_chat_tool("watch_page", {"url": AI_URL + "/shop", "kind": "price", "below": 40}, b.CHAT_LEVEL, True)
        self.assertIn("Watching", out)
        self.assertIn("price now 50", out)
        out = b.run_chat_tool("save_page", {"url": AI_URL + "/page"}, b.CHAT_LEVEL, True)
        self.assertIn("Saved to sources/pages/", out)
        p = self.vault / re.search(r"(sources/pages/\S+\.md)", out).group(1)
        self.assertTrue(self.wait_for(lambda: "## Saved copy" in p.read_text()))

    def test_video_to_note(self):
        b = load_brain(self.vault, BRAIN_CHAT_PC_URL=AI_URL + "/v1")
        b.web_api("POST", "connections/api", {}, {"name": "TranscriptDock", "base": AI_URL + "/transcriptdock",
                                                   "key": "td_live_x", "prefix": "Bearer", "post": "/v1/jobs"})
        self.assertIn("video_to_note", [t["name"] for t in b.chat_tools()])
        self.assertTrue(b.web_api("GET", "info", {}, {})["video_notes"])
        LIVE_LOG.clear()
        out = b.run_chat_tool("video_to_note", {"url": "https://youtu.be/abc"}, b.CHAT_LEVEL, False)
        p = self.vault / re.search(r"(sources/transcripts/\S+\.md)", out).group(1)
        self.assertTrue(self.wait_for(lambda: "## Transcript" in p.read_text()))
        t = p.read_text()
        self.assertEqual(LIVE_LOG[0]["body"], {"source": {"url": "https://youtu.be/abc"}, "mode": "captions_only"})
        self.assertTrue(LIVE_LOG[0]["idem"])
        self.assertIn("# 🎬 Blink an LED", t)
        self.assertIn("Resistor for an LED? :: 220 ohm", t)               # a real flashcard
        self.assertIn("- Use a 220 ohm resistor", t)
        self.assertIn("video", t.split("tags:")[1].splitlines()[0])
        transcript = t.split("## Transcript")[1]
        self.assertIn("pin 13", transcript)
        self.assertFalse(any(ln.lstrip().startswith("- [ ]") for ln in transcript.splitlines()))
        self.assertNotIn(" #notatag", transcript)
        self.assertIn("isn't a YouTube", b.run_chat_tool("video_to_note", {"url": "https://example.org"}, b.CHAT_LEVEL, False))

    def test_video_request_in_chat_is_handled_by_the_brain(self):
        b = load_brain(self.vault, BRAIN_CHAT_PC_URL=AI_URL + "/v1")
        self.assertIsNone(b.video_request("transcript https://youtu.be/abc"))          # no TranscriptDock yet
        b.web_api("POST", "connections/api", {}, {"name": "TranscriptDock", "base": AI_URL + "/transcriptdock",
                                                   "key": "td_live_x", "prefix": "Bearer", "post": "/v1/jobs"})
        write(self.vault, "notes/Canon 50D Film Recipes.md", "# Canon 50D Film Recipes\n\nSettings.\n")
        ask = ("https://www.youtube.com/watch?v=abc transcript this video using transcriptdock highlight important "
               "key points and summarize fluently and link it to Canon 50D Film Recipes")
        self.assertEqual(b.video_request(ask), {"url": "https://www.youtube.com/watch?v=abc", "link_to": "Canon 50D Film Recipes"})
        self.assertIsNone(b.video_request("what is https://youtu.be/abc about"))      # no notes asked for
        self.assertIsNone(b.video_request("transcript of my meeting"))                 # no video link
        # the generic API tool no longer offers TranscriptDock (small models polled it and gave up)
        call = next(t for t in b.live_tools() if t["name"] == "call_api") if any(t["name"] == "call_api" for t in b.live_tools()) else None
        self.assertTrue(call is None or "transcriptdock" not in call["description"].lower())
        self.assertIn("video_to_note", b.run_live_tool("call_api", {"name": "transcriptdock", "path": "/v1/jobs"}))
        LIVE_LOG.clear()
        events = list(b.chat_stream([{"role": "user", "content": ask}], "pc"))
        tools = [e for e in events if e["type"] == "tool"]
        self.assertEqual(tools[0]["name"], "video_to_note")
        p = next(self.vault.glob("sources/transcripts/*.md"))
        self.assertTrue(self.wait_for(lambda: "See also: [[notes/Canon 50D Film Recipes|Canon 50D Film Recipes]]" in p.read_text()))
        self.assertIn("## Transcript", p.read_text())
        self.assertNotIn("tools", CHAT_LOG[-1])                                          # the model only confirms

    def test_arduino_project_template(self):
        b = self.brain
        r = b.web_api("POST", "new", {}, {"template": "arduino", "title": "Parking sensor", "text": "Beep when close."})
        self.assertTrue(r["path"].startswith("projects/arduino/"))
        t = (self.vault / r["path"]).read_text()
        for part in ("# Parking sensor", "Beep when close.", "## Wiring", "```cpp", "[[My Arduino kit]]", "arduino, project"):
            self.assertIn(part, t)
        self.assertFalse(any(b.CARD_LINE_RE.match(ln) for ln in t.splitlines()))   # no fake flashcards
        b.setup_obsidian()
        self.assertIn("```cpp", (self.vault / "templates/Arduino project.md").read_text())

    def test_offsite_backup_is_locked(self):
        bk, off = Path(tempfile.mkdtemp()), Path(tempfile.mkdtemp())
        try:
            b = load_brain(self.vault, BRAIN_BACKUP_DIR=str(bk), BRAIN_OFFSITE_DIR=str(off), BRAIN_BACKUP_PASSWORD="pw-123")
            b.ENC_CHUNK = 1000                                            # several pieces, to test them
            write(self.vault, "notes/secret.md", "# Secret\n" + "zebra " * 2000)
            r = b.web_api("POST", "backup", {}, {})
            self.assertNotIn("message", r)
            enc = next(off.glob("brain-*.tar.gz.enc"))
            self.assertNotIn(b"zebra", enc.read_bytes())
            self.assertFalse(list(off.glob("*.connections.json.enc")))      # nothing saved in Connections yet
            b.CONN_FILE.write_text('{"apis": [{"key": "sk-giraffe"}]}')
            b.offsite_backup(Path(r["path"]))
            keys = next(off.glob("brain-*.connections.json.enc"))
            self.assertNotIn(b"giraffe", keys.read_bytes())
            b.decrypt_file(keys, off / "k.json", "pw-123")
            self.assertIn("sk-giraffe", (off / "k.json").read_text())
            self.assertTrue(enc.exists())
            out = Path(tempfile.mkdtemp()) / "x.tar.gz"
            b.decrypt_file(enc, out, "pw-123")
            self.assertEqual(out.read_bytes(), Path(r["path"]).read_bytes())
            with self.assertRaisesRegex(RuntimeError, "wrong password"):
                b.decrypt_file(enc, out, "nope")
            bad = bytearray(enc.read_bytes()); bad[-5] ^= 1
            enc.write_bytes(bytes(bad))
            with self.assertRaisesRegex(RuntimeError, "damaged"):
                b.decrypt_file(enc, out, "pw-123")
            cut = enc.read_bytes()[:-1100]
            enc.write_bytes(cut)
            with self.assertRaises(RuntimeError):
                b.decrypt_file(enc, out, "pw-123")
            self.assertTrue(any(c["name"] == "Off-site backup" and c["status"] == "ok" for c in b.doctor()))
            nopw = load_brain(self.vault, BRAIN_BACKUP_DIR=str(bk), BRAIN_OFFSITE_DIR=str(off))
            self.assertIn("off-site copy failed", nopw.web_api("POST", "backup", {}, {})["message"])
            self.assertTrue(any(c["name"] == "Off-site backup" and c["status"] == "warn" for c in nopw.doctor()))
        finally:
            shutil.rmtree(bk, ignore_errors=True); shutil.rmtree(off, ignore_errors=True)


# ------------------------------------------------------------------ read aloud, reranker, other embedding models


class TestReadAloud(VaultTest):
    env = {"BRAIN_TTS_URL": AI_URL + "/v1", "BRAIN_TTS_VOICE": "af_bella"}

    def test_speech_text_drops_markdown(self):
        b = self.brain
        t = b.speech_text("## Plan\n- **Buy** [[notes/garden|tomatoes]] and [seeds](https://x.org)\n```py\nprint(1)\n```\nSee https://a.b/c now")
        self.assertEqual(t, "Plan\nBuy tomatoes and seeds\n \nSee now")

    def test_speak_sends_the_voice_and_returns_audio(self):
        SPEAK_LOG.clear()
        audio = self.brain.speak("**Hello** there")
        self.assertEqual(audio, b"ID3fake-mp3")
        self.assertEqual(SPEAK_LOG[-1]["voice"], "af_bella")
        self.assertEqual(SPEAK_LOG[-1]["input"], "Hello there")
        self.assertEqual(SPEAK_LOG[-1]["response_format"], "mp3")
        self.assertTrue(self.brain.web_api("GET", "info", {}, {})["speak"])

    def test_speak_errors(self):
        b = self.brain
        with self.assertRaises(b.ApiError):
            b.speak("```\nonly code\n```")
        b.TTS_URL = "http://127.0.0.1:9"   # nothing listens there
        with self.assertRaises(b.ApiError) as cm:
            b.speak("hi")
        self.assertEqual(cm.exception.code, 503)
        b.TTS_URL = ""
        with self.assertRaises(b.ApiError) as cm:
            b.speak("hi")
        self.assertEqual(cm.exception.code, 400)


class FakeCloud(BaseHTTPRequestHandler):
    """An AI company: lists models for anyone (like OpenRouter), but only answers with the right key, and is picky."""
    log: list = []
    replies: list = []     # (code, body) to send for the next chats; streams when the body is a list

    def _send(self, code, data, kind="application/json"):
        self.send_response(code)
        self.send_header("Content-Type", kind)
        self.send_header("Content-Length", str(len(data)))
        self.end_headers()
        self.wfile.write(data)

    def do_GET(self):
        FakeCloud.log.append({"get": self.path})
        self._send(200, json.dumps({"data": [{"id": "models/smart-1", "context_length": 9000}, {"id": "fast-1"},
                                             {"id": "text-embedding-3"}, {"id": "gemini-live-x"}, {"id": "olive-chat"}]}).encode())

    def do_POST(self):
        body = json.loads(self.rfile.read(int(self.headers["Content-Length"])))
        FakeCloud.log.append({"body": body, "auth": self.headers.get("Authorization")})
        if self.headers.get("Authorization") != "Bearer good-key":
            return self._send(401, json.dumps({"error": {"message": "Bad key: " + self.headers.get("Authorization", "")[7:]}}).encode())
        code, out = FakeCloud.replies.pop(0) if FakeCloud.replies else (200, None)
        if code != 200:
            return self._send(code, json.dumps(out).encode())
        if not body.get("stream"):
            return self._send(200, json.dumps({"choices": [{"message": {"content": "OK"}}]}).encode())
        evs = out or [{"choices": [{"delta": {"content": "Hello there."}, "finish_reason": "stop"}]}]
        self._send(200, "".join(f"data: {json.dumps(e)}\n\n" for e in evs + []).encode() + b"data: [DONE]\n\n", "text/event-stream")

    def log_message(self, *a):
        pass


CLOUD_SERVER, CLOUD_URL = start_server(FakeCloud)


class TestAiWithAKey(VaultTest):
    def setUp(self):
        super().setUp()
        self.b = b = load_brain(self.vault)
        for p in b.AI_PROVIDERS.values():     # never the real companies
            p["base"] = "http://unused.invalid/v1"
        FakeCloud.log.clear()
        FakeCloud.replies.clear()

    def use(self, provider, key="good-key", models=("smart-1",)):
        self.b.AI_PROVIDERS[provider]["base"] = CLOUD_URL + "/v1"
        return self.b.web_api("POST", "connections/ai", {}, {"provider": provider, "key": key, "models": list(models)})

    def ask_with(self, *replies):
        self.use("nvidia")
        FakeCloud.log.clear()
        FakeCloud.replies[:] = [(200, x) for x in replies]
        events = list(self.b.chat_stream([{"role": "user", "content": "what do my notes say about the garden?"}], "conn:nvidia:smart-1"))
        return events, "".join(e["text"] for e in events if e["type"] == "text"), [e["message"] for e in events if e["type"] == "error"]

    def sent(self):
        return [x["body"] for x in FakeCloud.log if "body" in x and x["body"].get("stream")]

    LOOK = staticmethod(lambda n: [{"choices": [{"delta": {"tool_calls": [{"index": 0, "id": f"c{n}", "function": {
        "name": "search_brain", "arguments": json.dumps({"query": f"garden {n}"})}}]}, "finish_reason": "tool_calls"}]}])
    SAY = [{"choices": [{"delta": {"content": "Roses."}, "finish_reason": "stop"}]}]

    def test_a_cloud_ai_can_look_things_up_as_often_as_it_likes(self):
        events, text, errors = self.ask_with(*[self.LOOK(i) for i in range(30)], self.SAY)
        self.assertEqual((text, errors), ("Roses.", []))
        self.assertEqual(len([e for e in events if e["type"] == "tool"]), 30)
        self.assertNotIn("tool_choice", self.sent()[-1])
        # the very same lookup again and again: it has to answer now
        events, text, errors = self.ask_with(*[self.LOOK(1)] * self.b.SAME_LOOKS, self.SAY)
        self.assertEqual((text, errors), ("Roses.", []))
        self.assertEqual(self.sent()[-1]["tool_choice"], "none")
        self.assertIn(self.b.ANSWER_NOW, self.sent()[-1]["messages"][-1]["content"])
        events, text, errors = self.ask_with(*[self.LOOK(1)] * 9)          # never answers: says so, and stops
        self.assertEqual((text, errors), ("", [self.b.NO_ANSWER]))

    def test_your_own_ai_answers_after_its_last_lookup(self):
        self.b.AI_PROVIDERS["nvidia"]["base"] = "http://elsewhere.invalid/v1"
        self.b.web_api("POST", "connections/api", {}, {"name": "box", "base": CLOUD_URL + "/v1", "key": "good-key"})
        FakeCloud.replies[:] = [(200, self.LOOK(i)) for i in range(self.b.LOOKS - 1)] + [(200, self.SAY)]
        ev = list(self.b.chat_stream([{"role": "user", "content": "what do my notes say about the garden?"}], "conn:box:smart-1"))
        self.assertEqual("".join(e["text"] for e in ev if e["type"] == "text"), "Roses.")
        self.assertEqual(self.sent()[-1]["tool_choice"], "none")

    def test_a_busy_or_full_cloud_ai_is_asked_again(self):
        self.b.BUSY_WAITS = (0, 0)
        self.use("nvidia")
        said = lambda ev: ("".join(e["text"] for e in ev if e["type"] == "text"), [e["message"] for e in ev if e["type"] == "error"])
        ask = lambda text, *replies: (FakeCloud.log.clear(), FakeCloud.replies.__setitem__(slice(None), list(replies)),
                                      said(list(self.b.chat_stream([{"role": "user", "content": text}], "conn:nvidia:smart-1"))))[2]
        busy, full = (429, {"error": {"message": "Too many requests"}}), (400, {"error": {"message": "maximum context length is 9000 tokens"}})
        self.assertEqual(ask("hello garden", busy, busy), ("Hello there.", []))
        self.assertIn("limit", ask("hello garden", busy, busy, busy)[1][0])
        self.assertIn("limit", ask("hello garden", (429, {"error": {"message": "Daily quota used up"}}))[1][0])
        self.assertEqual(ask("garden " * 2000, full, full), ("Hello there.", []))
        a, b, c = (len(json.dumps(x["messages"])) for x in self.sent())
        self.assertTrue(a > b > c)
        self.assertEqual(len({x["messages"][0]["content"] for x in self.sent()}), 1)      # the rules stay whole

    def test_a_cloud_ai_gets_the_whole_chat_but_never_private_notes(self):
        write(self.vault, "notes/garden.md", "---\nprivate: true\n---\n# Garden\nsecret garden flamingo")
        write(self.vault, "notes/garden2.md", "---\nprivate: local\n---\n# Garden two\nlocal garden walrus")
        self.use("nvidia", models=("fast-1",))
        FakeCloud.log.clear()
        FakeCloud.replies[:] = [(200, self.LOOK(1)), (200, self.SAY)]
        long = [{"role": r, "content": f"{r} {i} " + "x" * 2000} for i in range(40) for r in ("user", "assistant")]
        list(self.b.chat_stream(long + [{"role": "user", "content": "what do my notes say about the garden?"}], "conn:nvidia:fast-1"))
        told = json.dumps(self.sent()[-1])
        self.assertIn("user 0 xxx", told)
        self.assertNotIn("flamingo", told)
        self.assertNotIn("walrus", told)

    def test_an_answer_that_goes_missing_is_asked_for_once_or_explained(self):
        think = [{"choices": [{"delta": {"reasoning_content": "hmm"}, "finish_reason": "stop"}]}]
        say = [{"choices": [{"delta": {"content": "Roses."}, "finish_reason": "stop"}]}]
        self.assertEqual(self.ask_with(think, say)[1:], ("Roses.", []))
        self.assertEqual(len(self.sent()), 2)
        self.assertEqual(self.ask_with(think, think)[1:], ("", [self.b.NO_ANSWER]))
        errors = self.ask_with([{"error": {"message": "Overloaded", "code": 503}}])[2]
        self.assertEqual(len(errors), 1)
        self.assertIn("Overloaded", errors[0])

    def chats(self):
        return [x["body"] for x in FakeCloud.log if "body" in x]

    def ask(self, text="what graphics card do I have?", provider="nvidia", model="smart-1"):
        return list(self.b.chat_stream([{"role": "user", "content": text}], f"conn:{provider}:{model}"))

    def test_add_an_ai_with_a_key(self):
        b = self.b
        b.AI_PROVIDERS["nvidia"]["base"] = CLOUD_URL + "/v1"
        r = b.web_api("POST", "connections/ai/models", {}, {"provider": "nvidia", "key": " good-key "})
        self.assertEqual(r["models"], ["smart-1", "fast-1", "olive-chat"])        # only chat models, without models/
        self.assertEqual(b.load_conn()["apis"], [])                               # nothing saved yet
        r = self.use("nvidia", models=["fast-1", "smart-1"])
        self.assertTrue(r["ok"])
        self.assertNotIn("good-key", json.dumps(r) + json.dumps(b.chat_status()))
        st = b.chat_status()["conns"][0]
        self.assertEqual((st["models"], st["cloud"], st["own"], st["auto"]), (["fast-1", "smart-1"], "nvidia", False, False))
        self.assertEqual(b.pick_backend("auto"), (None, "no AI is set up"))
        r = b.web_api("POST", "connections/ai", {}, {"id": "nvidia", "models": ["smart-1"]})      # an edit keeps the key
        self.assertTrue(r["ok"])
        self.assertEqual([(a["models"], a["key"]) for a in b.load_conn()["apis"]], [(["smart-1"], "good-key")])
        for bad in ({"provider": "nope", "key": "k"}, {"provider": "nvidia"}, {"provider": "nvidia", "key": "a b"}, {"provider": "nvidia", "key": "k", "models": []}):
            with self.assertRaises(b.ApiError):
                b.web_api("POST", "connections/ai", {}, bad)

    def test_a_wrong_key_is_noticed_even_when_the_models_are_public(self):
        r = self.use("nvidia", key="bad-secret")
        self.assertFalse(r["ok"])
        self.assertIn("the key is wrong", r["result"])
        self.assertNotIn("bad-secret", r["result"])
        self.assertFalse(self.b.web_api("POST", "connections/test", {}, {"id": "nvidia"})["ok"])
        out = self.ask()
        self.assertIn("the key is wrong", out[-1]["message"])

    def test_it_only_sees_normal_notes_and_is_never_my_own_computer(self):
        b = self.b
        write(self.vault, "notes/gpu.md", "# GPU\nMy graphics card is an RTX 4070 Super.")
        write(self.vault, "notes/bank.md", "---\nprivate: local\n---\n# Bank\ngraphics card budget zebra")
        self.use("nvidia")
        b.web_api("POST", "connections/api", {}, {"id": "nvidia", "name": "Nvidia", "base": CLOUD_URL + "/v1", "own": True, "auto": True})
        self.assertEqual((b.ai_connections()[0]["own"], b.ai_connections()[0]["auto"]), (False, False))
        self.assertEqual(b.load_conn()["apis"][0]["models"], ["smart-1"])
        out = self.ask()
        self.assertEqual("".join(e.get("text", "") for e in out if e["type"] == "text"), "Hello there.")
        sent = json.dumps(self.chats())
        self.assertIn("4070", sent)
        self.assertNotIn("zebra", sent)
        self.assertNotIn("temperature", sent)
        self.assertNotIn("good-key", sent)
        self.assertIn("No connection", b.call_api("nvidia", "/files"))             # not a tool the AI can call

    def test_what_each_company_needs(self):
        b = self.b
        self.use("deepseek")
        self.ask(provider="deepseek")
        self.assertEqual(self.chats()[-1]["thinking"], {"type": "disabled"})
        b.AI_PROVIDERS["deepseek"]["base"] = "http://unused.invalid/v1"
        b.web_api("DELETE", "connections/api", {"id": ["deepseek"]}, {})
        self.use("gemini")       # two calls without numbers; the signature must come back
        call = lambda i, sig: {"id": i, "function": {"name": "search_brain", "arguments": '{"query": "gpu"}'}} | ({"extra_content": {"google": {"thought_signature": sig}}} if sig else {})
        FakeCloud.replies.append((200, [{"choices": [{"delta": {"tool_calls": [call("a", "SIG")]}}]}, {"choices": [{"delta": {"tool_calls": [call("b", "")]}, "finish_reason": "tool_calls"}]}]))
        self.ask(provider="gemini")
        back = next(m for m in self.chats()[-1]["messages"] if m.get("tool_calls"))["tool_calls"]
        self.assertEqual([(c["id"], c.get("extra_content")) for c in back], [("a", {"google": {"thought_signature": "SIG"}}), ("b", None)])
        b.AI_PROVIDERS["gemini"]["base"] = "http://unused.invalid/v1"
        b.web_api("DELETE", "connections/api", {"id": ["gemini"]}, {})
        self.use("openai")       # refuses tools: first without thinking, then without tools
        FakeCloud.replies += [(400, {"error": {"message": "no tools"}})] * 2
        out = self.ask(provider="openai")
        self.assertEqual([("tools" in c, c.get("reasoning_effort")) for c in self.chats()[-3:]], [(True, None), (True, "none"), (False, None)])
        self.assertEqual(out[-1]["type"], "done")
        b.BUSY_WAITS = ()
        FakeCloud.replies.append((429, {"error": {"message": "Slow down"}}))
        self.assertIn("reached its limit", self.ask(provider="openai")[-1]["message"])

    def test_how_much_of_a_chat_it_gets(self):
        b = self.b
        self.use("nvidia", models=["smart-1", "fast-1"])
        b.chat_status()
        c = b.ai_connections()[0]
        self.assertEqual([b.backend_ctx(dict(c, model=m)) for m in ("smart-1", "fast-1")], [9000, b.CLOUD_CTX])
        n = len(FakeCloud.log)
        b.chat_status()
        self.assertEqual(len(FakeCloud.log), n)                                    # the list is remembered


class TestReranker(VaultTest):
    env = {"BRAIN_OLLAMA": AI_URL, "BRAIN_RERANK_URL": AI_URL}
    _vecs = TestAutolink._vecs

    def test_reranker_picks_the_notes_brain_chat_reads(self):
        b = self.brain
        write(self.vault, "notes/tomatoes.md", "# Tomatoes\nmy garden plants need water")
        write(self.vault, "notes/plants.md", "# Houseplants\ngarden plants on the windowsill")
        b.embed_pending()
        RERANK_LOG.clear()
        _, sources = b.build_context([{"role": "user", "content": "how are my garden plants doing?"}], 10000)
        self.assertEqual([s["path"] for s in sources], ["notes/tomatoes.md"])   # the other one scored too low
        self.assertEqual(RERANK_LOG[-1]["query"], "how are my garden plants doing?")

    def test_reranker_double_checks_automatic_links(self):
        b = self.brain
        write(self.vault, "notes/tomato soup.md", "# Tomato soup\nsoup recipe with garden tomato")
        write(self.vault, "notes/tomato sauce.md", "# Tomato sauce\nsauce recipe with garden tomato")
        write(self.vault, "notes/potato soup.md", "# Potato soup\nsoup recipe with garden potato")
        con = b.reindex()
        vecs = self._vecs(notes__tomato_soup=(1, 0, 0), notes__tomato_sauce=(0.95, 0.31, 0),
                          notes__potato_soup=(0.95, 0, 0.31))
        hits = b.related_hits(con, vecs, ["notes/tomato soup.md"], 5)["notes/tomato soup.md"]
        # both share topic words, but the reranker says only the sauce is about tomatoes
        self.assertEqual([n for n, _ in hits], ["notes/tomato sauce.md"])
        b.RERANK_URL = "http://127.0.0.1:9"     # reranker away (e.g. stopped while Minecraft runs): no guesses
        self.assertIsNone(b.related_hits(con, vecs, ["notes/tomato soup.md"], 5).get("notes/tomato soup.md"))

    def test_links_wait_while_the_reranker_is_away(self):
        b = self.brain
        b.RERANK_URL = "http://127.0.0.1:9"
        write(self.vault, "notes/tomato soup.md", "# Tomato soup\nsoup recipe with garden tomato")
        write(self.vault, "notes/tomato sauce.md", "# Tomato sauce\nsauce recipe with garden tomato")
        b.autolink(b.embed_pending())
        self.assertNotIn("brain:related", (self.vault / "notes/tomato soup.md").read_text())
        b.RERANK_URL = AI_URL                   # it's back: the links are made on the next pass
        b.autolink()
        self.assertIn("[[notes/tomato sauce|", (self.vault / "notes/tomato soup.md").read_text())

    def test_without_a_working_reranker_chat_still_finds_notes(self):
        b = self.brain
        b.RERANK_URL = "http://127.0.0.1:9"
        write(self.vault, "notes/plants.md", "# Houseplants\ngarden plants on the windowsill")
        b.embed_pending()
        _, sources = b.build_context([{"role": "user", "content": "how are my garden plants doing?"}], 10000)
        self.assertEqual([s["path"] for s in sources], ["notes/plants.md"])
        self.assertIsNone(b.rerank("q", ["x"]))


class TestEmbeddingModels(VaultTest):
    env = {"BRAIN_OLLAMA": AI_URL}

    def test_prefixes(self):
        b = self.brain
        self.assertEqual(b.embed_prefix("query"), "search_query: ")
        b.EMBED_MODEL = "qwen3-embedding:0.6b"
        self.assertTrue(b.embed_prefix("query").startswith("Instruct: "))
        self.assertEqual(b.embed_prefix("document"), "")
        b.EMBED_MODEL = "bge-m3"
        self.assertEqual(b.embed_prefix("query"), "")

    def test_cutoffs_follow_the_model(self):
        b = self.brain
        con = b.db()
        con.execute("INSERT OR REPLACE INTO meta VALUES('noise:nomic-embed-text', '0.45')")
        con.execute("INSERT OR REPLACE INTO meta VALUES('noise:qwen3-embedding:0.6b', '0.25')")
        con.commit()
        self.assertEqual(b.cutoff(0.62, 0.62), 0.62)          # nomic: as tuned
        b.EMBED_MODEL = "qwen3-embedding:0.6b"
        self.assertEqual(b.cutoff(0.62, 0.62), round(0.25 + 0.17 * 0.75 / 0.55, 3))
        self.assertEqual(b.cutoff(0.7, 0.62), 0.7)            # set by hand: kept
        b.EMBED_MODEL = "bge-m3"                               # not measured yet: unchanged
        self.assertEqual(b.cutoff(0.62, 0.62), 0.62)

    def test_switching_models_reembeds_then_relinks_everything_once(self):
        for i in range(12):
            write(self.vault, f"notes/gpu{i}.md", f"# GPU {i}\nnvidia graphics card {i}")
            write(self.vault, f"notes/money{i}.md", f"# Budget {i}\nmoney savings {i}")
        b = self.brain
        b.autolink(b.embed_pending())
        con = b.db()
        self.assertIsNotNone(b.noise_of(con, "nomic-embed-text"))   # measured for later
        b = self.brain = load_brain(self.vault, BRAIN_OLLAMA=AI_URL, BRAIN_EMBED_MODEL="bge-m3")
        con = b.db()
        self.assertFalse(b.embedding_complete(con))
        self.assertEqual(b.autolink(), 0)                       # nothing linked from half-old vectors
        changed = b.embed_pending()
        self.assertEqual(len(changed), 24)
        self.assertTrue(b.embedding_complete(con))
        self.assertIsNotNone(b.noise_of(con, "bge-m3"))
        b.autolink(changed)
        self.assertIsNone(con.execute("SELECT 1 FROM meta WHERE k='relink_all'").fetchone())
        self.assertIn("[[notes/gpu", (self.vault / "notes/gpu0.md").read_text())
        self.assertEqual(b.autolink(b.embed_pending()), 0)       # stable afterwards


class TestSpeakRoute(VaultTest):
    env = {**TestServer.env, "BRAIN_TTS_URL": AI_URL + "/v1"}

    def setUp(self):
        super().setUp()
        import socket
        with socket.socket() as sock:
            sock.bind(("127.0.0.1", 0))
            self.port = sock.getsockname()[1]
        threading.Thread(target=self.brain.mcp_http, args=("127.0.0.1", self.port, "owner-token"), daemon=True).start()
        for _ in range(50):
            try:
                urllib.request.urlopen(f"http://127.0.0.1:{self.port}/health", timeout=1)
                break
            except OSError:
                time.sleep(0.1)

    def test_speak_route_needs_the_token_and_returns_mp3(self):
        url = f"http://127.0.0.1:{self.port}/api/speak"
        req = lambda tok: urllib.request.Request(url, json.dumps({"text": "Hello"}).encode(), method="POST",
                                                 headers={"Content-Type": "application/json", **({"Authorization": f"Bearer {tok}"} if tok else {})})
        with self.assertRaises(urllib.error.HTTPError) as cm:
            urllib.request.urlopen(req(None), timeout=5)
        self.assertEqual(cm.exception.code, 401)
        with urllib.request.urlopen(req("owner-token"), timeout=5) as r:
            self.assertEqual(r.headers["Content-Type"], "audio/mpeg")
            self.assertEqual(r.read(), b"ID3fake-mp3")


class TestLiveListen(VaultTest):
    env = {"BRAIN_STT_URL": AI_URL + "/v1"}

    def test_listen_returns_text_and_saves_nothing(self):
        b = self.brain
        files = lambda: sorted(p.name for p in self.vault.rglob("*")   # the database's own -wal/-shm files come and go
                               if not p.name.endswith(("-wal", "-shm", "-journal")))
        before = files()
        r = b.web_api("POST", "listen", {}, {"name": "live.webm", "data": "data:audio/webm;base64,AAAA"})
        self.assertEqual(r["text"], "Remind me to buy milk tomorrow and call the vet.")
        self.assertEqual(files(), before)

    def test_listen_errors_and_ghosts(self):
        b = self.brain
        with self.assertRaises(b.ApiError):
            b.web_api("POST", "listen", {}, {"data": ""})
        b.transcribe_bytes = lambda *a, **k: "Thank you."
        self.assertEqual(b.web_api("POST", "listen", {}, {"data": "AAAA"})["text"], "")
        b.STT_URL = ""
        with self.assertRaises(b.ApiError) as cm:
            b.web_api("POST", "listen", {}, {"data": "AAAA"})
        self.assertEqual(cm.exception.code, 400)
