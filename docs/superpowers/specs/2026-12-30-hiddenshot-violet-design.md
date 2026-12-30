# Hidden Shot 2.3: a softer look, in violet

**Why.** "Make the ui more modern and change the color yellow." The look and the colour were picked from drawings.

- **Colour**: violet `#B79CFF` in place of yellow, for the frame and for whatever is in use. All colours are in `Colours.kt`; the theme and
  the icon have their own copy. The background is `#0A0B0D`.
- **Picture**: at the top, 8 dp from the sides, corners of 30 dp. While the frame sits right in a corner that corner is as round as the
  frame, so nothing of the frame is cut off.
- **Frame**: round corners of 14 dp with a soft shadow, no thin line, and less dark outside it (46 %). A photo has square corners.
- **Buttons**: round, in one panel. The round button is white, with a violet ring when there's a frame. On a short screen the panel gets
  lower before the picture gets smaller.
- **Films and recipes, editing tools**: panels that float 8 dp inside the picture. They open from two round buttons beside the name.
- **Slider**: a thicker line and a white knob.

**Also fixed.** On a phone that's slower than its camera the pictures queued up, and a tap on Find a shot waited behind all of them. Now at
most one picture waits (`Once`).

Everything keeps its place and its name, and nothing is removed.

**Approaches.** Only a new colour (doesn't look newer); another layout with everything on the picture (hides the scene, and everybody has to
learn it again); the same places with new shapes and a new colour (chosen).
