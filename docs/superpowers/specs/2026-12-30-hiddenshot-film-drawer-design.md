# Hidden Shot: film drawer and slicker screen (design)

## Intent

The user finds the strip of filters under the picture clumsy. They want it out of the way, in a drawer, a slicker screen,
and the eight films they saw in another camera app. They picked this from three tappable concepts.

## What they get

1. **A small tab** at the right edge, just above **Find a shot**: three overlapping circles and an arrow. It never covers the picture.
2. **A side drawer** that slides over the right side of the picture. At the top two buttons, **Films** (8 new) and **Recipes**
   (the 13 there are now). Below, previews of the user's own picture, each with its name.
   - It opens on the group of the look in use.
   - Picking a look keeps it open. The tab, a tap on the picture, the phone's Back, or **Find a shot** closes it.
   - The shutter works while it's open.
3. **A calmer screen**: rounded picture; the look's name under it; words ("Close-up  Turn left", "Saved …") in a dark pill on the
   picture, only when there's something to say; **Photos** shows the last shot; **Find a shot** is an icon with a label.
4. **Eight films**: Dark, Drama, Editorial, Fresh, Low Light, Sepia, Sky, Warm. Matched by eye to a screenshot. They're our own
   numbers, not the other app's files.

## Not in this change

No change to how shots are found, followed or saved. No new permissions, no libraries, no internet. No film search, favourites or
strength slider.

## Approaches

| | Trade-off |
|---|---|
| A. Drawer from the bottom | Hides least of the picture, but covers the shutter |
| B. Drop-down from the top | Cleanest when closed, but covers half the picture and is a stretch one-handed |
| **C. Side drawer (picked)** | Big previews and a free shutter; covers a third of the picture while open |

In C the tab sat on the picture and could cover a found frame. The user asked for a smaller one near the buttons, which fixes that.

## Left to the builder

Exact spacing on odd screen sizes, and animation curves, as long as they look like the concept.
