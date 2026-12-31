# Hidden Shot 2.4: the dot goes into the ring

**Why.** "Work on the ui arrow make it more aesthetic." Picked from drawings: "Dot into ring, build it as drawn."

- **Pointing the way**: a violet dot (8 dp, thin white edge) in the middle of the frame, and a white ring (17 dp) in the middle of the
  picture. A small tick on the ring points to the dot, and fades before the two touch. There's no line.
- **On target**: the ring closes around the dot and turns violet, with one small pulse and a light buzz. It closes when the middle of the dot
  is inside it, and lets go at 30 dp, so a hand that shakes a little doesn't open it.
- **Lost**: the dot turns grey, like the frame.
- It doesn't close while the frame glides to a new idea, is dragged or is lost, or when part of it is out of the picture.
- **The words agree with the ring**: "That's it. Shoot" comes when it has closed. They used to have a wider limit of their own. A frame that is
  in the middle but too big for the picture now says "Step back a little".
- Only the live picture has them. An opened photo shows the frame alone, as before.

**How.** `Ring` (core, tested) knows when it closes and how it moves. `LiveView` draws the dot, the ring and the frame in one go with the
picture, so the dot sticks to the scene.

**Approaches.** A line that fades in with a soft head (closest to the old one); dots that grow towards the shot (hard to see on leaves); a dot
to bring into a ring (chosen: hides the least, and shows how close it is).
