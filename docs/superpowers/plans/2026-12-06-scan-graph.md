# Scan view Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add a third graph view, 📡 Scan, a violet surveillance-scanner look on top of the existing 2D map.

**Architecture:** `createGraph` (the 2D engine in `brain/web/index.html`) gets an `opts.look === "scan"` switch that changes only the drawing. The layout, physics, labels, clicking and API stay the same. `showGraph` grows a three-way switch (◎ Map · 📡 Scan · 🌌 Galaxy) and a pink PROFILE card. Everything is drawn on the canvas or in CSS. Outside scripts aren't allowed (CSP).

**Tech Stack:** Vanilla JS + canvas 2D in one HTML file. Python `unittest` for the page-string test. Playwright (pre-installed) for visual checks.

**Spec:** `docs/superpowers/specs/2026-12-06-scan-graph-design.md`

## Global Constraints
- Colours: violet `#a58bff`, pink lock-on `#ff7ae0`, background `#06040d`, white `#ffffff` for big notes' names.
- Scan is always dark, even when the app is in light mode.
- Animation is slow. With `prefers-reduced-motion: reduce`, it is still: no sweep movement, packets, glitch or ring turning.
- Glitch is subtle: at most one thin offset band, at most once every ~6 s, lasting ≤120 ms.
- Every note keeps its name, as in the 2D map (same label placement code). Names are monospace and upper case.
- No new filter chips. The `names` chip applies as in 2D.
- The skills and schema folders stay hidden (data still goes through `forYou`).
- No game logos, names or copied art. The header text is exactly `NETWORK SCAN`.
- The repo is public: no IPs or personal details in code, comments or screenshots that get committed.
- Mini graph (`opts.mini`) never uses the Scan look.
- Tests: `cd brain && python3 -m pytest -q tests` must stay green.

## Review Focus
1. **Light mode:** Scan must still draw its dark background and violet colours. The 2D engine reads `--bg` from CSS, so Scan must not use `C.bg`/`C.text`. Pinned by Task 5's light-mode screenshot check.
2. **Old saved state** `{"three": true}` (from before this change) must still open the Galaxy. `{}` opens the Map. Pinned in Task 1.
3. **Reduced motion:** no continuous `requestAnimationFrame` loop when calm. Pinned in Task 2 (frame counter stays flat while idle).
4. **Phone width (390 px):** the HUD header, log line and PROFILE card must not overlap the toolbar or zoom buttons. Pinned in Task 5's phone screenshot.
5. **Leaving the page:** the continuous loop must stop on `g.stop()` (switching view or leaving Graph). Pinned in Task 2 (frames stop after `stop()`).

---

### Task 1: Helpers, three-way switch, remembered mode

**Files:**
- Modify: `brain/web/index.html`. Top-level helpers go near `seeded` (~line 1255). `showGraph` (~2174–2340) and its CSS go near `.gwrap.galaxy` (~217).
- Test: `brain/tests/test_brain.py` (new `TestScanPage`)

**Interfaces:**
- Produces (top-level, global):
  - `scanId(path: string) -> string`: `"0x"` plus 6 upper-case hex digits, from `seeded(path)` (stable).
  - `scanStatus(edited: number /*unix s*/, now = Date.now()) -> "ACTIVE"|"IDLE"|"ARCHIVED"`. ACTIVE is under 30 days old. IDLE is under 365 days. Anything else, or `edited` 0, is ARCHIVED.
- Produces: graph state gains `scan: boolean`. The mode is `three ? "galaxy" : scan ? "scan" : "map"`. `graphOpts(st, at)` passes `look: st.scan && !st.three ? "scan" : ""`. `.gwrap` gets the class `scan` in Scan mode.

- [ ] **Step 1: Write the failing test.** `TestScanPage.test_page_has_scan_view` reads `web/index.html` and asserts that each of these is present: `"📡 Scan"`, `"◎ Map"`, `"🌌 Galaxy"`, `"function scanId("`, `"function scanStatus("`, `'look === "scan"'`, `"NETWORK SCAN"`, `"PROFILE // NOTE"`. Use a plain `unittest.TestCase` with `HERE`.
- [ ] **Step 2: Run** `cd brain && python3 -m pytest -q tests -k scan`. Expected: FAIL.
- [ ] **Step 3: Implement the helpers and the switch.**
  - Replace the `#g3d` chip with a segmented control: three `button.fchip.mode` with `data-mode="map|scan|galaxy"`, and the current one gets class `on`.
  - Clicking one calls `make({...g.state, local: null, three: m === "galaxy", scan: m === "scan"}, null); persist(); renderFilters();`.
  - Load `scan: !!saved.scan`. The `galaxy` argument forces `three: true`.
  - `make` toggles `.gwrap.scan`.
  - Add CSS: `.gwrap.scan { background: #06040d; }` and `.gwrap.scan .g-stats { display: none; }` (the HUD shows the counts instead).
- [ ] **Step 4: Run the page test.** Expected: only the strings from Tasks 2–4 still fail. Mark the test `@unittest.expectedFailure` until Task 4.
- [ ] **Step 5: Playwright check** (scratchpad `scan.js`, against `picserver.py` on a `cp -rp` copy of `galvault`):
  - With `localStorage["brain.gstate"]='{"three":true}'`, `#graph` opens in galaxy (`.gwrap.galaxy`).
  - With `{}`, it opens the map.
  - Clicking 📡 Scan adds `.gwrap.scan`, and that is remembered after a reload.
  - `scanId("a.md") === scanId("a.md")` and matches `/^0x[0-9A-F]{6}$/`.
  - `scanStatus(Date.now()/1000 - 86400) === "ACTIVE"`.
  - `scanStatus(Date.now()/1000 - 90*86400) === "IDLE"`.
  - `scanStatus(0) === "ARCHIVED"`.
- [ ] **Step 6: Commit:** "Graph: ◎ Map · 📡 Scan · 🌌 Galaxy switch".

### Task 2: Scan drawing in the 2D engine

**Files:** Modify `brain/web/index.html` → `createGraph` (`draw`, `frame`, `kick`, `stop`).

**Interfaces:**
- Consumes `opts.look` and `scanId` from Task 1.
- Inside `createGraph`, `const scan = !mini && opts.look === "scan"` and `calm = matchMedia("(prefers-reduced-motion: reduce)").matches`. When `scan`, `C` is overridden after `readColors()` with the fixed dark palette: `bg #06040d`, `text #ffffff`, `muted #8a7fc0`, `accent #ff7ae0`, `dark true`. Every node's colour is violet `#a58bff`. Big notes' names are white.
- Produces: the returned API gains `frames()` (how many times `draw` has run), used only by checks.

- [ ] **Step 1: Background** (screen space, before the map transform), replacing the dot grid when `scan`. Layers, in order:
  - fill `#06040d`;
  - a hex pattern that moves with the map: side `28*view.k`, stroke violet at alpha .06, skipped when the side is under 10 px;
  - radar: 4 rings centred on the screen (`W/2, H/2`), radius step `min(W,H)*.14`, alpha .10. A sweep wedge with a conic gradient (violet .18 → 0 over 40°) turns one full circle every 8 s (`now`-based, frozen at 30° when calm);
  - scanlines: every 3 px, black at alpha .18;
  - vignette: a radial gradient to `rgba(0,0,0,.55)` at the edges.
- [ ] **Step 2: Links.**
  - Thin violet lines (`lineWidth 1/√k`, alpha .35). Automatic links are dashed `[4/k, 4/k]`.
  - Packets: when not calm and `edges.length < 1500`, each on-screen link carries one 2 px violet dot. Its position along the curve is `t = (now/4000 + seeded(e.s.id+e.t.id)) % 1`, using the same quadratic curve as 2D.
  - When locked on (`focus`), the focused note's links are pink `#ff7ae0` with alpha .9. Every other link fades with `dim` as in 2D.
- [ ] **Step 3: Notes.**
  - A filled violet square of side `2*n.r`, with a 1 px brighter edge.
  - Hubs (`deg >= hubDeg`) also get:
    - a dashed target ring at `n.r*2.4`, turning 360° in 20 s (static when calm);
    - 4 corner brackets at `n.r*3`;
    - a second label line `ID ${scanId(n.id)} · ${n.deg} LINKS` in `#8a7fc0`, 0.8 × the font size, placed under the name.
  - The selected note gets a pink ring plus pink brackets, replacing the 2D accent ring.
  - Privacy rings (`n.level`) are kept, drawn in violet.
- [ ] **Step 4: Labels.**
  - Reuse the existing placement loop. When `scan`, the font becomes `${fs}px ui-monospace, "SFMono-Regular", Menlo, Consolas, monospace` and the text is `t.toUpperCase()`.
  - The halo stroke is `#06040d`.
  - Hub and focused names are white. Others are `#c9bfff`.
  - The topic cloud wash is skipped in Scan. The topic names stay, coloured `#a58bff` at alpha .5.
- [ ] **Step 5: Glitch.**
  - When not calm, a band 2–6 px tall, at a random y, is shifted 4–10 px using `ctx.drawImage(canvas, …)` of the same strip.
  - It runs for one frame in ~every 6 s, chosen by `seeded(String(Math.floor(now/6000)))` < .5.
- [ ] **Step 6: Continuous loop.**
  - In `frame`, when `scan && !calm`, set `busy = true`, so the loop keeps going (the 2D loop normally idles).
  - Throttle to ~30 fps by skipping `draw` when `now - lastDraw < 33`.
  - `stop()` already cancels `raf`, so make sure no other timer is started.
- [ ] **Step 7: Playwright check.**
  - Scan: `S.graph.frames()` grows over 1 s.
  - After `S.graph.stop()`, it stays the same over 1 s.
  - With `page.emulateMedia({reducedMotion: "reduce"})`, idle frames stay the same over 1 s.
  - Map mode looks unchanged: compare a screenshot with `two-dark.png` by eye.
  - Take a screenshot of Scan, overview and selected, at 1280×800.
- [ ] **Step 8: Run** `cd brain && python3 -m pytest -q tests`. Expected: all pass (the scan test is still expected-failure).
- [ ] **Step 9: Commit:** "Scan view: violet scanner drawing for the 2D map".

### Task 3: HUD frame and log line

**Files:** Modify `brain/web/index.html` → `createGraph` `draw` (screen space, after the map) and `showGraph` (link + poll hooks).

**Interfaces:**
- Produces `log(text: string)` on the `createGraph` API, a no-op unless `scan`. It stores `{text, at: Date.now()}` and the HUD shows the latest one. On first draw it starts as `SCAN COMPLETE // ${visible.length} NODES`.
- Consumes `opts.topSpace()` so the header sits below the toolbar.

- [ ] **Step 1: Draw the HUD when `scan`.**
  - Brackets: 4 L-shaped corner brackets 18 px long, inset 10 px, in violet at alpha .7.
  - Header at `y = topSpace()+6`, left-aligned at x 18, 11 px monospace:
    - `NETWORK SCAN` in violet;
    - then `NODES ${visible.length} · LINKS ${edges.length} · CLUSTERS ${n}` in `#8a7fc0`, where `n` is the number of distinct `topic` values with three or more notes (the same groups as the clouds).
  - Clock: right-aligned at the same y, `HH:MM:SS` from `new Date().toLocaleTimeString([], {hour12:false})`.
  - Log line: bottom-left at `H-18`, `> ${text}`. When not calm, it types in at 40 chars/s from `at`.
  - At `W < 600`, drop the counts after `NODES` and drop the clock.
- [ ] **Step 2: Hook the events.**
  - In `poll`, before `if (!g?.add) return`, when `g?.log` exists, call `g.log(`NEW NODE // ${title}`)` for each id not in `data.nodes`, then push them to `data.nodes`. The map itself refreshes on the next visit.
  - The link event is hooked in Task 4, once Scan can make links.
- [ ] **Step 3: Playwright check.**
  - The header text is visible: screenshot at 1280 and at 390.
  - `S.graph.log("TEST")`, then wait 1 s: the screenshot shows `> TEST`.
- [ ] **Step 4: Commit:** "Scan view: HUD frame, clock and event log".

### Task 4: PROFILE // NOTE card

**Files:** Modify `brain/web/index.html` → `graphOpts.onSelect` and the CSS for `.gwrap.scan .g-card`.

**Interfaces:**
- Consumes `scanId`, `scanStatus`, the node fields `id`, `title`, `folder`, `deg`, `born` (YYYY-MM-DD or ""), `edited` (unix s) and `level`.
- Produces on the `createGraph` API (today only the galaxy has these, so the card's 🧭 Path to… and Link buttons are missing in 2D):
  - `path(a: id, b: id) -> id[] | null`: BFS over `adj`, shortest chain, `null` if there is none;
  - `clearPath()`;
  - `link(a: id, b: id)`: adds a non-auto edge to `allEdges`, then calls `rebuild(false)`.

  The route is drawn as thick links (pink in Scan, accent in Map) and lights the route's notes like `_lit`.

- [ ] **Step 0: Path and link in 2D.**
  - Implement `path`, `clearPath` and `link` in `createGraph`. Selecting another note or `select(null)` clears the route, as in the galaxy.
  - In `showGraph`, after each `g.link(...)` (`wireLinks` and `#gJoin`), call `g.log?.(`LINK ESTABLISHED // ${titleA} ⇄ ${titleB}`)`.
  - Playwright, in Map and Scan:
    - Path to… between two linked-through notes shows `.g-route` with ≥2 steps;
    - between notes in separate islands, it shows "Link them". Clicking it calls `graph/link` (on a `cp -rp` vault copy), and the path then resolves.

- [ ] **Step 1: Card header.** When `g.state.scan && !g.state.three`, the card header is `PROFILE // NOTE` (small, pink, letter-spaced), with the title under it. The `.gm` row is replaced by a 2-column monospace table:
  - `ID` → `scanId`;
  - `FOLDER` → the folder, upper case;
  - `LINKS` → `deg`;
  - `WRITTEN` → `born` or `—`;
  - `STATUS` → `scanStatus(edited)`, with ACTIVE in green `#7dffb0`, IDLE in violet and ARCHIVED in muted;
  - plus `ACCESS` → `PRIVATE`/`LOCAL AI` when `level`.

  The snippet, buttons, comet and wormhole sections stay exactly as they are.
- [ ] **Step 2: CSS.**
  - `.gwrap.scan .g-card`: background `rgba(10,6,22,.92)`, border `1px solid #ff7ae0`, radius 4px, a pink glow `box-shadow 0 0 24px rgba(255,122,224,.25)`, text `#e9e3ff`, and a monospace font for the table.
  - `.gwrap.scan .g-top .glass`, `.g-zoom` and `.g-time` get a dark violet glass (`rgba(14,9,30,.85)`, border `#a58bff55`, text `#e9e3ff`) so they stay dark in light mode.
- [ ] **Step 3: Remove `@unittest.expectedFailure`** from `test_page_has_scan_view`. Run `cd brain && python3 -m pytest -q tests`. Expected: all pass.
- [ ] **Step 4: Playwright check.**
  - Click a hub in Scan. `#gCard` contains `PROFILE // NOTE`, `ID 0x` and one of ACTIVE/IDLE/ARCHIVED.
  - Open note, Focus on this, and Path to… still work: Path to a second note shows the `g-route`.
- [ ] **Step 5: Commit:** "Scan view: pink PROFILE card".

### Task 5: Whole-view checks, version, merge prep

**Files:** Modify `brain/brain.py` (`VERSION = "0.22.0"`).

- [ ] **Step 1: Run the screenshot pass** at `deviceScaleFactor: 1`:
  - Scan at 1280×800 in dark mode, overview and selected;
  - Scan in light mode (`data-theme="light"` via the app's Look setting). The background must still be `#06040d`;
  - Scan at 390×844, overview and with the card open. The header, log, card, toolbar and zoom buttons must not overlap;
  - reduced motion;
  - Map and Galaxy still look unchanged.

  Check that there are no `pageerror` events.
- [ ] **Step 2: Mini graph:** open a note, check that the mini graph still uses the plain look, and that a skills/schema note never appears.
- [ ] **Step 3: Bump VERSION** to `0.22.0`. Run `cd brain && python3 -m pytest -q tests`. Expected: all pass.
- [ ] **Step 4: Commit:** "Version 0.22.0". Push to `ccr-456a04c2-f4a35l`. Merge to `main` only when the user says "merge it".
