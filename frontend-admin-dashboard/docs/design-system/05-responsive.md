# 05. Phones, tablets, laptops

Every screen must work on **mobile, tablet, desktop**. Build mobile-first, then layer breakpoints.

## Breakpoints

| Token | Min width | Notes |
|---|---|---|
| (base) | 0 | mobile-first default |
| `sm` | 640px | large phones |
| `md` | 768px | tablets |
| `lg` | 1024px | small laptops |
| `xl` | 1280px | desktops |
| `2xl` | 1400px | wide (container max) |

Learner app adds `xs` (350px) and `md-tablets` (769px) — use them only there
([09-learner-app.md](./09-learner-app.md)).

## Rules

- **Mobile-first**: write base styles for mobile, add `sm:`/`md:`/`lg:` to scale up. Don't write
  desktop-first with `max-*` overrides.
- **No fixed pixel widths** that break small screens. Use `w-full`, `max-w-*`, `flex-1`, grid `minmax`.
  No `w-[680px]` on containers.
- **Layout via flex/grid + `gap-*`**, with responsive columns:
  `grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-3 gap-4`. Don't fake gaps with margins.
- **Tables on mobile**: allow horizontal scroll within a container (`overflow-x-auto`) or switch to a
  card/stacked layout — never let a table break the page width.
- **Dialogs/sheets on mobile**: full-width with safe padding; `Sheet` (bottom/side) is often better
  than a centered modal on small screens.
- **Touch targets**: buttons and fields are 36px high with space around them. `small` (28px) is
  for side actions inside a card or a row, never for the main thing to tap on a phone.
- **Type does not scale with the screen.** A page title is 22px everywhere (`PageHeader`); it wraps.
- **The page margin** comes from `LayoutContainer` and changes by itself. Add none of your own.
- **A page title is never cut off.** On a phone it takes two lines, and the buttons go under it.
- **A page without `LayoutContainer`** (the presentation editor) leaves room for the guides strip at
  the right itself: `useAssistDockVisible()` from `@/components/assist-dock/visibility`, then
  `md:pe-14`.
- **Presenting**: the bars around a slide share `common/slides/components/stage.ts`. The top bar is
  one row on a laptop and two on a phone; what lies under it starts at `STAGE_TOP`.
- **Filter rows wrap.** The search field takes the first line on a phone, the filters follow.
- **The assistant button** sits in the bottom corner. The layout leaves room under the page; a bar
  you pin to the bottom has to leave room too.

## Common bugs to prevent

- Horizontal overflow (a child wider than the viewport) — wrap wide content, use `min-w-0` on flex
  children that contain truncating text.
- Uneven spacing between breakpoints — use the same `gap-*` token, just change column count.
- Misaligned cards — equal heights via grid; don't pad individual cards to match.
- Sticky headers/sidebars overlapping content — respect the z-index scale
  ([01-foundations.md](./01-foundations.md)).

## Checklist (per screen)

- [ ] Works at 360px wide with no horizontal scroll (except intentional table scroll).
- [ ] Works at 768px (tablet) and ≥1280px (desktop).
- [ ] The main action can be reached and is not `small`.
- [ ] No arbitrary fixed widths; layout uses grid/flex + `gap-*`.
- [ ] In Arabic the page mirrors: nothing uses `ml-`, `pr-`, `left-`, `text-right`.
- [ ] Tables scroll or restack; dialogs fit mobile.
