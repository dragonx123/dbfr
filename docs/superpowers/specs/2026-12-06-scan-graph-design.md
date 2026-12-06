# Scan view for the graph: design

## Intent
The 2D map works but looks plain. The user wants a version that "blows people's mind", inspired by the
surveillance/hacker interfaces in games like Watch Dogs. It should be an original design, with no game logos,
names or copied art. It is added as a third view next to the 2D map and the 3D galaxy, for now.

## Goals
- A **📡 Scan** view with a violet surveillance-scanner look:
  - background: near-black purple, a faint hex pattern, a slow radar sweep with rings around the centre,
    light scanlines, an occasional subtle glitch and a vignette
  - links: thin violet lines (automatic links dashed), with small data packets travelling along them
  - notes: small squares; big notes (hubs) get a slowly turning dashed target ring, corner brackets and
    a second line under the name: `ID 0x…  ·  N LINKS`
  - names: monospace, upper case
  - frame: HUD corner brackets around the screen, a `NETWORK SCAN` header with the note, link and cluster
    counts, a live clock, and a bottom log line that shows the latest event (a new note, a link made)
  - clicking a note **locks on** in pink: a pink ring and brackets on the note, its links in pink, the rest dimmed
- The note card in Scan becomes a pink **PROFILE // NOTE** panel: title, ID, folder, links, date written
  and status. It keeps the existing buttons: Open note, Focus on this, Path to…, Link.
- The mode button becomes a three-way switch, **◎ Map · 📡 Scan · 🌌 Galaxy**, and the brain remembers the choice.

## Non-goals
- No new layout: Scan uses the same positions and physics as the 2D map.
- No change to the 3D galaxy.
- The current 2D map stays as it is.

## Anti-goals
- Hard to read: every note keeps its name, the same as in the 2D map, and the glitch stays subtle.
- Flashy motion that gets tiring: animation is slow, and stops when the system's "reduce motion" setting is on.
- Anything that looks like the game's branding.

## Constraints
- The web app's security rules allow no outside scripts, so everything is drawn on the existing canvas.
- Scan is always dark, like the galaxy, even when the app is in light mode.
- Skills and schema stay hidden. The phone layout must stay readable.

## Approaches
1. **A new look on top of the existing 2D engine (chosen).** `createGraph` gets a `look: "scan"` option
   that swaps the drawing only. Layout, zoom, labels, clicking, filters, Ask, Path and the card all keep working.
2. Separate engine like the galaxy: total freedom, but about 400 duplicated lines and every feature wired twice.
3. HTML overlays on the plain map: cheap, but only skin-deep.

The user picked 1: the full look with every existing feature, without doubling the code.

## Decided
- Violet as the main colour, pink for lock-on, white for names of big notes.
- A third view selected by a three-way switch.

## Left to the builder (my calls, can be changed)
- The exact colours: violet about `#a58bff`, pink about `#ff7ae0`, background about `#06040d`.
- IDs are made from a hash of the note's path, so they stay the same between visits.
- "Status" shows ACTIVE (edited in the last 30 days), IDLE (up to a year) or ARCHIVED (older).
- The radar sweep is centred on the middle of the screen, not on the map, so it stays put while you pan.
- Scan uses the existing `names`, `today` and `worm` chips only where they already apply to 2D. No new chips.
