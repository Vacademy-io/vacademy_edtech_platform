# 06. Rules and where things go

## What the checker stops

`scripts/design-lint.mjs` runs after every edit and at every commit
([how](./README.md#how-the-rules-are-kept)).

**In both apps**

| Rule | Not | But |
|---|---|---|
| `arbitrary-tailwind-value` | `p-[7px]`, `text-[13px]`, `w-[680px]` | a token |
| `raw-hex-color` | `#3b82f6` | a colour token |
| `arbitrary-grid-template` (a warning) | `grid-cols-[1fr_auto_160px]` | fine for a real layout of columns; first try `grid-cols-2`, `flex` and `gap-*` |
| `inline-style` (a warning) | `style={{ padding: 7 }}` | a class; a width in percent that comes from data is fine |
| `banned-icon-library` | `lucide-react`, `react-icons`, `phosphor-react` | `@phosphor-icons/react` |

**In the admin app as well**

| Rule | Not | But |
|---|---|---|
| `look-stock-hue` | `bg-violet-500`, `text-gray-600`, `text-green-700` | `neutral-*`, `success-*`, `warning-*`, `danger-*`, `info-*` |
| `look-missing-shade` | `text-warning-800`, `text-h4`, `border-3` (they draw nothing) | `text-warning-700`, `text-title`, `border-2` |
| `glued-class` | `` `p-6${over ? 'bg-primary-50' : ''}` `` | a space before `${`, or `cn()` |
| `look-gradient` | `bg-gradient-to-r` | a plain surface |
| `look-glass` | `backdrop-blur` | white with a hairline; behind a dialog `bg-neutral-900/50` |
| `look-white-on-brand` | `bg-primary text-white` | `text-primary-foreground`: white cannot be read on a yellow brand |
| `look-own-label` | `rounded-md bg-neutral-100 px-1.5 text-2xs` | `StatusPill`, or its shape ([02](./02-components.md#status)) |
| `look-blue-note` | `rounded-md bg-info-50 p-3` | a grey note ([02](./02-components.md#notes)) |
| `look-weight` | `font-bold`, `font-light` | 400, `font-medium`, `font-semibold`, or a title class |
| `look-capitals` | `uppercase tracking-wide` | `text-caption text-neutral-600` |
| `look-hover-motion` | `hover:scale-105`, `hover:shadow-xl` | `hover:bg-neutral-50`, `hover:border-neutral-300` |
| `look-heavy-shadow` | `shadow-2xl` on a card | a border |
| `look-coloured-edge` | `border-l-4 border-primary-500` | a `StatusPill` or a sentence |
| `look-icon-tile` | an icon on a small coloured square | the title alone |
| `look-icon-box` | an icon alone in a small grey box | the icon alone, `size-5 text-neutral-500` |
| `look-magic-icon` | sparkles, wands, robots | `AiMark` |
| `look-duotone` | `weight="duotone"` | regular, or `fill` for a state |
| `look-emoji` | an emoji in the interface | an icon, or the word alone; `Glyph` for one that is saved with the data |
| `look-own-heading` | `<h1>` | `PageHeader`; in a block `SectionCard title` |
| `look-raw-table` | `<table>` | `MyTable` or `Table` |
| `look-own-search` | a magnifying glass laid over an input | `SearchField` |
| `look-own-date` | `.toLocaleDateString(…)`, `.toLocaleTimeString(…)` | `formatDate`, `formatTime`, `formatDateTime` from `@/lib/formatters` |

Parts with a look of their own are left out: the classroom panel, the landing pages, the website
editor's blocks and previews, the game show, printed pages and certificates.

`scripts/i18n-lint.mjs` looks only at the lines you add: `ml-`, `pr-`, `left-`, `text-right` (use
`ms-`, `pe-`, `start-`, `text-end`), `toLocaleString()` without a language, and a hard-coded
`'Asia/Kolkata'`.

## What no checker can see

- One filled button on a screen.
- A number shown once, in the strip.
- All four states of a list.
- A name for every button that is only an icon.
- Words a principal understands.

These are in the [checklist](./07-qa-checklist.md).

## Two of the same

Before you write a component, search `src/components/design-system`, `src/components/ui` and
`src/components/shared`. If two features need the same thing, it moves up into `components/`. If the
shared one almost fits, give it the missing option, with a default that changes nothing for the
others.

## Three builds, one set of parts

The classroom panel (`panel.html`) and the class page on phones (`classroom.html`) also use `MyButton`,
`MyInput`, `cn()` and the values in `look.css`. After a change to one of those, build and open both:

```
node scripts/panel/build-panel.mjs
BUILD_CLASSROOM_PAGE=1 node scripts/classroom/build-classroom-page.mjs
```

- The class page may weigh 120 KB and stands a little above that. Keep `i18next` out of the parts it
  uses: the name of one icon button once brought in 15 KB. `actionName()` works without it.
- The panel is read from across a room. Its larger type is set in `tailwind.panel.config.mjs` and
  `src/panel/panel.css`.
- Only the class page has a dark look. A new colour value needs a dark one if that page shows it.

## Classes

- Join them with `cn()` from `@/lib/utils`, never with `+`.
- In a template literal keep the space before `${`. Without it two names become one unknown word, the
  padding is gone, and neither the types nor the tests notice. The checker does (`glued-class`).
- Let Prettier sort them.
- A long list of classes used twice is a component.

## Folders

```
src/
  components/
    design-system/   the house components: use these
    ui/              the Radix primitives under them
    common/ shared/  parts used by several features
    core/            errors, not found, loading
    icons/           our own marks
  routes/            one folder per address
    <feature>/
      index.tsx
      -components/ -hooks/ -services/ -stores/ -types/ -utils/ -constants/
  lib/ hooks/ services/ stores/ utils/ types/ constants/ styles/
```

A folder that starts with a dash is not an address.

## Names

- Components `PascalCase`, hooks `useXxx`, stores `useXxxStore`, addresses `kebab-case`.
- Files of house components are lower case (`stat-strip.tsx`); elsewhere follow the folder.
- Fields sent to or received from the server keep their `snake_case`.
