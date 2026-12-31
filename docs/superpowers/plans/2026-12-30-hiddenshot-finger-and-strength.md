# Hidden Shot Finger Fix, Film Strength and Editing: Implementation Plan

**Goal:** Correct a found frame by finger, set how strong a film is, and edit an opened photo. **Spec:** `docs/superpowers/specs/2026-12-30-hiddenshot-finger-and-strength-design.md`

**Global constraints:** as in `2026-12-30-hiddenshot-film-drawer.md` (colours, 48dp, only CAMERA, no new library, no personal details,
descriptions `smoke.sh` relies on stay). Merge only when the user says so.

## Review Focus

1. The scene is lost, or a new idea arrives, while the finger is down: no jump to an old place, no crash, "Another" still works.
2. A photo taken right after a drag is cut where the frame is now, not where it was.
3. Strength changed while a photo is being saved, or while an opened photo is being searched: the photo gets the strength it was taken with, the screen the newest.
4. A drag that starts at the edge of the screen, and a second finger halfway through a drag.
5. The slider's row with a long name, large text and a short screen.

6. Straighten and Turn: what's saved is exactly what the frame showed, also for a wide photo, and with a large photo in memory.

### Task 1: Core

- [ ] `Lut.at(strength: Float): Lut` mixes a ready table with the plain picture; `val vignette: Float` and the grain scale along.
  Tests: 0 changes nothing for every recipe; 1 gives the same as before; halfway lies halfway.
- [ ] `Grip.on(box, x, y, nearX, nearY): Grip?` and `Grip.drag(box, dx, dy): Box`, all in parts of the picture. `LEAST = 0.2f`.
  A corner wins over a side, a side over the middle; inside a small frame at most a third of it counts as an edge; null outside.
  Tests: each of the nine grips; stays inside; keeps its size when moved; never smaller than `LEAST`; a frame partly outside comes in.
- [ ] `Idea.yours(box)` ("Your frame") and `Hunt.fix(img, idea): Aim?`. Tests: the frame is exactly there and then follows the scene; `next()`
  still gives another idea; the cut matches; works after the scene was lost; null when there's no frame.
- [ ] `Edit(light, contrast, warmth, colour, shadows, corners: Int = 0)`, `Edit.NONE`, `develop(r, g, b, out)`, and `Lut.with(edit): Lut`: the edit on
  top of a ready table. Tests: nothing changes nothing; each tool does what it says in both directions; brighter stays brighter at every end.
- [ ] `Level.zoom(w, h, degrees): Float`: how much to enlarge a tilted picture so it fills its own shape. Test: no corner shows, and no bigger than needed.
- [ ] Commit `Hidden Shot: a frame can be corrected, a look can be weaker, a photo can be edited`.

### Task 2: The app

- [ ] `smoke.sh` first: drag a corner of a live frame inwards and check with `corners` that it moved by that much and stays; "Your frame"
  shows; the photo is saved. Drag on an opened photo. Strength to 0: `warmth` goes back to the plain value; to 100: warm again.
- [ ] `FrameView`: owns the drag (`onDrag`, `onDrop`), excludes the frame's corners and sides from the back swipe.
- [ ] `LiveView.finger: Box?` is drawn instead of the tracked place; `use(table)` takes the dark corners from the table.
- [ ] `Controls.kt`: `StrengthRow`. `MainActivity`: strengths in the preferences as `strength.<id>`; a `Shot` carries its own table; the search in an
  opened photo moves from `work` to `thinking`, so the slider doesn't wait for it.
- [ ] Commit, push, CI.

### Task 3: Editing

- [ ] `smoke.sh` first: open a photo, open the strip, Colour to -100: the picture turns grey; Turn: the picture is on its side; Reset: back; Save works.
- [ ] `FrameView`: `turn`, `tilt`, `raw` (the plain picture, shown while a finger is held still). `Stills.level(bitmap, turn, tilt)` gives the same picture for saving
  and searching. `EditStrip.kt`: the tools. `MainActivity`: the left tab, the strip, `Opened.edit/turn/tilt`.
- [ ] Commit, push, CI.

### Task 4: 2.1

- [ ] Version, README, signed APK (version code above 33), one fresh review of the whole change, fixes, screenshots.
