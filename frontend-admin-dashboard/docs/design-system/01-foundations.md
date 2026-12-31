# 01. Foundations

Colour, type, spacing, shape and depth. The values live in one file, `src/styles/look.css`;
`tailwind.config.mjs` gives them their class names. Change a value there and the whole admin app
follows.

The page is a white sheet on a pale desk, with an ink rail beside it. Greys carry almost
everything. Colour is kept for three jobs: what to press, what is good or bad, and what a chart
shows. The one ornament is a slanted stroke in the institute's colour, and it always means "here".

> ❌ `style={{ color: '#f64c4c' }}` ❌ `className="bg-[#fff] text-[13px] p-[7px]"`
> ✅ `className="bg-card text-danger-600 p-2"`

This file is about the admin app. The learner app has its own tokens:
[09-learner-app.md](./09-learner-app.md).

---

## 1. Colour

### Which colour when

| What you are drawing | Use |
|---|---|
| Text people read | `text-neutral-900` for titles and numbers, `text-neutral-800` for values and labels, `text-neutral-600` for descriptions |
| Small print | `text-neutral-500` at the lightest. 400 on white has a contrast of 2.35 to 1, too pale to read: 300 and 400 are for borders and for icons beside a word |
| The one main button | `<MyButton buttonType="primary">` |
| A link or a text button | `text-primary-600` |
| Something picked | `border-primary-300 bg-primary-50 text-primary-700` for a chip; `border-primary-500 ring-1 ring-inset ring-primary-500` for a card |
| A bar, a meter, a stroke in the brand | `bg-mark` |
| Good, attention, bad | `success`, `warning`, `danger`, and only when it means that |
| Series in a chart | `CHART` and `chartColor(n)` from `charts/chart-kit` |

Most numbers are plain ink. "54 overdue" is red because it is bad news; "162 contacts" is not
green because it is a nice number.

### The institute's colour

`primary-50 … primary-900` is built from the colour the institute saved
(`src/providers/theme/theme-provider.tsx`). Never assume it is orange: it may be black, yellow or
pale pink.

- `bg-primary` and `bg-primary-500` are a touch deeper than the saved colour, so white text on
  them can be read.
- `bg-mark`, `border-primary-500` and `ring-primary-500` are the exact saved colour. Use them where
  no text sits on top.
- `text-primary-400`, `text-primary-500` and `text-primary-600` all give the readable ink of the
  brand.
- Words and icons on the institute's colour are `text-primary-foreground`, never `text-white`: on a
  yellow or pale brand that token is dark. The hover colour is `hover:bg-primary-solid-hover`.
- Nothing readable goes on `bg-primary-300` or lighter except dark ink.

### Meaning

`danger`, `success`, `warning`, `info`, each from 50 to 700.

- Tint and text: `bg-danger-50 text-danger-700`.
- Text on white: 600 or 700.
- 500 is for fills and dots. As text it turns into 600 by itself.
- There is no 800 or 900 in these four families; such a class draws nothing.

### Other Tailwind colours

`bg-emerald-50` and `bg-green-50` are the same house green, `text-gray-500` and
`text-neutral-500` the same ink, `purple` and `violet` the same plum. That keeps old pages in
tune. In new code write `neutral-*` and the four meanings. Teal, sky, plum, berry and orange are
for telling categories apart in charts, not for decoration.

Previews of the learner site (website editor, page previews) sit inside
`data-learner-true` or `data-catalogue-theme`. In there the stock Tailwind values are back
(`src/styles/learner-true.css`), because the preview must show what the learner will see.

### Surfaces

| Token | Use |
|---|---|
| `bg-background` | the sheet a page stands on |
| `bg-desk` | what is around the sheet |
| `bg-card` | a card, a table, a strip of numbers |
| `bg-popover` | menus and popovers |
| `bg-neutral-50` | a quiet band: a toolbar inside a card, a hovered row |
| `border-neutral-200` | the frame of a card |
| `border-neutral-100`, `divide-neutral-100` | the line between two rows |
| `border-input` | the frame of a control |

### No gradients

No coloured washes behind headings, icons or cards, and no glow. A gradient is allowed when it is
data: a colour picker, a heat scale, a fade over text that scrolls.

### No frosted glass

No `backdrop-blur`, no half-see-through panels. A window is white with a hairline; what lies behind
it is `bg-neutral-900/50`.

---

## 2. Type

**Font:** Plus Jakarta Sans, with Open Sans and Noto Sans behind it. An institute can save its own
font; it then replaces the house font everywhere through `--app-font-family`. Never name a font in
a component.

| Class | Size / line | Weight | Use |
|---|---|---|---|
| `text-display` | 40 / 46 | 600 | the one big number a dashboard opens with, at most once |
| `text-h1` | 26 / 34 | 600 | rarely; a report's cover |
| `text-h2` | 22 / 30 | 600 | the page title (`PageHeader` sets it) and the numbers in a strip |
| `text-h3` | 18 / 26 | 600 | a dialog title, small strip numbers |
| `text-title` | 16 / 24 | 600 | the title of a card or a section |
| `text-subtitle` | 15 / 23 | 400 | a lead sentence |
| `text-body` | 14 / 22 | 400 | everything else |
| `text-nav` | 13 / 18 | 500 | menu lines |
| `text-caption` | 12 / 18 | 400 | labels over numbers, hints, table headings |
| `text-2xs` | 11 / 15 | 400 | chart axes, a count on a small badge |

Titles carry their own weight and tracking, so `text-title` needs no `font-semibold` beside it.
Tailwind's names sit on the same scale (`text-sm` is 14, `text-xl` is 18, `text-2xl` is 22).

- Three weights: 400, 500 (`font-medium`) and 600 (`font-semibold`). Nothing thinner, nothing
  heavier: no `font-light`, no `font-bold`.
- Labels are written like a sentence: "Waiting for approval". No capitals, no wide tracking.
- Numbers in a column: `tabular-nums` (table cells have it already).
- Sizes under 11 are never needed.

---

## 3. Space

Tailwind's 4px steps. No values in square brackets.

| Where | Use |
|---|---|
| Page margin | none: the layout sets it. Do not add `p-*` around a page |
| Between the parts of a page | `gap-5` |
| Between controls in a row | `gap-2` |
| Between fields in a form | `gap-4` |
| Inside a card | `SectionCard` sets it (16, from tablets up 20 at the sides) |
| Icon and word | the button, menu item, tab and chip set it. No `me-2` on the icon |

Use `flex` or `grid` with `gap-*`. Never a margin to make up for a missing gap.

---

## 4. Shape

| Class | Value | Use |
|---|---|---|
| `rounded-xs` | 4 | a tick box (rounder reads as "choose one") |
| `rounded-sm` | 6 | a small mark |
| `rounded-md` | 8 | buttons, inputs, menu items |
| `rounded-lg` | 10 | option cards, menus, inner blocks |
| `rounded-xl` | 12 | cards, tables, strips, dialogs |
| `rounded-2xl` | 14 | a frame around one of those, such as a phone preview |
| `rounded-full` | | people, dots, meters |

A block inside a block has the smaller corner. Do not put a frame inside a frame: a table in a
card runs to the card's edges (`SectionCard flush`).

---

## 5. Depth

Things that lie on the page have a border and no shadow. Things that float have a shadow.

| Class | Use |
|---|---|
| `shadow-button` | filled buttons, the white part of a switch |
| `shadow-md` | tooltips, something being dragged |
| `shadow-lg` | menus, popovers |
| `shadow-xl` | dialogs |
| `shadow-line` | a hairline shared by neighbours in a grid |
| `shadow-baseline` | the line under a row of tabs |

Nothing lifts, grows or tilts on hover. A clickable row turns `bg-neutral-50`; a clickable card
gets `border-neutral-300`.

---

## 6. Icons and marks

- `@phosphor-icons/react` only, `regular` weight. `fill` marks a state (the open menu item, a
  starred row), `bold` only at 14px and under. No `duotone`.
- An icon earns its place when it says something faster than the word: search, close, a file kind,
  a channel. A title needs none, and no icon stands on a coloured tile.
- `AiMark` marks work the AI does. No sparkle, no magic wand, no robot.
- No emoji in the interface, and no typed ✓, ✕ or → where an icon belongs. People may type them; we
  do not.

---

## 7. Layers

| Layer | z |
|---|---|
| content | 0 |
| dropdown | 10 |
| sticky bar | 20 |
| fixed header | 30 |
| behind a dialog | 40 |
| dialog | 50 |
| popover over a dialog | `z-popover-above-modal` |

Radix sets these for dialogs, menus and tooltips. Do not write your own.

---

## Quick reference

| ❌ | ✅ |
|---|---|
| `bg-[#FFA500]` | `bg-warning-500` |
| `text-gray-400` on a sentence | `text-neutral-600` |
| `text-[13px]` | `text-caption` or `text-body` |
| `text-xs font-bold uppercase tracking-wide` | `text-caption text-neutral-600` |
| `bg-gradient-to-r from-violet-500 to-pink-500` | `bg-card border border-neutral-200` |
| `hover:scale-105 hover:shadow-xl` | `hover:bg-neutral-50` |
| `z-[9999]` | the Radix component |
| `className={'a ' + cond}` | `className={cn('a', cond && 'b')}` |
