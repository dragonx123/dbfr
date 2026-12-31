# Hidden Shot 2.5: shoots by itself, all the shots at once, and a level

Three additions, drawn first and picked together.

## What they do
- **It shoots by itself.** Off at first; a round button left of the look's name turns it on, and it's remembered. With the dot in the
  ring and the phone still, a white line fills up around the ring in about a second, then the photo is taken. Leaving the ring starts it
  over, moving pauses it. There's a second to look at a new frame first, and each frame gets one photo.
- **All the shots at once.** The shots that were found are small pictures at the bottom, in the look that's chosen, with a violet ring
  around the one on the screen. A tap goes there. The row makes room two seconds after the phone points at the shot and comes back when it
  no longer does. A tap on the picture hides it or brings it back. Dragging the frame puts it away: that person has chosen. In an opened
  photo too.
- **A level.** On target but crooked by 2 to 20 degrees, a violet line shows the true level beside the phone's own white one. Nothing when
  it's further off (on purpose) or points nearly straight down or up. It has no say in a photo someone takes; only the self-shooter waits.

## Approaches
- *Where the shots go:* a row at the bottom (picked), a grid over the whole picture (hides the scene), or numbers on the scene itself
  (shots overlap, so the numbers would too).
- *When it shoots:* on the ring closing (too sudden, the hand still moves), or after holding still (picked).
- *Where down is:* the accelerometer, evened out (picked: every phone has one, no permission), or the horizon in the picture (fails indoors).

## Parts
`Plumb` (level), `Auto` (self-shooter), `Shelf` (when the row shows) and `Hunt.choices()`/`pick()` are in `:core`, with tests. `ShotStrip` is
the row. The line and the level are drawn in `LiveView`'s shader, together with the ring.

## Not in it
A self-timer, the volume button, the front camera.
