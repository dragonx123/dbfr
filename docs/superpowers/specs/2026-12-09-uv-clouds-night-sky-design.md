# UV index, clouds and tonight's sky in Brain Chat

## Why
The user wants Brain Chat to answer "what's the UV today?", "will it be cloudy?" and "what's in the night sky
tonight / is it good for stargazing?". They found linecast (a terminal weather and sky app) and want its sky side.

## Goals
- `get_weather` also reports the UV index (now and each day's max) and cloud cover (now, each day, and tonight).
- New Brain Chat tool `night_sky`: for home (or a named place) and tonight (or a date), it gives moon phase,
  illumination, moonrise/moonset, next full moon, which planets are up and visible after dark, and the cloud
  cover forecast for the evening and night, so the AI can say whether it's a good night to look up.
- Works with every Brain Chat model, local or cloud (it's a "live data" tool like `sun_times`).

## Non-goals
- No radar, maps or star-chart pictures (terminal only).
- No new page in the web app, and no change to the morning brief.
- No tides.

## Anti-goals
- linecast must never look the user up by IP address, auto-update itself, or call services the brain doesn't need:
  the brain always passes coordinates and only uses the `sky` and `moon` commands, which work offline.
- If linecast is missing (pip failed, or a PC without it), nothing breaks: `night_sky` still answers with the
  cloud forecast and says the moon and planets aren't available.

## Approaches
- **A. Mix (picked).** UV and clouds come from Open-Meteo, which `get_weather` already uses. The moon and planets
  come from linecast `sky --json` and `moon --json` (pinned linecast==2.14.1, installed by the container's existing
  pinned pip line). The user picked it: it gives the planets, and it reuses the working weather tool.
- B. No new software: moon phase worked out in brain.py, no planets. Lighter, but can't say what's up tonight.
- C. linecast for everything, weather too: replaces a working tool and pulls in more outside services.

## How (builder's notes)
- `brain.py` `weather()`: add `uv_index,cloud_cover` to `current`, `uv_index_max,cloud_cover_mean` to `daily`,
  and print them. UV gets a plain label (low / moderate / high / very high / extreme).
- New `night_sky(place, date)`: geocode as `weather()` does. linecast's command line only shows the sky *now*,
  so a small helper script runs in its own Python process (with a timeout, so a linecast problem can't hurt the
  brain) and calls linecast's `sky.json.build_payload` and `moon.json.build_payload` with a chosen time: about an
  hour after sunset, and midnight. Tested with 2.14.1: the runtime comes from `sky.view.sky_parser()` with
  `--location lat,lon --json --lang en`, and passing `location=<place name>` stops it looking the name up online
  (without it, it called nominatim). The calls depend on linecast internals, which is fine because the version is
  pinned; a version bump must re-check them. Note: `illumination` is a percentage (1.3 = 1.3% lit).
  Combine with Open-Meteo hourly `cloud_cover` from sunset to 2 am. Return plain lines: moon (phase, % lit, rise and
  set), planets up and easily visible (with direction and height), and clouds per few hours with a one-word verdict.
- Register `night_sky` in `live_tools()` next to `sun_times`, with the tool label in `web/index.html`.
- `nas/docker-compose.yml`: add `linecast==2.14.1` to the pinned pip install.
- Tests use the fake servers and a fake linecast (no network).
