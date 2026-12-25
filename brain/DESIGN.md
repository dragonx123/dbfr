# Brain design rules

Read this before changing how the web app (`web/index.html`) looks. The idea in one line: **a black, calm room with one living violet light in it.**

Some habits here come from reading other products' style guides in
[awesome-design-md](https://github.com/VoltAgent/awesome-design-md) (Linear, Raycast, Vite): one accent colour, surfaces instead of shadows, a short type scale.
The look itself is Brain's own: don't copy another product's.

## Colour

Always use the variables, never a new hex value. Every colour has a light, a dark grey and a black (AMOLED) version.

| Variable | Black theme | Light theme | For |
|---|---|---|---|
| `--bg` | `#000000` | `#f7f7f5` | the page. Black stays pure black: no tint, no background glow |
| `--panel`, `--panel-2` | `#0b0b0c`, `#151517` | `#ffffff`, `#f0f0ed` | sheets, then cards and inputs. Depth comes from these two steps |
| `--text`, `--muted` | `#e6e7ea`, `#949aa3` | `#1d1f23`, `#6b6f76` | text, then secondary text. Nothing fainter for anything you have to read |
| `--accent` | `#a884ff` | `#6d3be0` | links, the main button, focus, whatever is switched on |
| `--p1` to `--p2` | `#8250f7` to `#d38cff` | `#6d3be0` to `#b266f2` | **the living light**: the drop behind the current page, and the phone's + button. Nowhere else |
| `--danger`, `--ok` | `#e5675f`, `#5cc28a` | `#c2413b`, `#2f8f5b` | late or deleting, and done. Never decoration |
| `--f-*` | | | folder colours, for things that stand for a folder (dots, the map) |

- Violet is the only accent. No second bright colour on buttons or menus.
- Text on violet uses `--on-accent` or `--p-on`.

## Type

- Headings: Bricolage Grotesque (`--head`), weight 650, slightly tight. Everything else: the system font.
- Sizes: **12, 13, 14, 15, 16, 18, 20, 22, 28, 34, 40**, plus fluid sizes for the greeting. Body is 16. Nothing under 12.
- Sentence case. No all-caps labels.

## Shape and space

- Corners: **3** (thin bars), **6** (chips, code), **10** (rows, small buttons), **14** (buttons, inputs), **20** (cards), **28** (sheets, the dock), **99** (pills).
- Something inside a rounded box has smaller corners than the box.
- Cards have no border and no shadow, just `--panel-2`. Shadows are for things that float: sheets, the dock, menus.
- Space in steps of 4. Things you tap are at least 44 px high on a phone.

## Motion

- Something moves because you did something, or because it's alive (the shape on Today, the drop). Nothing else loops, apart from "working" signs.
- `--out` for things arriving, `--spring` for small things reacting to a tap. 150 to 300 ms; only the drop takes longer.
- Move with `transform` and `opacity`. A page is on screen within about 100 ms of a tap: never make someone wait for an animation.
- Everything still works with reduced motion turned on.

## Words

- Say what it does: "Add a task", not "Submit". Live facts beat descriptions: "3 cards ready".
- An empty page says what to do next. An error says what happened and how to fix it.

## Before you finish

Look at the page in black, grey and light, at 412 px and 1360 px wide. Nothing may scroll sideways.
`tests/test_brain.py` (`TestDesign`) checks the text sizes and corners.
