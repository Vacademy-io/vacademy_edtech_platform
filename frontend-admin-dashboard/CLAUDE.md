# CLAUDE.md — frontend-admin-dashboard

Guidance for Claude Code when working in this app (React + TypeScript + Tailwind + TanStack Router).

## UI work MUST follow the Vacademy design system

Whenever you build, change or review **any** UI here (pages, forms, tables, dialogs, styling), follow
[`docs/design-system/`](./docs/design-system/README.md). Since the revamp of December 2026 the app has
one look. Do not bring in a second one.

### Build it right the first time (primary rule)

1. **First** read [`10-pages.md`](./docs/design-system/10-pages.md) (how a page is put together) and
   the doc for what you are building: components, forms, tables, words.
2. **Look at a finished page of the same kind** (`10-pages.md` names one for each) and use the same
   parts in the same order.
3. **Then** write it, with the house components and tokens from the first line.

Do **not** write something rough and fix it afterwards. The checker, the edit hook and the commit gate
are a net for the rare miss, not the way of working.

**Use the `ui-design-guardian` agent** (`.claude/agents/ui-design-guardian.md`) for substantial UI work
and for reviews; for small edits apply its rules yourself.

### Non-negotiables (full detail in docs/design-system/)

- **Use the house components**, never draw your own button, input, tab, table, dialog, badge, search box
  or empty state. A page starts with `PageHeader`; numbers are one `StatStrip`; blocks are
  `SectionCard`; also `MyButton`, `MyInput`, `SelectField`, `Segmented`, `SearchField`, `FilterSelect`,
  `MyTable`, `MyPagination`, `MyDialog`, `StatusPill`, `EmptyState`, `ErrorState`, `StartCard`,
  `DropHint`. If one lacks something, add it there. (`02-components.md`)
- **One filled button on a screen**: the next thing to do. Everything else is `secondary` or `text`.
- **Tokens only**: no raw hex, no arbitrary values (`bg-[#fff]`, `text-[13px]`, `p-[7px]`), no Tailwind
  colour names (`violet-500`, `gray-600`), no inline `style` for looks. Use `neutral-*`, `primary-*`,
  `success/warning/danger/info-*`, the type classes from `text-h2` to `text-caption`, the 4px steps,
  `rounded-sm` to `rounded-2xl`. (`01-foundations.md`)
- **Colour has three jobs**: what to press, what is good or bad, what a chart shows. Nothing else.
- **No decoration**: no gradients, no frosted glass, no icons on tiles or in boxes, no coloured edges,
  no small capitals, no blue note boxes, no emoji, no sparkles or wands (`AiMark` marks what the AI
  does), no lifting or growing on hover, no duotone icons. Titles are type alone. Weights are 400, 500
  and 600.
- **Icons:** `@phosphor-icons/react` only, `regular` weight.
- **Forms:** react-hook-form + zod + `Form`/`FormField` + the shared fields. (`03-forms.md`)
- **Tables:** `MyTable` + `MyPagination`. (`04-tables-lists.md`)
- **Every screen:** loading, nothing yet, did not load, there; works at 360px; mirrored for Arabic
  (`ms-`, `pe-`, `start-`, `text-end`).
- **Every text** in the seven files under `public/locales`, in plain words. Dates, numbers and money
  come from `@/lib/formatters`. (`11-words.md`)
- **Merge classes with `cn()`** (`@/lib/utils`).
- **Scope:** do not rework screens the task is not about. Never hide or drop a function to make a page
  look cleaner.

### Self-check

Before finishing UI changes, run:
```bash
node ../scripts/design-lint.mjs <changed files>
```
Fix every error it reports. It shows only what you added: old spots are counted in
`scripts/design-lint-baseline.json` and pass. Never raise a number there to get past an error. (A
PostToolUse hook runs the checker after every edit as well.)

Then open the page and look at it at 1440px and at 360px.

## Other conventions
- API payload fields use **snake_case** (see `docs/adding-new-slide-type.md`).
- Route-local code goes in dash-prefixed folders (`-components/`, `-hooks/`, …).
- Components PascalCase; routes kebab-case; hooks `useXxx`; stores `useXxxStore`.
