# Hidden Shot

A camera for Android that finds the good picture inside the picture.

- **Finds shots for you**, in what the camera sees or in a photo you already have.
- **The frame stays on the scene** while you move towards it. The photo is only what's inside the frame.
- **Another idea** when you don't like the first one.
- **13 recipes** (colour looks), shown on your own picture before you pick.
- **No internet.** The app doesn't ask for internet access, so your pictures can't leave the phone.

```
 1. Find a shot          2. Follow the frame       3. Shoot
┌───────────────┐       ┌───────────────┐       ┌───────────────┐
│          ┌──┐ │       │     ┌─────┐   │       │ ┌───────────┐ │
│          │☕│ │  ──▶  │  •─▶│ ☕  │   │  ──▶  │ │    ☕     │ │
│          └──┘ │       │     └─────┘   │       │ └───────────┘ │
└───────────────┘       └───────────────┘       └───────────────┘
 it frames the cup       the arrow shows          only the inside
                         which way to go          of the frame is saved
```

## Install (on the phone)

Needs Android 10 or newer.

1. Get **HiddenShot.apk** onto the phone: from this repo's **Releases** page (**Hidden Shot**), once a build is on `main`.
2. Open the file. If Android asks, allow your browser to **install unknown apps**.
3. Open **Hidden Shot** and allow the camera.

## Use it

| Button | What it does |
|---|---|
| **Find a shot** | Looks for a shot and puts a frame on it |
| **Another idea** | Moves the frame to a different shot |
| The round button | Yellow: takes what's in the frame. White: takes the whole view |
| **Clear** | Removes the frame |
| **Photos** | Opens a photo you already have, and looks for shots in it |

- **Pinch** to zoom. The frame follows.
- **Step closer** if you can: a frame that fills the screen gives a bigger, sharper photo.
- Photos are saved in **Pictures/Hidden Shot**. A photo you opened is never changed; you get a new one.

## The recipes

Natural, Golden Hour, Soft Portrait, Slide Film, Faded Holiday, Street Chrome, Neon Night, Cinema, Forest,
Cold Morning, Classic Mono, Red Filter Mono, Old Album.

## How it finds a shot

There is no AI model in it. It measures what stands out in the picture (light, colour, sharpness, faces) and where one thing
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

What counts as "a thing" is a short formula. Its numbers were fitted on 237 public photos of restaurants and food in which
people had marked the objects ([Open Images](https://storage.googleapis.com/openimages/web/index.html)), and checked on 223 others.
A second short formula tells a real sky from a white plate or wall by the colours above and below the edge.
So it knows about shapes and contrast, not about what things *are*.

## Limits

- Back camera only, no flash and no video.
- On a very plain scene (a blank wall) there's nothing to find, or nothing for the frame to hold on to.
- It only knows about a person if Android's face finder sees their face, which works best for people fairly close and looking
  roughly your way. Someone far off, turned away or in the dark can still be cut.
- In a wide view it favours variety (sky, land and water together). A quiet shot of one thing, like only clouds or only
  waves, now comes later: tap **Another idea**.
- Dense leaves, crowded rooms and full tables have no clear subject. Expect to tap **Another idea** more often there.
- Food that fills the whole photo can't be shown whole, because a frame is always smaller than the view. Step back a little.
- A big object of several colours can still be cut. Step back a little, or tap **Another idea**.
- A frame around something that moves (a playing TV, a waving flag) can be nudged a little by the movement.
- If you swing the phone away quickly the frame turns grey. Point back at the shot and it picks up again.

## For developers

- `:core` is plain Kotlin: the finder, the tracker and the recipes. `./gradlew :core:test` runs on any machine.
- `:app` is the Android part. It uses only what's built into Android, no other libraries. It needs the Android SDK;
  `.github/workflows/hiddenshot.yml` builds it on every change and publishes `HiddenShot.apk` from `main`.
