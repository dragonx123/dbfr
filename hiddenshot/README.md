# Hidden Shot

A camera for Android that finds the good picture inside the picture.

- **Finds shots for you**, in what the camera sees or in a photo you already have.
- **The frame stays on the scene** while you move towards it. It's drawn together with each camera picture, so it doesn't trail
  behind. The photo is only what's inside the frame.
- **Another idea** when you don't like the first one.
- **Put the frame right with your finger** when it's nearly there.
- **21 looks**: 13 recipes and 8 films, shown on your own picture before you pick, each as strong as you like.
- **Edits photos** you already have: light, contrast, warmth, colour, shadows, corners, straighten and turn.
- **Knows everyday things** (people, chairs, plants, cups, screens) and tries to keep them whole.
- **No internet.** The app doesn't ask for internet access, so your pictures can't leave the phone.

```
 1. Find a shot          2. Follow the frame       3. Shoot
┌───────────────┐       ┌───────────────┐       ┌───────────────┐
│          ┌──┐ │       │     ┌─────┐   │       │ ┌───────────┐ │
│          │☕│ │  ──▶  │   ◯ │ ●☕ │   │  ──▶  │ │    ☕     │ │
│          └──┘ │       │     └─────┘   │       │ └───────────┘ │
└───────────────┘       └───────────────┘       └───────────────┘
 it frames the cup       turn the phone until     only the inside
                         the dot is in the ring   of the frame is saved
```

## Install (on the phone)

Needs Android 10 or newer.

1. Get **HiddenShot.apk** onto the phone: from this repo's **Releases** page (**Hidden Shot**), once a build is on `main`.
2. Open the file. If Android asks, allow your browser to **install unknown apps**.
3. Open **Hidden Shot** and allow the camera.

## Use it

| Button | What it does |
|---|---|
| **Find a shot** | Puts a frame on a shot. The app scans quietly while you point it, so it's usually there at once |
| **Another** | Moves the frame to a different shot |
| The small pictures | All the shots it found. Tap one to go there. They make room once you're on target, or when you tap the picture. **Another** brings them back |
| The button with a dot and a ring | It takes the photo by itself: get the dot in the ring and hold still. Once for each frame |
| The round button | With a violet ring: takes what's in the frame. With a white one: takes the whole view |
| The volume buttons | The same as the round button |
| **Clear** | Removes the frame |
| **?** | How it works, with pictures. At the top of the picture, before there's a frame, like the next two |
| The clock | Self-timer: the photo comes 3 or 10 seconds after you press. The round button stops it |
| The two arrows | Front or back camera. The front one is like a mirror, the saved photo is the right way around |
| **Photos** | Opens a photo you already have, and looks for shots in it. It shows your last shot |
| The button with three circles | Opens the films and recipes, on your own picture. Tap the picture to close |
| The button with sliders | Only on an opened photo: the editing tools |

- **The dot and the ring**: the dot is the middle of the shot. Once it's in the ring, the ring closes with a light buzz: shoot.
- **The level**: two lines beside the ring when the phone is a little crooked. Bring them together. Far off, or pointing
  well down at a table, it stays out of your way: there it's the things on the table that should look straight.
- **Tap inside the frame** to zoom in on it. It gets closer until the frame fills the screen, and keeps going while you turn towards a
  frame at the side. Tap it again to go back. In an opened photo it works the same, and only changes what you see.
- **Tap the picture** where it should be sharp and well lit. For a few seconds the slider under the picture makes it lighter or darker.
  It stays that way until you point somewhere else.
- **Drag the frame** to correct it: a corner or a side changes its size, the middle moves it. Let go, and it sticks to the scene.
- **How strong a look is**: open the films and recipes, and use the slider under the picture. 100 is all of it, 0 is none. Each look
  remembers its own.
- **Hold a finger on an opened photo** to see it without its look and edits.
- **Pinch** to zoom. The picture stays right behind your fingers, and the frame follows.
- **Step closer** if you can: that gives a bigger, sharper photo than zooming in.
- Photos are saved in **Pictures/Hidden Shot**. A photo you opened is never changed: Save makes a new one, with your edits.
  Going back without saving asks first.

## The recipes

Natural, Golden Hour, Soft Portrait, Slide Film, Faded Holiday, Street Chrome, Neon Night, Cinema, Forest,
Cold Morning, Classic Mono, Red Filter Mono, Old Album.

## The films

| Film | Look |
|---|---|
| Dark | Low-key, deep shadows |
| Drama | Hard contrast, green shadows |
| Editorial | Rich and golden, for portraits |
| Fresh | Clean and airy, a hint of mint |
| Low Light | Cool and dim, for the night |
| Sepia | Clean vintage brown |
| Sky | Blue skies, warm ground |
| Warm | Glowing orange tones |

## How it finds a shot

It scans quietly while you point the camera, before you tap. It waits until the phone is steady, uses the sharpest picture it saw,
and scans again when the view changes, or after 10 seconds. If you tap before it's done, the button is dim until the frame is there.

Then a small recognition model inside the app names the things it knows and marks where they are. A frame scores higher when it
holds one of them whole, or several that stand together, and lower when it cuts one. It works out where a person's head must be, even
when the face can't be seen. The model runs on the phone and needs no internet.

The rest isn't AI. It measures what stands out in the picture (light, colour, sharpness, faces) and where one thing
ends and the next begins, tries thousands of frames, and scores each one: is something whole in it, does the edge cut through
anything, does it sit on a third or dead centre, is the rest calm? It also looks for rows of tall lines (trunks, columns, towers),
gaps framed by what's around them, skylines, mirror images, patterns and horizons.

Outdoors it sorts the view into layers (sky, hills, water, grass) and prefers a frame that holds several of them to a patch of
only one.

With food it looks for the round rim of a plate or bowl, and offers the whole dish first. Then come close-ups of the sharpest,
most colourful bits. A frame that is all out of focus loses points.

The best frames are then moved a little, so their edges fall between things and not through them. In a busy room a wider frame
scores higher. Android's own face finder tells it where people are: it avoids cutting a face, avoids showing a body without its
head, and keeps people who sit together in one frame.

For things the model doesn't know, a short formula guesses what counts as "a thing". Its numbers were fitted on 237 public photos of restaurants and food in which
people had marked the objects ([Open Images](https://storage.googleapis.com/openimages/web/index.html)), and checked on 223 others.
A second short formula tells a real sky from a white plate or wall by the colours above and below the edge.

### The recognition model

`things.tflite` is [EfficientDet-Lite2](https://ai.google.dev/edge/mediapipe/solutions/vision/object_detector) by Google, trained on
the COCO photos, under the Apache 2.0 licence (`app/src/main/assets/things-licence.txt`). It knows 80 kinds of things.

## Limits

- No flash and no video.
- Some front cameras can't focus. A tap then only sets the light.
- On a very plain scene (a blank wall) there's nothing to find, or nothing for the frame to hold on to.
- It knows 80 kinds of everyday things. Lamps, pictures on the wall, curtains and shelves aren't among them, so there it goes by
  shape and contrast only.
- Someone far off, half hidden or in the dark can be missed, and then still be cut.
- In a wide view it favours variety (sky, land and water together). A quiet shot of one thing, like only clouds or only
  waves, now comes later: tap **Another**.
- Dense leaves, crowded rooms and full tables have no clear subject. Expect to tap **Another** more often there.
- Food that fills the whole photo can't be shown whole, because a frame is always smaller than the view. Step back a little.
- A big object of several colours can still be cut. Step back a little, or tap **Another**.
- A frame around something that moves (a playing TV, a waving flag) can be nudged a little when you move the phone too.
- If you swing the phone away quickly the frame turns grey. Point back at the shot and it picks up again.

## For developers

- `:core` is plain Kotlin: the finder, the tracker and the recipes. `./gradlew :core:test` runs on any machine.
- `:app` is the Android part. Its one library is LiteRT, which runs the recognition model. It needs the Android SDK;
  `.github/workflows/hiddenshot.yml` builds it on every change and publishes `HiddenShot.apk` from `main`.
