# Hidden Shot 2.2: a pinch that zooms smoothly

**Why.** Every movement of the fingers was a new request to the camera, and the screen only changed when its pictures came back: late,
and in steps. Android's own pinch detector also waits until the fingers have moved a good way, and then jumps.

- The screen enlarges the picture itself, on every refresh, right behind the fingers. A little smoothing takes out the shake.
- The camera follows, one request per picture and in small steps, so the frame on the scene isn't lost.
- Every picture is known by the zoom it was taken with, so the screen enlarges it by exactly what's missing. Nothing jumps when the
  camera has caught up; the picture only gets sharper.
- While the fingers are down the camera stays a bit wider than the screen, so there's something to show when zooming out.
- A busy phone reports late which zoom a picture had. Without a fresh report it counts as what the camera was asked for.
- What follows the scene is told how far each picture was zoomed, so it knows where to look.
- The frame, the arrow and the finger all go by what's on the screen. A photo has the zoom the fingers asked for.

**Approaches.** Fewer requests to the camera only (still late, still steps); Android's zoom ratio setting (Android 11 and newer, same delay);
the screen in front and the camera behind it (chosen).
