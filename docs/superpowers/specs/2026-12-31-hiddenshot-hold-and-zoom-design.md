# Hidden Shot 2.7: a frame that holds on, and a touch that zooms in

**Why.** Moving the phone a little, to bring the frame to the middle, made the app say "Lost it. Point back at the shot" and refuse the
shot, while the frame was still about right. And touching the frame should bring the shot closer.

## Holding on
Cause: every picture was compared with the one the frame was found in. Moving a real phone shows the scene from another side, so what's
near slides past what's far, and soon less than a third of the spots fit. The tests only ever slid a flat, sharp picture around.
- The tests now have a room and a desk with a keyboard, near and far things, and a hand that turns, moves, shakes and blurs the picture.
- When the first picture doesn't fit and the phone has really moved, the last picture stands in for it: that was a moment ago.
- The first picture stays in charge for as long as it fits. Replacing it early lets small errors add up. After it was replaced,
  it takes over again once it fits, such as after zooming in and back out.
- In a blurred picture, rougher shapes will do.
- Something plain has too few small corners to go by, most of all from nearby. Then the whole picture is laid over the new one by its
  edges. That also finds the shot again when the camera reports its zoom late.
- The stand-in isn't used while the phone is about still. Then it's something in the scene that moves, like a television, and the
  frame stays.
- After a real jerk it may still take a few pictures to find the shot. Up to 0.7 seconds of that isn't called lost, as before.

## Zooming in
- A tap inside the frame zooms in evenly until the frame fills most of the screen, never past its edge. Another tap, or Back, returns to the
  zoom from before. A tap also sets the focus there.
- With a frame at the side it goes as far as the frame stays in view, and goes on while the phone turns towards it.
- A pinch, or another idea, ends it. Dragging the frame only pauses it. If the scene is gone for a second it goes back.
- At most 5 times, and never more than the camera can.
- In an opened photo only the view gets closer. The photo that's saved is the same.

**Approaches.** Waiting longer before saying "lost" (hides it, the frame drifts); the phone's motion sensors (don't know about moving
sideways or about near and far); going on from the last picture (chosen, with the first one still in charge, so small errors don't add up).

## Whole photos
Now and then a photo that had just been saved could only be read in part. It was written, and then opened again to add its date. Now it's
finished first, date included, and written in one go. A photo that still comes through in part gets a few more tries over three seconds.
