# Vacademy design system

How we build screens in `frontend-admin-dashboard` and `frontend-learner-dashboard-app`, so the
product looks and reads as if one person made it.

These pages describe the admin app as it is since the revamp of December 2026. New and changed
screens follow them. What is still old is listed in [08-modernization.md](./08-modernization.md).

> The `ui-design-guardian` agent (`.claude/agents/ui-design-guardian.md`) reads these pages too.

---

## The look in five lines

1. **A white sheet on a pale desk, with an ink rail beside it.** Greys carry almost everything.
2. **Colour has three jobs**: what to press, what is good or bad, what a chart shows.
3. **One slanted stroke** in the institute's colour marks where you are. There is no other ornament.
   Before signing in, the same strokes stand large on the ink panel.
4. **Type does the work**: titles are type alone, without icons, tiles, washes or capitals.
5. **Plain words.** The page says what is there and what to do next.

## Golden rules

1. **Start every page the same way**: `PageHeader`, then one `StatStrip` if there are numbers, then the
   work. → [10-pages.md](./10-pages.md)
2. **One filled button on a screen**: the next thing to do. → [02-components.md](./02-components.md)
3. **Use the shared component.** If it lacks something, add it there. → [02-components.md](./02-components.md)
4. **Tokens, never raw values.** No `#3b82f6`, `bg-[#fff]`, `p-[7px]`, `violet-500`, `style={{…}}`.
   → [01-foundations.md](./01-foundations.md)
5. **Four states**: loading, nothing yet, did not load, there. → [04-tables-lists.md](./04-tables-lists.md)
6. **Forms** with `react-hook-form`, `zod` and the shared fields. → [03-forms.md](./03-forms.md)
7. **Every text in seven languages, every layout mirrored for Arabic.** → [11-words.md](./11-words.md)
8. **Works at 360px.** → [05-responsive.md](./05-responsive.md)

---

## The pages

| Page | What is in it |
|---|---|
| [01-foundations.md](./01-foundations.md) | colour, type, space, shape, depth, icons |
| [02-components.md](./02-components.md) | which component for what, and how to use it |
| [03-forms.md](./03-forms.md) | forms |
| [04-tables-lists.md](./04-tables-lists.md) | tables and lists |
| [05-responsive.md](./05-responsive.md) | phones, tablets, laptops |
| [06-governance.md](./06-governance.md) | the rules the checker enforces, folders, names |
| [07-qa-checklist.md](./07-qa-checklist.md) | what to look at before merging |
| [08-modernization.md](./08-modernization.md) | what the revamp did, and what is left |
| [09-learner-app.md](./09-learner-app.md) | what is different in the learner app |
| [10-pages.md](./10-pages.md) | how a page is put together |
| [11-words.md](./11-words.md) | how we write, seven languages |

---

## Which app am I in?

The rules are shared, the values are not.

| | `frontend-admin-dashboard` | `frontend-learner-dashboard-app` |
|---|---|---|
| Values live in | `src/styles/look.css` | `src/index.css`, `src/styles/*` |
| Brand scale | `primary-50 … 900` | `primary-50 … 500` |
| Second and third scale | none | `secondary-50 … 500`, `tertiary-50 … 500` |
| Font | Plus Jakarta Sans, or the institute's | the same |
| Weights | 400, 500, 600 | 300 to 700 |
| Corners | 6, 8, 10, 12, 14 (`sm` to `2xl`) | all from one `--radius` |
| Tailwind's own colours | read the house values | stock |
| Extra breakpoints | none | `xs` (350px), `md-tablets` (769px) |
| Looks | one | 12 for the app, 9 for the catalogue |

---

## How the rules are kept

1. **While you edit with Claude Code**: `CLAUDE.md` points here, and a hook in
   `.claude/settings.json` runs `scripts/design-lint.mjs` on every file it changes.
2. **When you commit**: `.husky/pre-commit` runs the same checker on the staged files, then
   `scripts/i18n-lint.mjs` on the lines you added. An error stops the commit. It is switched on once
   per clone, by the install or with `node scripts/setup-hooks.mjs`.
3. **Old code is let through, new code is not.** `scripts/design-lint-baseline.json` holds how many
   old spots each admin file may still have. One more than that is an error; the message shows the
   lines you added.

```bash
node scripts/design-lint.mjs <files or folders>        # what the hook and the commit see
node scripts/design-lint.mjs --all <files or folders>  # the old spots too
node scripts/design-lint.mjs --update-baseline         # after a clean-up: lowers the numbers
```

Numbers in the baseline only go down. `--accept <file>` raises them, for a file that was moved or
comes in from elsewhere; use it in a commit of its own, so a reviewer sees it.

When a rule is wrong for one line, say why on that line:
`{/* design-lint-ignore: a fade over scrolling text */}`.

---

## Changing the system

- A value: change it in `src/styles/look.css`, and in [01-foundations.md](./01-foundations.md) if a
  number there moves.
- A component: change the shared one, then its lines in [02-components.md](./02-components.md).
- A rule: change it here, in `scripts/design-lint.mjs`, and in `.claude/agents/ui-design-guardian.md`.
