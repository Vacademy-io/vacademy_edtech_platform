# 09. The learner app

`frontend-learner-dashboard-app` follows the same rules as the admin app: shared components, tokens
instead of raw values, four states, one icon library, seven languages, works at 360px. It does not
have the admin app's look. Its values are its own, and an institute can change many of them.

The revamp of December 2026 did not touch it.

> The checker and the `ui-design-guardian` agent know which app a file belongs to. What is listed here
> is right in `frontend-learner-dashboard-app/**` and wrong in `frontend-admin-dashboard/**`.

## Tokens that only the learner app has

**Colour**

- `primary-50 … 500`. There is no `primary-600`: it draws nothing. The strongest is `primary-500`.
- `secondary-50 … 500` and `tertiary-50 … 500` (tertiary is a grey support scale).
- `--text-primary`, `--text-secondary`, `--text-muted`, `--surface`, `--surface-muted`.
- Tailwind's own colour names are the stock ones here. `bg-emerald-50` is not a house green, so do not
  use it.

**Type**

- Plus Jakarta Sans, unless the institute picked a font.
- Its own sizes: `text-h1` 30/38, `text-h2` 24/32, `text-h3` 20/28, `text-title` 18/26,
  `text-subtitle` 16/24, `text-body` 14/22. Titles are 600 or 500.
- Weights from 300 to 700.

**Corners**

- Everything comes from one value, `--radius` (8px): `rounded-sm` is 4 less, `rounded-md` 2 less,
  `rounded-lg` the value itself, `rounded-xl` 2 more, `rounded-2xl` 4 more, `rounded-3xl` 24 more.
- `rounded-full` stays round at every setting: pictures of people, pills, badges.
- Never write a fixed radius. The institute's setting for corners would pass it by.

**Breakpoints**

- `xs` (350px) and `md-tablets` (769px) on top of Tailwind's. Not in the admin app.

**The catalogue** (`src/styles/catalogue-tokens.css`)

- `--space-0 … --space-24`, sizes, the layers `--catalogue-z-dropdown` (10) to `--catalogue-z-tooltip`
  (70), and `--catalogue-transition-fast`, `-base`, `-slow`. Use them on catalogue pages and course cards.

## Looks

An institute picks a look in the admin app under **Settings → Appearance**. It is stored in
`THEME_SETTING.roles.skin`. Always read it through `resolveUiSkin()`: institutes that chose before the
move still have it in the old place, `STUDENT_DISPLAY_SETTINGS.ui.type`.

| Look | On `<html>` | What it is |
|---|---|---|
| `default` | nothing | white cards, one button in the brand colour |
| `vibrant` | `ui-vibrant` | the default with softly tinted cards |
| `play` | `ui-play ui-play-vivid` | a mascot, a big banner, cards in many colours |
| `cleanerPlay` | `ui-play` | the same screens, calmer |
| `corporate` | `ui-corporate` | raised white cards on a light grey page |
| `coaching` | `ui-corporate ui-coaching` | corporate pages with a dark header, an icon grid and plain lists |
| `fun` | `ui-fun` | a colour for every course, big round buttons |
| `neonCity` | `ui-fun ui-neon-city` | Fun at night |
| `stage` | `ui-fun ui-stage` | dance and art |
| `calm` | `ui-fun ui-calm` | yoga |
| `pulse` | `ui-fun ui-pulse` | fitness, dark |
| `clinic` | `ui-fun ui-clinic` | medical courses, in the brand colour |

- A look changes how things look. It never hides a block or a function.
- Three of them have their own prefix for a class that only they need: `corp:` (corporate and coaching),
  `coach:`, `vivid:` (Play).
- `play-*` tokens belong to Play. Do not use them elsewhere.
- A test with its own exam look takes the skin off `<html>` while it is open (`lib/app-skin.ts`).

**Page and surface.** `--canvas` is the page behind the cards, `--background` is the white of a surface.
A look that wants a tinted page sets `--canvas`. If it set `--background`, dialogs, menus and switches
would turn grey too. A page colour picked by the institute beats both.

**Adding a look**

| App | Where |
|---|---|
| learner | the type in `types/student-display-settings.ts` and `types/theme-role-settings.ts` |
| learner | `resolveUiSkin` in `utils/institute-theme-roles.ts` |
| learner | the class list and `uiSkinClasses` in `lib/app-skin.ts` |
| learner | the debug switch in `routes/__root.tsx`, the name in `lib/perf/learner-rum.ts` |
| learner | its style sheet, imported in `index.css` before `ui-axes.css` |
| admin | the same two types, `legacy-skin.ts` and `skin-previews/` in Settings → Appearance |
| admin | its name and description in `settingsThemeEditor.json`, in seven languages |

## Three settings on top of a look

Set by the institute in **Settings → Appearance**, written to `<html>` by `applyInstituteUiAxes()`
(`src/utils/institute-theme-roles.ts`). The values are in `src/styles/ui-axes.css`.

| Setting | Attribute | Values (**default**) | Moves |
|---|---|---|---|
| Corners | `data-ui-corners` | `sharp`, **`rounded`**, `pill` | `--radius` |
| Density | `data-ui-density` | `compact`, **`default`**, `comfortable` | `--ui-pad-card`, `--ui-pad-card-lg`, `--ui-pad-page`, `--ui-gap-stack`, `--ui-gap-section`, `--ui-control-h` |
| Surface | `data-ui-gradient` | `flat`, `subtle`, **`full`** | `--ui-gradient-from`, `--ui-gradient-to` |

**The defaults change nothing.** An institute that never opens the page must not see a difference. Keep
it that way when you add a value.

**A look proposes, the institute decides.** The attribute is written only when the institute picked
something, and `ui-axes.css` is imported after the looks, so its value wins. A style sheet imported
after it would overrule the institute.

**When you write a screen**

- Space: `p-card`, `p-card-lg`, `p-page`, `gap-stack`, `gap-section`, `h-control` instead of `p-4`, `p-6`,
  `p-4`, `gap-3`, `gap-6`, `h-9`. At the default density they are the same.
- Not for every gap. The 8px between an icon and its word is not density. The setting works on cards,
  buttons, inputs, dialogs and the frame of a page.
- Washes in the brand colour: `bg-app-gradient` and `bg-app-gradient-x`. They follow the brand and the
  setting; a gradient written by hand follows neither.
- The setting does not strip gradients everywhere: many carry white text, which would then stand on
  white.

**Outside these settings**: `rounded-full`, `--play-radius-badge`, and the printed report
(`.vsr` in `components/common/my-reports/report-card.css`), which has to match its PDF. The admin app
writes the settings and never draws itself with them.

## Catalogue themes

`src/styles/catalogue-themes.css`, on `data-catalogue-theme`: `default`, `ocean`, `forest`, `sunset`,
`midnight`, `rose`, `violet`, `amber`, `slate`. Corners on `data-catalogue-radius`: `sharp`, `rounded`,
`pill`. Build catalogue pages from `primary-*` and the catalogue tokens, so the theme reaches them.

## What the checker says here

| Rule | |
|---|---|
| `raw-hex-color`, `arbitrary-tailwind-value`, `banned-icon-library` | an error, as in the admin app |
| `raw-palette-family` | a warning: `bg-violet-500` and the like |
| `learner-primary-out-of-scale` | `primary-600` and up draw nothing: an error in engagement, a warning elsewhere |
| `catalogue-raw-gray` | a warning: greys and white in the catalogue keep the theme out |

The look rules (`look-…`) are for the admin app only.

## What differs, and why

| | |
|---|---|
| `tertiary`, looks, catalogue themes, the three settings | on purpose: institutes shape this app |
| `xs`, `md-tablets` | on purpose: it is used on phones more than on laptops |
| Other type sizes, no `primary-600` | grew that way. Bring them together when both apps read one file of values ([08-modernization.md](./08-modernization.md)) |
