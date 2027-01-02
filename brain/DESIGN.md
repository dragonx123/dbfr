---
version: alpha
name: Brain
description: A black, calm room with one living violet light in it. The black theme is the reference; light and grey are in the Colour table.
colors:
  primary: "#a884ff"
  on-primary: "#14052e"
  primary-soft: "#241a40"
  light-start: "#8250f7"
  light-end: "#d38cff"
  canvas: "#000000"
  surface-1: "#0b0b0c"
  surface-2: "#151517"
  hairline: "#232326"
  ink: "#e6e7ea"
  ink-muted: "#949aa3"
  danger: "#f0837b"
  ok: "#5cc28a"
typography:
  display: { fontFamily: "Bricolage Grotesque", fontSize: 40px, fontWeight: 650, lineHeight: 1.1 }
  title: { fontFamily: "Bricolage Grotesque", fontSize: 28px, fontWeight: 650, lineHeight: 1.2 }
  body: { fontFamily: "system-ui", fontSize: 16px, fontWeight: 400, lineHeight: 1.6 }
  button: { fontFamily: "system-ui", fontSize: 15px, fontWeight: 500, lineHeight: 1.3 }
  caption: { fontFamily: "system-ui", fontSize: 13px, fontWeight: 400, lineHeight: 1.4 }
rounded: { hair: 3px, xs: 6px, sm: 10px, md: 14px, lg: 20px, xl: 28px, pill: 99px }
spacing: { xs: 4px, sm: 8px, md: 12px, lg: 16px, xl: 20px, xxl: 32px }
components:
  page: { backgroundColor: "{colors.canvas}", textColor: "{colors.ink}", typography: "{typography.body}" }
  button-primary: { backgroundColor: "{colors.primary}", textColor: "{colors.on-primary}", typography: "{typography.button}", rounded: "{rounded.md}", padding: 8px 14px }
  button: { backgroundColor: "{colors.surface-1}", textColor: "{colors.ink}", typography: "{typography.button}", rounded: "{rounded.md}", padding: 8px 14px }
  button-danger: { backgroundColor: "{colors.surface-1}", textColor: "{colors.danger}", rounded: "{rounded.md}" }
  card: { backgroundColor: "{colors.surface-2}", textColor: "{colors.ink}", rounded: "{rounded.lg}", padding: 18px 20px }
  card-note: { backgroundColor: "{colors.surface-2}", textColor: "{colors.ink-muted}", typography: "{typography.caption}" }
  chip-on: { backgroundColor: "{colors.primary-soft}", textColor: "{colors.primary}", rounded: "{rounded.pill}" }
  tick-done: { backgroundColor: "{colors.ok}", textColor: "{colors.canvas}", rounded: "{rounded.xs}" }
  drop: { backgroundColor: "{colors.light-start}", textColor: "{colors.on-primary}", rounded: "{rounded.pill}" }
  drop-end: { backgroundColor: "{colors.light-end}", textColor: "{colors.on-primary}" }
  divider: { backgroundColor: "{colors.hairline}" }
---

# Brain design rules

Read this before changing how the web app (`web/index.html`) looks. The idea in one line: **a black, calm room with one living violet light in it.**

The format follows [awesome-design-md](https://github.com/VoltAgent/awesome-design-md), and some habits come from its guides to Linear, Raycast, Framer and
Spotify: one accent colour, surfaces instead of shadows, a short type scale. The look itself is Brain's own: don't copy another product's.

## Colour

Always use the variables, never a new hex value. Every colour has a light, a dark grey and a black (AMOLED) version.

| Variable | Black theme | Light theme | For |
|---|---|---|---|
| `--bg` | `#000000` | `#f7f7f5` | the page. Black stays pure black: no tint, no background glow |
| `--panel`, `--panel-2` | `#0b0b0c`, `#151517` | `#ffffff`, `#f0f0ed` | sheets, then cards and inputs. Depth comes from these two steps |
| `--text`, `--muted` | `#e6e7ea`, `#949aa3` | `#1d1f23`, `#60646b` | text, then secondary text. Nothing fainter for anything you have to read |
| `--accent` | `#a884ff` | `#6d3be0` | links, the main button, focus, whatever is switched on |
| `--p1` to `--p2` | `#8250f7` to `#d38cff` | `#6d3be0` to `#b266f2` | **the living light**: the drop behind the current page, and the phone's + button. Nowhere else |
| `--danger`, `--ok` | `#f0837b`, `#5cc28a` | `#b23530`, `#2f8f5b` | late or deleting, and done. Never decoration |
| `--f-*` | | | folder colours, for things that stand for a folder (dots, the map) |

- Violet is the only accent. No second bright colour on buttons or menus.
- Text on violet uses `--on-accent` or `--p-on`, never plain white in the dark themes.
- Every text has a contrast of at least 4.5 to 1 with what's behind it, small grey text included.

## Type

- Headings: Bricolage Grotesque (`--head`), weight 650, slightly tight. Everything else: the system font.
- Sizes: **12, 13, 14, 15, 16, 18, 20, 22, 28, 34, 40**, plus fluid sizes for the greeting. Body is 16. Nothing under 12.
- Sentence case. No all-caps labels.

## Shape and space

- Corners: **3** (thin bars), **6** (chips, code), **10** (rows, small buttons), **14** (buttons, inputs), **20** (cards), **28** (sheets, the dock), **99** (pills).
- Something inside a rounded box has smaller corners than the box.
- Space in steps of 4.

## Depth

| Level | How | For |
|---|---|---|
| 0 | `--bg`, flat | the page |
| 1 | `--panel-2`, no border, and in dark a faint light line along the top (`--edge`) | cards |
| 2 | `--bg` again, sunk into the card | inputs and plain buttons inside a card |
| 3 | `--panel`, `--border` and `--shadow` | things that float: sheets, menus, the dock |

## Parts

- **Main button** (`.btn.primary`): solid `--accent`. One per screen, for the thing you most likely came to do.
- **Other buttons** (`.btn`): quiet surface. **Text buttons** (`.btn.ghost`): for the least important action. Deleting is red text, never a red block.
- **States:** hover brightens, a tap shrinks it to 96%, the keyboard gets a 2 px violet ring, off is faded. A button that is working says so.
- **Inputs:** no border until focused, then a violet border with a soft ring.
- **Lists:** rows with space between them, not a card per row. Buttons for a row sit on its right, or below it on a phone.
- **Chips** (`.chip`, `.due`): small pills for facts such as a date. Not for buttons.

## Icons

- One set: [Phosphor](https://phosphoricons.com) duotone (MIT). A line in the colour of the words over a soft violet shape; on violet the soft shape follows the words.
- Write the emoji in the code as before: `drawIcons` turns it into the icon. A new emoji needs a line in `DRAWN` and its `<symbol>` at the top of the page (a test checks).
- The Obsidian plugin has its own copy of the ones it uses (`ART` in `obsidian/main.js`), with the theme's accent colour.
- What the user or the AI wrote keeps its emoji. Green and red icons only for fine and wrong.
- A button with only an icon needs a `title`. In a drop-down list the emoji is left out, so the words must be enough.

## Phones

- 900 px and narrower: the side menu slides in, and the dock appears at the bottom. 600 px and narrower: one column.
- Everything you tap has a 44 px target. A button that looks smaller gets an invisible larger area (`.btn.small`).
- The keyboard and the dock never cover the thing being typed in.

## Motion

- Something moves because you did something, or because it's alive (the shape on Today and its small versions in Appearance, which now and then make a move: spin up, come apart, a tornado, shockwaves, a glitch, falling like sand. Every move ends where it began; and the one in Brain Chat, which shows what the AI is doing: thinking, looking things up, writing or idle, the drop). Nothing else loops, apart from "working" signs.
- `--out` for things arriving, `--spring` for small things reacting to a tap. 150 to 300 ms; only the drop takes longer.
- Move with `transform` and `opacity`. A page is on screen within about 100 ms of a tap: never make someone wait for an animation.
- Everything still works with reduced motion turned on. Ask `still()` in code and `[data-motion="off"]` in CSS, never the media query: people can choose for themselves in Appearance (On is the default; Match device follows the phone or PC).

## Words

- Say what it does: "Add a task", not "Submit". Live facts beat descriptions: "3 cards ready".
- An empty page says what to do next. An error says what happened and how to fix it.

## Do and don't

| Do | Don't |
|---|---|
| Let black space separate things | Add boxes, lines or background glows to separate them |
| Use violet for one thing per area | Fill sections or cards with violet |
| Show hierarchy with size and `--muted` | Use more colours or bolder text for it |
| Reuse a part from this file | Invent a second kind of button or card |
| Show a few designs before a big visual change | Swap the look without asking |

## Before you finish

Look at the page in black, grey and light, at 412 px and 1360 px wide. Nothing may scroll sideways.
`tests/test_brain.py` (`TestDesign`) checks the text sizes, corners and contrast, and that the colours at the top of this file match the app.
`npx @google/design.md lint DESIGN.md` checks the format of this file.
