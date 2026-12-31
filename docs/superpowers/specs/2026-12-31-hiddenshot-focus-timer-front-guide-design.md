# Hidden Shot 2.6: focus and light, no lost edits, volume buttons, self-timer, front camera, instructions

## What they do
- **Tap to focus and set the light.** A tap on the live picture is for what should be sharp and well lit; a white circle shows where. For
  six seconds the row under the picture is a brightness slider, up to two stops either way. It holds until the phone points somewhere
  else. With a frame, the place goes along with the scene. A tap used to hide or bring back the row of shots; now it hides it, and
  **Another** brings it back. On an opened photo a tap still does both.
- **No lost edits.** Going back from a photo with edits that aren't saved asks: save a copy, don't save, or keep editing. After a save
  that failed they still count as unsaved. Moving only the frame doesn't ask.
- **Volume buttons** press the round button, only while there's a camera picture.
- **Self-timer**, 3 or 10 seconds, off after the app is closed. The round button says how long, and stops it. If the frame is lost when it
  ends, it saves the whole view, because nobody is at the phone to try again. The self-shooter doesn't wait for it.
- **Front camera.** The screen is a mirror, the saved photo isn't, so that words in it can be read.
- **Instructions.** A page with three drawn steps and a list, once at the first start and then behind the question mark. The words on the
  picture say more until the dot has been in the ring three times.

## Approaches
- *Where the new buttons go:* floating at the top of the picture until there's a frame (picked: nothing in the way of the frame), a second
  row under the picture (makes the picture smaller), or a menu (one more tap, and hard to find).
- *The light:* the slider that the looks use (picked: known, and works with a screen reader), or dragging beside the circle (clashes with
  dragging the frame).
- *Edits:* asking (picked), or keeping them for later (someone would have to find them again).

## Parts
`Spot` (how long a tap counts, and where it is on the sensor), `Hunt.pin()`/`pinned()`, `Img.mirrored()` and the longer words in `Guide` are
in `:core`, with tests. `HowTo` and `Ask` are the two new pages, `TopButton` the buttons.

## Not in it
Flash, video, a separate lock for focus and light.
