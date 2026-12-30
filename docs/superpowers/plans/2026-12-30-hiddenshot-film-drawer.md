# Hidden Shot Film Drawer Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Move the filters from the bottom strip into a side drawer opened by a small tab, add eight films, and make the screen slicker.

**Architecture:** The films are ordinary `Recipe`s in `:core`, so the live view, previews and saved photos pick them up through `Lut`
as they are. In `:app`, `LookDrawer` replaces `RecipeStrip`, and three small views (`Pill`, `Corners`, `IconButton`) replace the words
row and the two wide buttons. The live picture sits *behind* the window, so everything new is drawn above it in the view layer.

**Tech Stack:** Kotlin 2.0.21, Android views built in code (no Compose, no androidx), JUnit 4, `smoke.sh` on an emulator in GitHub Actions.

**Spec:** `docs/superpowers/specs/2026-12-30-hiddenshot-film-drawer-design.md`

## Global Constraints

- Paths below are under `hiddenshot/`. App code is in `app/src/main/kotlin/dev/hiddenshot/app/`, core in `core/src/main/kotlin/dev/hiddenshot/core/`.
- minSdk 29, target 35. Only the CAMERA permission. No new library.
- The repo is public: no personal details, and no photos of the user's in it.
- Colours: accent `#FFC44D` (`FrameView.ACCENT`) with text `#241800` on it; page black; drawer `#E6141618`; tab and buttons `#26292C`; pill `#C70E0F10`; label text `#D5D7DA`.
- Every button is at least 48dp to the touch. Labels 13sp.
- `root.background` stays `null`: an opaque background would cover the live picture.
- Descriptions `smoke.sh` relies on stay the same: "Take a photo", "Take what's in the frame", "Save", "Find a shot", "Another idea", "Photos", "Clear", "Back".
- Work on branch `claude/admiring-cori-wtmzzx`. Merge only when the user says "merge it".
- Checks: `./gradlew :core:test :app:assembleRelease` here; `smoke.sh` runs in CI after a push (about 9 minutes).

## Review Focus

1. **A found frame that reaches the picture's corner.** Rounded corners would cut off its yellow bracket, so the corners go nearly square while a frame shows. (Task 3)
2. **Back with the drawer open.** It closes the drawer. It doesn't drop the frame, close the photo or leave the app. (Task 2)
3. **The last shot was deleted in the gallery.** Photos shows the one before it, or a plain icon. No crash. (Task 3)
4. **A short screen with large text** (1080×1920, font 1.3). All buttons stay on screen and the drawer scrolls to its last look. (Task 3)
5. **Switching Films/Recipes while previews are being made.** Previews go by recipe id, so none lands under the wrong name. (Task 2)

---

### Task 1: The eight films

**Files:**
- Modify: core `Recipe.kt`
- Test: `core/src/test/kotlin/dev/hiddenshot/core/RecipeTest.kt`

**Interfaces:**
- Produces: `Recipe.film: Boolean`; `Recipe.ALL: List<Recipe>` = the 13 recipes, then the 8 films (`ALL[0]` is still Natural).

- [ ] **Step 1: Write the failing tests** in `RecipeTest`

```kotlin
@Test fun `eight films come after the thirteen recipes`() {
    assertEquals(13, Recipe.ALL.indexOfFirst { it.film })
    assertEquals(listOf("Dark", "Drama", "Editorial", "Fresh", "Low Light", "Sepia", "Sky", "Warm"), Recipe.ALL.filter { it.film }.map { it.name })
}

/** What the film does to a mid grey: red, green, blue. */
private fun grey(name: String) = FloatArray(3).also { Recipe.ALL.first { r -> r.name == name }.develop(0.5f, 0.5f, 0.5f, it) }

@Test fun `films lean the way their names say`() {
    val warm = grey("Warm"); assertTrue(warm[0] > warm[2] + 0.2f)
    val cool = grey("Low Light"); assertTrue(cool[2] > cool[0] && cool[1] < 0.5f)
    val brown = grey("Sepia"); assertTrue(brown[0] > brown[1] && brown[1] > brown[2])
    assertTrue(grey("Dark")[1] < 0.42f)
    val o = FloatArray(3); Recipe.ALL.first { it.name == "Drama" }.develop(0.08f, 0.08f, 0.08f, o)
    assertTrue("green shadows", o[1] > o[0] && o[1] > o[2])
}
```

- [ ] **Step 2: Run** `./gradlew :core:test`. Expected: doesn't compile, "Unresolved reference: film".
- [ ] **Step 3: Implement.** Two new constructor parameters on `Recipe`: `private val mids: Triple<Float, Float, Float> = NONE` (after `highlights`) and
  `val film: Boolean = false` (last). In `develop`, with `val mid = 4 * l * (1 - l)`, add `mids.first/second/third * mid` to r/g/b next to
  the shadows and highlights. Append to `ALL` (every one with `film = true`; all numbers are Floats):

| id, name, about | values |
|---|---|
| dark, Dark, "Low-key, deep shadows." | light -0.32, contrast 0.35, colour 0.05, warmth 0.35, shadows (-0.03, -0.03, -0.03), mids (-0.025, -0.06, -0.08), vignette 0.25 |
| drama, Drama, "Hard contrast, green shadows." | light -0.08, contrast 0.85, colour 0.1, warmth 0.3, shadows (-0.045, 0.06, -0.01), highlights (0.03, 0.01, -0.06), vignette 0.18 |
| editorial, Editorial, "Rich and golden, for portraits." | light 0.08, contrast 0.3, colour 0.02, warmth 0.42, tint 0.08, mids (0.03, 0.01, -0.05), highlights (0.02, 0.01, -0.03) |
| fresh, Fresh, "Clean and airy, a hint of mint." | light 0.28, contrast 0.1, colour -0.1, fade 0.03, shadows (0.05, -0.01, 0.05), mids (0.05, 0.005, -0.02), highlights (-0.1, 0, -0.025) |
| lowlight, Low Light, "Cool and dim, for the night." | light -0.15, contrast 0.15, colour -0.25, warmth -0.12, shadows (-0.02, 0, 0.03), mids (-0.035, -0.035, -0.035), highlights (-0.1, -0.05, 0), vignette 0.1 |
| vintage, Sepia, "Clean vintage brown." | light 0.14, contrast 0.35, mono (0.4, 0.5, 0.1), mids (0.085, 0, -0.105) |
| sky, Sky, "Blue skies, warm ground." | light 0.12, contrast 0.4, colour 0.22, warmth 0.02, tint 0.08, shadows (0.04, -0.015, 0), mids (0.045, 0, -0.02), highlights (-0.12, 0.03, 0.02) |
| warm, Warm, "Glowing orange tones." | light 0.1, contrast 0.35, colour 0.15, warmth 0.45, tint 0.15, mids (0.07, 0, -0.09), highlights (0, 0, 0.05) |

  (`sepia` is taken: it's the id of Old Album, and saved settings use ids.)
- [ ] **Step 4: Run** `./gradlew :core:test`. Expected: all pass, including the old "every recipe has its own look" and "brighter stays brighter".
- [ ] **Step 5: Commit** `Hidden Shot: eight films`

### Task 2: The drawer and its tab

**Files:**
- Create: app `LookDrawer.kt`; `app/src/main/res/drawable/ic_looks.xml`, `ic_chevron.xml`
- Delete: app `RecipeStrip.kt`
- Modify: app `MainActivity.kt`; `smoke.sh`

**Interfaces:**
- Consumes: `Recipe.ALL`, `Recipe.film`, `Lut.develop`, `Img.shrunk/toArgb`.
- Produces:

```kotlin
class LookDrawer(context: Context, luts: (Recipe) -> Lut, onPick: (Recipe) -> Unit, onNeed: () -> Unit) : LinearLayout(context) {
    var onOpen: (Boolean) -> Unit             // the tab turns its arrow, the click-catcher comes and goes
    @Volatile var isOpen: Boolean; private set
    fun open(); fun close()
    fun mark(r: Recipe)
    fun develop(img: Img): Map<String, Bitmap> // any thread; only the group on show
    fun show(pictures: Map<String, Bitmap>)    // UI thread; by recipe id, others are left alone
}
```
  `onNeed` is called when previews are wanted right away: on opening and on switching groups.

- [ ] **Step 1: Write the smoke steps.** In `smoke.sh`, replace `tap "Golden Hour"; sleep 3` with the steps below; the warmth check after it stays.
  New helper: `top() { screen | sed -n 's/.*content-desc="The picture".*bounds="\[[0-9]*,\([0-9]*\)\].*/\1/p' | head -1; }`.
  In `sees` and `tap`, a pattern ending in `$` has to match the whole text: turn a trailing `$` into `"`.
  `warmth` crops `420x200+560+$((P + 82))` and `corners` crops `1080x1440+0+$P`, with `P=$(top)` read once after `shot open` (fail if empty).

```bash
tap "Films and recipes"; sleep 2; sees "Golden Hour\." || fail "it didn't open on the group in use"
tap "Films$"; sleep 2; shot films; alive films
for f in Dark Drama Editorial; do sees "$f\." || fail "no film $f in the drawer"; done
tap "Recipes"; sleep 1; tap "Golden Hour\."; sleep 2; shot recipes
adb shell input keyevent BACK; sleep 1
sees "Golden Hour\." && fail "Back didn't close the drawer"
sees "Another idea" || fail "Back dropped the frame too"
```
  These can't pass on the old screen, which has nothing called "Films and recipes", so a failing CI run isn't spent on them.

- [ ] **Step 2: Build `LookDrawer`.** 136dp wide, as tall as the picture, against its right edge, `#E6141618`.
  - Top row: two buttons 44dp high in 48dp of touch, 14dp corners, "Films" and "Recipes", widths 48:68; the chosen one accent-filled and `isSelected`.
  - Below: a vertical `ScrollView` without a bar, one column. Look = image 104×78dp (16dp corners, `CENTER_CROP`, 3dp accent ring when chosen) and name 13sp, 7dp apart; 14dp between looks. Take the rounded image with its ring from `RecipeStrip`.
  - Description of a look: `"${name}. ${about}"`, as before.
  - `open()` shows the chosen look's group, scrolls to that look and slides in over 420 ms with `PathInterpolator(.2f, .85f, .25f, 1f)`. `close()` slides out, then `GONE`, so a screen reader can't land on it.
  - `develop` uses a short side of 120 pixels (was 80; the previews are bigger).

- [ ] **Step 3: Wire it in `MainActivity`.**
  - Order in `stage`: `live`, `frame`, `allow`, a transparent click-catcher (visible only while open, description "Close films and recipes", closes the drawer), `drawer`.
  - `frame.contentDescription = "The picture"`.
  - The tab is a 66×48dp `#26292C` button with 16dp corners on its left side, at the right edge of a 48dp row between the picture and the buttons. Icon 20dp, arrow 18dp. Description "Films and recipes". Tapping opens or closes. While open: icon in the accent colour, arrow turned 180°.
  - `ic_looks`: 24 viewport, stroke 1.7, circles r 4.7 at (12, 8.5), (8.3, 14.8), (15.7, 14.8). `ic_chevron`: stroke 2.2, `M14.5,6l-6,6 6,6`.
  - `onFrame` makes previews only while `drawer.isOpen`, every 0.9 s. `onNeed` sets `stripAt = 0` (now `@Volatile`) for the live view, or develops `opened.small` straight away for an open photo.
  - `onRight()` closes the drawer first. `onBackPressed()` closes an open drawer and does nothing else.
- [ ] **Step 4: Build** `./gradlew :core:test :app:assembleRelease`. Expected: BUILD SUCCESSFUL, and `git grep RecipeStrip` finds nothing.
- [ ] **Step 5: Commit** `Hidden Shot: films and recipes in a side drawer`, push, and wait for CI. Expected: "All steps worked."; look at `films` and `recipes` in the screenshot sheet next to the concept.

### Task 3: The slicker screen

**Files:**
- Create: app `Controls.kt` (`Pill`, `Corners`, `IconButton`); `res/drawable/ic_find.xml`, `ic_close.xml`, `ic_back.xml`, `ic_photos.xml`
- Modify: app `MainActivity.kt`, `Stills.kt`; `smoke.sh`

**Interfaces:**
- Consumes: `LookDrawer.onOpen` (Task 2).
- Produces:

```kotlin
class Pill(context: Context) : TextView(context) { fun say(a: String, b: String); fun hush() }   // bold a, then b; hush fades it out
class Corners(context: Context) : View(context) { var framed: Boolean }                         // black corners over the picture
class IconButton(context: Context, strong: Boolean, act: () -> Unit) : LinearLayout(context) {
    fun set(icon: Int, label: String, about: String = label)
    var picture: Bitmap?                                                                          // shown in place of the icon
}
// in Stills
fun last(context: Context): Bitmap?                                                               // newest of the app's own saved shots
```

- [ ] **Step 1: Write the smoke steps.** At the end, before the `adb pull`:

```bash
# A short screen with large text: everything must still be there, down to the last look in the drawer.
adb shell wm size 1080x1920; adb shell settings put system font_scale 1.3
adb shell am force-stop $app; adb shell am start -W -n $app/.MainActivity; sleep 8; shot small; alive small
for b in "Photos" "Take a photo" "Find a shot" "Films and recipes"; do sees "$b" || fail "$b isn't on a short screen"; done
tap "Films and recipes"; sleep 1; tap "Films$"; sleep 1
adb shell input swipe 900 900 900 200 200; adb shell input swipe 900 900 900 200 200; sleep 1; shot small-films
sees "Warm\." || fail "the last film can't be reached"
# With every shot deleted, Photos goes back to its icon.
adb shell "rm '/sdcard/Pictures/Hidden Shot/'*.jpg"
adb shell content call --uri content://media/external/file --method scan_volume --arg external_primary >/dev/null
adb shell input keyevent HOME; sleep 1; adb shell am start -W -n $app/.MainActivity; sleep 4; shot no-shots; alive no-shots
adb shell wm size reset; adb shell settings put system font_scale 1.0
```
  Move `adb pull … shots/saved` above this block, because it deletes the emulator's test shots.

- [ ] **Step 2: Build the three views.**
  - `Pill`: `#C70E0F10`, 20dp corners, padding 16×9dp, 14sp, title white and medium, the rest `#D5D7DA`, centred, up to 3 lines, at most the picture's width less 32dp. Polite live region.
  - `Corners`: fills the four corners with black outside a rounded rectangle; 28dp, or 6dp while `framed`, over 200 ms. Never takes touches.
  - `IconButton`: 56dp square, 18dp corners, over a 13sp one-line label, 76dp wide in all; strong = accent with `#241800` icon, else `#26292C` with a 2dp `#47FFFFFF` edge. The description goes on the button. `setEnabled` passes to the label (`smoke.sh` reads it there).
  - Icons, 24 viewport, stroke 1.8, round ends: find = `M4,8V5.5A1.5,1.5 0,0 1,5.5 4H8M16,4h2.5A1.5,1.5 0,0 1,20 5.5V8M20,16v2.5a1.5,1.5 0,0 1,-1.5 1.5H16M8,20H5.5A1.5,1.5 0,0 1,4 18.5V16` plus filled `M12,8.2l1.05,2.75L15.8,12l-2.75,1.05L12,15.8l-1.05,-2.75L8.2,12l2.75,-1.05z`; close = `M6.5,6.5l11,11M17.5,6.5l-11,11`; back = `M14.5,6l-6,6 6,6`; photos = `M5,5h14v14H5zM5,16l4,-4 3,3 3,-4 4,5`.
- [ ] **Step 3: `Stills.last`.** Query `MediaStore.Images` for `RELATIVE_PATH = "Pictures/Hidden Shot/"`, newest `DATE_ADDED` first, one row, then `loadThumbnail(uri, Size(168, 168), null)`. An app may read its own pictures without a permission. Any exception, or no row, gives null.
- [ ] **Step 4: Lay out `MainActivity`.**
  - Top to bottom: picture area (weight 1, picture centred) → 48dp row with the look's name (16sp medium, centred, one line) and the tab → buttons row 118dp: left `IconButton`, shutter 82dp, right `IconButton`, 34dp from the sides. The words row is gone.
  - Order in `stage`: `live`, `frame`, `pill` (bottom centre, 16dp up; 136dp more right margin while the drawer is open), `allow`, click-catcher, `drawer`, `corners`.
  - `refresh()`: with an idea, `pill.say(title, guide)`; with an open photo and none, `pill.say("Your photo", "Pick a film, or find a shot in it.")`; else `pill.hush()`. The name row always shows `recipe.name`. `corners.framed` follows `shutter.framed`.
  - `tell()` uses the pill for 3.5 s, tappable while it holds a saved photo, as before. `choose()` no longer calls `tell`: the name and the picture show it.
  - Left: "Photos" with `Stills.last` as picture, "Clear" with close, "Back" with back. Right: label "Find a shot", or "Another" described as "Another idea".
  - Load `Stills.last` on the `work` thread in `onResume` and after each save.
- [ ] **Step 5: Build** `./gradlew :core:test :app:assembleRelease`. Expected: BUILD SUCCESSFUL.
- [ ] **Step 6: Commit** `Hidden Shot: a calmer screen`, push, wait for CI. Expected: "All steps worked.", frames still within 12 px, "Glued" still at least 100 of 150. Compare every screenshot with the concept; in `found` and `another-*` all four yellow corners must be visible.

### Task 4: Version, manual, and the app for the phone

**Files:** Modify `app/build.gradle.kts`, `README.md`

- [ ] **Step 1:** `appVersion = "2.0"`.
- [ ] **Step 2:** README: "21 looks: 13 recipes and 8 films"; the button table gets **Another** and **the tab with three circles** ("Opens the films and recipes. Tap the picture to close"); a **The films** list under the recipes.
- [ ] **Step 3:** Build the signed APK with a version code above 32. Send it with install steps and the emulator's screenshots.
- [ ] **Step 4: Commit** `Hidden Shot 2.0`, push, CI green. Then ask for a try on the phone. Don't merge until the user says "merge it".
