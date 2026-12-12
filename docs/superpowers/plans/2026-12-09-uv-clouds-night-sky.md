# UV, Clouds and Tonight's Sky Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Brain Chat reports the UV index and cloud cover, and a new `night_sky` tool says what's in tonight's sky and whether the clouds allow a look.

**Architecture:** UV and clouds are extra fields from Open-Meteo in the existing `weather()`. `night_sky()` geocodes like `weather()`, gets sunset and hourly clouds from Open-Meteo, and gets the moon and planets from linecast by running a small embedded helper in a separate Python process (timeout), calling linecast's `build_payload` functions with chosen times.

**Tech Stack:** Python 3.12 stdlib (brain.py), linecast==2.14.1 (optional, pinned), Open-Meteo, unittest.

**Spec:** `docs/superpowers/specs/2026-12-09-uv-clouds-night-sky-design.md`

## Global Constraints
- linecast pinned to exactly `linecast==2.14.1`; the brain must still work when it isn't installed.
- linecast must never make network calls: always pass `--location "lat,lon"` and `location=<place name>`; never call its geocoding or IP lookup.
- The helper runs in its own process with a timeout of 20 s; a failure or timeout gives a plain message, never an exception out of the tool.
- The home town must not appear in tool descriptions (existing rule, tested by `test_weather_location_and_units`).
- No new web page, no brief change, no tides.
- Tests use the fake servers only (no network); tests: `cd brain && python3 -m pytest -q tests`.
- Bump `VERSION` to `0.25.0`.

## Review Focus
1. Date beyond Open-Meteo's forecast range (over 16 days ahead) or in the past: the moon and planets are still given, and clouds say "no cloud forecast for that date". Test in Task 2.
2. linecast not installed, or the helper errors or times out: clouds are still given, and the moon and planets line says "not available". Test in Task 2.
3. A bad date like "tomorrow": the answer says to use YYYY-MM-DD, as `sun_times` does. Test in Task 2.
4. Polar night or no sunset (sunset missing in Open-Meteo's daily data): fall back to 18:00 local for "evening". Test in Task 2.
5. No home location and no place given: the same "No home location" message as `weather()`. Test in Task 2.

---

### Task 1: UV index and cloud cover in `get_weather`

**Files:**
- Modify: `brain/brain.py` (`weather()` around line 4682; a new `uv_label()` next to it)
- Modify: `brain/tests/test_brain.py` (the fake `/v1/forecast` reply around line 69; `test_weather_location_and_units` around line 1798)

**Interfaces:**
- Produces: `uv_label(uv: float | None) -> str`, returning "low" (<3), "moderate" (<6), "high" (<8), "very high" (<11), "extreme" (≥11), or "" for None.

- [ ] **Step 1: Write the failing test.** Add `"uv_index": 1.2, "cloud_cover": 88` to the fake's `current`, and `"uv_index_max": [6.5], "cloud_cover_mean": [74]` to its `daily`. In `test_weather_location_and_units`, after `w = ...`, add:
```python
self.assertIn("UV 1.2 (low)", w)
self.assertIn("clouds 88%", w)
self.assertIn("UV max 6.5 (high)", w)
self.assertIn("clouds 74%", w)
self.assertIn("uv_index", LIVE_LOG[-1]["current"][0])
self.assertIn("cloud_cover_mean", LIVE_LOG[-1]["daily"][0])
self.assertEqual([b.uv_label(x) for x in (None, 2.9, 3, 7.9, 10.9, 11)], ["", "low", "moderate", "high", "very high", "extreme"])
```
- [ ] **Step 2: Run it and make sure it fails:** `cd brain && python3 -m pytest -q tests -k test_weather_location_and_units` → FAIL.
- [ ] **Step 3: Implement it.** Add `uv_index,cloud_cover` to `current` and `uv_index_max,cloud_cover_mean` to `daily` in `weather()`. Append `, UV {uv} ({label}), clouds {cc}%` to the "Now:" line and `, UV max {uv} ({label}), clouds {cc}%` to each day line; skip a part whose value is None.
- [ ] **Step 4: Run the full suite:** `cd brain && python3 -m pytest -q tests` → all pass.
- [ ] **Step 5: Commit:** "Weather: UV index and cloud cover".

### Task 2: `night_sky` tool

**Files:**
- Modify: `brain/brain.py`: new `LINECAST_HELPER` (a string of Python code), `linecast_sky()`, `night_sky()`; register it in `live_tools()` after `sun_times`; dispatch it in `run_live_tool()`; `VERSION = "0.25.0"`.
- Modify: `brain/web/index.html`: tool label next to `sun_times` (line about 3702): `night_sky: `🌌 Checked tonight's sky${a.place ? " for " + esc(a.place) : ""}${a.date ? " on " + esc(a.date) : ""}``.
- Modify: `brain/nas/docker-compose.yml`: add `linecast==2.14.1` to the pinned `pip install` in the brain `command`.
- Modify: `brain/tests/test_brain.py`: the fake forecast reply gets `hourly` data; a new fake linecast package; a new test.

**Interfaces:**
- Consumes: `geocode()`, `load_conn()`, `get_json()`, `WEATHER_URL` (existing).
- Produces:
  - `linecast_sky(lat: float, lon: float, name: str, tz: str, times: list[str]) -> dict | str`. `times` are local ISO minutes ("2026-12-09T18:45"). Returns `{"moon": <moon payload at times[0]>, "skies": [<sky payload per time>]}`, or an error string ("linecast isn't installed", "linecast took too long", "linecast failed: …").
  - `night_sky(place: str = "", date: str = "") -> str`.
  - Environment `BRAIN_LINECAST_PATH` (optional): a folder put first on the helper's `sys.path`. Used by tests for the fake linecast; empty by default.

**The helper** (`LINECAST_HELPER`), run as `[sys.executable, "-c", LINECAST_HELPER, json.dumps(args)]` with `timeout=20`, prints one JSON object:
```python
import json, sys, datetime as dt
from zoneinfo import ZoneInfo
a = json.loads(sys.argv[1])
if a.get("path"): sys.path.insert(0, a["path"])
from linecast.sky import view as V
from linecast.sky.json import build_payload as sky
from linecast.moon.json import build_payload as moon
loc = f"{a['lat']},{a['lon']}"
rt = V.RuntimeConfig.from_sources(V.sky_parser().parse_args(["--location", loc, "--json", "--lang", "en"]))
ts = [dt.datetime.fromisoformat(t).replace(tzinfo=ZoneInfo(a["tz"])) for t in a["times"]]
print(json.dumps({"moon": moon(ts[0], a["lat"], a["lon"], rt, location=a["name"]),
                  "skies": [sky(t, a["lat"], a["lon"], rt, location=a["name"]) for t in ts]}))
```
A missing `linecast` module (ImportError in stderr) maps to "linecast isn't installed".

**`night_sky()` behaviour:**
- Same "No home location…" message as `weather()` when there is no place and no home.
- Date: empty means today (place's local date); otherwise `YYYY-MM-DD`, else "Couldn't read the date …: use YYYY-MM-DD."
- One Open-Meteo call: `timezone=auto`, `daily=sunset`, `hourly=cloud_cover`, `start_date` = that date, `end_date` = the next day. If Open-Meteo has no data for the date (an error reply or no `hourly`), still do the sky part; clouds say "No cloud forecast for that date (only about 2 weeks ahead)". The timezone comes from the reply's `timezone`; without a reply, use the brain's own `TZ`.
- Times: "evening" = sunset + 1 hour, rounded to the minute (18:00 if there's no sunset), and "late" = 23:59 on that date.
- Output lines:
  - `🌙 Moon: {phase}, {illumination:.0f}% lit, rises {HH:MM}, sets {HH:MM}; next full moon {next_full} ({next_full_name} Moon)`
  - `🪐 Evening ({HH:MM}): Saturn high in the SW, Venus low in the W` — for each sky, planets with `up` and `visible` true, sorted by magnitude. "low" means under 20°, "high" means 45° or more, otherwise no word. "No bright planets" if none.
  - `☁️ Clouds: {HH}:00 {n}%, …` every 2 hours from sunset hour to 02:00, then a verdict on the evening average: ≤25% "clear, good for stargazing"; ≤60% "partly cloudy, gaps possible"; otherwise "mostly cloudy".
  - When linecast is unavailable: `🌙 Moon and planets: not available ({error})`.

- [ ] **Step 1: Write the fake linecast.** In the test file, a helper writes a package to a temp folder: `linecast/__init__.py`, `linecast/sky/__init__.py`, `linecast/sky/view.py` (a `sky_parser()` returning an argparse parser that accepts `--location --json --lang`, and `RuntimeConfig` with `from_sources(args)` returning `args`), `linecast/sky/json.py` (`build_payload(t, lat, lng, rt, location=None)` raising if `location` is None, and otherwise returning Saturn up and visible at 44.6° SW mag 0.6, plus Uranus up and not visible), `linecast/moon/__init__.py` and `linecast/moon/json.py` (`build_payload` returning phase "Waxing Crescent", illumination 1.3, events rise 2026-12-10T08:51 and set 2026-12-10T17:50, next_full "2026-12-23", next_full_name "Cold").
- [ ] **Step 2: Extend the fake forecast.** When the query has `hourly`, add `"timezone": "Europe/London"`, `"daily": {"time": [...], "sunset": ["2026-12-02T15:44"]}` and `"hourly": {"time": [24 hours of 2026-12-02 and 24 of 2026-12-03], "cloud_cover": [10]*48}`. When `start_date` is `2027-06-01`, reply 400 `{"error": true, "reason": "out of range"}`.
- [ ] **Step 3: Write the failing test** `test_night_sky` in `TestConnections`, with `BRAIN_LINECAST_PATH` set to the fake's folder:
```python
self.assertIn("No home location", b.run_live_tool("night_sky", {}))
s = b.run_live_tool("night_sky", {"place": "leeds", "date": "2026-12-02"})
self.assertIn("Waxing Crescent, 1% lit", s); self.assertIn("next full moon 2026-12-23 (Cold Moon)", s)
self.assertIn("Saturn high in the SW", s); self.assertNotIn("Uranus", s)
self.assertIn("Evening (16:44)", s)
self.assertIn("clear, good for stargazing", s)
self.assertIn("YYYY-MM-DD", b.run_live_tool("night_sky", {"place": "leeds", "date": "tomorrow"}))
far = b.run_live_tool("night_sky", {"place": "leeds", "date": "2027-06-01"})
self.assertIn("No cloud forecast", far); self.assertIn("Saturn", far)
self.assertIn("night_sky", {t["name"] for t in b.chat_tools()})
```
Then, with `BRAIN_LINECAST_PATH` pointing to an empty folder and the brain reloaded, `night_sky` for leeds still contains "Clouds:" and "not available". To make "not installed" hold even where linecast is really installed, the helper puts the path first and the test folder holds a `linecast.py` that raises ImportError.
- [ ] **Step 4: Run it and make sure it fails:** `cd brain && python3 -m pytest -q tests -k night_sky` → FAIL.
- [ ] **Step 5: Implement** `LINECAST_HELPER`, `linecast_sky()`, `night_sky()`, its `live_tools()` entry (description: "Tonight's sky for a place and date: moon phase and rise/set, planets visible after dark, and cloud cover, i.e. whether it's a good night for stargazing. Leave place empty for the user's home", plus the same "not set yet" suffix as `sun_times`; properties `place` and `date` like `sun_times`), and the `run_live_tool()` dispatch. Then the web label, the compose pin and the VERSION bump.
- [ ] **Step 6: Run the full suite:** `cd brain && python3 -m pytest -q tests` → all pass.
- [ ] **Step 7: Check against the real linecast** (in the scratchpad venv with linecast 2.14.1): call `night_sky` for Denver with `BRAIN_LINECAST_PATH` empty, using that venv's python as `sys.executable` (or run the helper directly). Expect a moon line and a planets line, and no outgoing connection to nominatim in the proxy log.
- [ ] **Step 8: Commit:** "Brain Chat: 🌌 tonight's sky (moon, planets, clouds) via linecast (v0.25.0)".
