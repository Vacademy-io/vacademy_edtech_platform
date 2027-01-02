# 02. Components

Use the shared component before you write markup. If it cannot do what you need, add the option
there, so every page gets it. Paths are inside `frontend-admin-dashboard/src`.

---

## What to use

### The page

| Need | Use | From |
|---|---|---|
| Name of the page, one sentence, its buttons | `PageHeader` | `@/components/design-system/page-header` |
| A titled block | `SectionCard` | `@/components/design-system/section-card` |
| The numbers at the top | `StatStrip`, `Stat`, `StatStripSkeleton` | `@/components/design-system/stat-strip` |
| What needs attention now, in words | `Highlights` | `@/components/design-system/highlights` |
| Nothing to show: on the page itself, inside a card or window | `EmptyState`, `EmptyState compact` | `@/components/design-system/empty-state` |
| It did not load | `ErrorState` | `@/components/design-system/empty-state` |
| A page with one thing to say: wrong address, no connection | `FullPageNotice` | `@/components/core/full-page-notice` |
| A page before signing in | `SignInFrame` ([10-pages.md](./10-pages.md)) | `@/routes/login/-components/LoginPages/layout/sign-in-frame` |
| Where someone is in a job with several parts | `Steps steps={wizardSteps(labels, current)}` | `@/components/design-system/steps` |
| The quiet link in a card's title row | `CardLink` | `@/components/design-system/card-link` |

### Doing something

| Need | Use | From |
|---|---|---|
| Button | `MyButton` | `@/components/design-system/button` |
| Text field | `MyInput` | `@/components/design-system/input` |
| One choice in a form | `SelectField` | `@/components/design-system/select-field` |
| Several choices in a form | `MultiSelectField` | `@/components/design-system/multi-select-field` |
| A long list of choices | `SearchableSelect` | `@/components/design-system/searchable-select` |
| The same, searched on the server | `AsyncSearchableSelect` | `@/components/design-system/async-searchable-select` |
| Two to five short choices | `Segmented` | `@/components/design-system/segmented` |
| Options that need a sentence each | `ChoiceCard` | `@/components/design-system/choice-card` |
| Ways to start: write it, upload it, copy one | `StartCard` | `@/components/design-system/start-card` |
| A month | `MonthPicker` | `@/components/design-system/month-picker` |
| From when to when | `DateRangeFilter` | `@/components/design-system/date-range-filter` |
| A phone number: in a form, elsewhere | `PhoneInputField`, `PhoneNumberInput` | `@/components/design-system/phone-input-field`, `…/phone-number-input` |
| Menu of actions | `DropdownMenu` | `@/components/ui/dropdown-menu` |
| Dialog | `MyDialog` | `@/components/design-system/dialog` |
| "Are you sure?" | `AlertDialog` | `@/components/ui/alert-dialog` |
| Panel from the side | `Sheet` | `@/components/ui/sheet` |
| The inside of an area to drop a file on | `DropHint` | `@/components/design-system/drop-hint` |
| Cut a picture to shape before it is saved | `ImageCropperDialog` | `@/components/design-system/image-cropper-dialog` |
| Tick box, round choice, on/off | `Checkbox`, `RadioGroup`, `Switch` | `@/components/ui/*` |

### Lists

| Need | Use | From |
|---|---|---|
| Table with paging, sorting, picking | `MyTable` | `@/components/design-system/table` |
| Small or special table | `Table`, `TableRow`, `TableCell` … | `@/components/ui/table` |
| Pages of a list | `MyPagination` | `@/components/design-system/pagination` |
| Search above a list | `SearchField` | `@/components/design-system/search-field` |
| Filter by one thing | `FilterSelect` | `@/components/design-system/filter-select` |
| Filter by several at once | `MultiSelectFilter` | `@/components/shared/leads/multi-select-filter` |
| Your own filter menu | `FilterTrigger` as its button, `OptionTick` in front of each choice | `@/components/design-system/filter-trigger`, `…/option-tick` |
| Counts that filter the list | `QuickViews` | `@/components/shared/crm-enhance` |
| State of a record | `StatusPill` | `@/components/design-system/status-chips` |
| An amount in a table, with the paise | `MoneyCell` | `@/components/design-system/money-cell` |
| A person without a photo | `Initials` | `@/components/design-system/initials` |

### Showing amounts

| Need | Use | From |
|---|---|---|
| Name, bar, number | `BarRow` | `@/components/design-system/bar-row` |
| How much of it | `Meter` | `@/components/design-system/meter` |
| What a whole is made of | `SplitBar` | `@/components/design-system/split-bar` |
| How a number moved, tiny | `Sparkline` | `@/components/design-system/sparkline` |
| Lines over time | `TrendChart`, `TrendLegend` | `@/components/design-system/charts/trend-chart` |
| Any other chart | `CHART`, `chartColor`, `chartAxis`, `ChartTooltip`, `ChartLegend` | `@/components/design-system/charts/chart-kit` |

### Small things

| Need | Use | From |
|---|---|---|
| Work done by the AI | `AiMark` | `@/components/design-system/ai-mark` |
| An emoji that is saved with the data, drawn as an icon | `Glyph` | `@/components/design-system/glyph` |
| Explain a number or a word | `InfoTip` | `@/components/design-system/info-tip` |
| The name of a button that is only an icon | `actionName('delete')` | `@/lib/action-names` |
| Text from an editor or the AI, with its paragraphs and lists | the class `prose` | `src/index.css` |
| Link from a "path?query" string | `HrefLink` | `@/components/design-system/href-link` |
| Short message after an action | `toast` | `sonner` |
| Merge class names | `cn` | `@/lib/utils` |
| Dates, numbers, money, codes as words | `formatDate`, `formatNumber`, `formatCurrency`, `codeToWords` … | `@/lib/formatters` |

Not for new code: `@/components/ui/button` on its own, `StatusChip` (it draws `StatusPill`),
`MyDropdown` (use `DropdownMenu` for actions, `SelectField` for a value) and `CustomInput` (use
`MyInput`). They have the house look, so there is no hurry to replace them.

---

## Buttons

```tsx
<MyButton buttonType="primary" onAsyncClick={save} loadingText="Saving…">Save</MyButton>
<MyButton buttonType="secondary" onClick={close}>Cancel</MyButton>
<MyButton buttonType="text" onClick={reset}>Reset</MyButton>
<MyButton buttonType="secondary" layoutVariant="icon" title={actionName('edit')}><PencilSimple size={16} /></MyButton>
<MyButton asChild buttonType="secondary"><Link to="/audience-manager/list">Lead lists</Link></MyButton>
```

- **One filled button on a screen**: the next thing a person should do. Everything else is
  `secondary`, or `text` inside content.
- Heights: `medium` and `large` are both 36, as high as inputs and filters, so a row lines up;
  `large` is only wider. `small` is 28. Sign-in and sign-up ask for `h-10 px-5` themselves.
- The button spaces its icon and word itself. No `me-2` on the icon, no `gap-*` on the button.
- A button that is only an icon has a `title`, from `actionName(…)`: people see it when they rest the
  pointer on it, a screen reader says it, and it exists in all seven languages. The handle that moves
  a row (`SortableDragHandle`) brings its own.
- Rare or dangerous actions go into a ⋮ menu. Deleting asks first, in an `AlertDialog` that names
  what will be lost.
- Say what happens: "Send to 24 students", not "Submit". The same verb in the button, the question
  and the message afterwards.

---

## Choosing one of a few

| Situation | Use |
|---|---|
| The parts of a page | `TabsList variant="line"` |
| A short choice inside a block or toolbar | `Segmented` |
| Each option needs a sentence | `ChoiceCard` |
| Counts that also filter the list, and no other row of tabs | `QuickViews look="tabs"` |
| More than five options | a select |

- Page tabs have words, no icons. A count goes in `TabCount`: a plain number, never a badge.
- Never two rows of tabs. The second level is `Segmented`.
- `ChipToggleGroup` draws `Segmented`; write `Segmented` in new code.
- `Segmented` as an answer in a form gets `asRadio`; as tabs over a part of the page, `asTabs`. Its name
  comes from `label`, or from `labelledBy` when the text already stands above it. With no `value`
  nothing is picked yet.
- The picked one is white on grey or underlined, never filled with the institute's colour. That
  colour means "press this".

---

## Numbers

```tsx
<StatStrip columns={4}>
    <Stat label="Overdue" value={54} tone="danger" hint="past their due time" href="/follow-ups?due=overdue" />
    <Stat label="Due today" value={0} />
    <Stat label="Not contacted yet" value={90} hint="new since 2 Dec" />
    <Stat label="Converted" value={6} delta={percentDelta(12)} />
</StatStrip>
```

- One strip on a page, not a row of cards. No icons, no coloured tiles.
- `tone` only when the number is good or bad news. A zero is never coloured.
- A number that is already shown big is not repeated in a card below.
- `hint` says what it is out of or compared with. A number that needs a longer explanation gets
  `info`.
- While loading: `StatStripSkeleton`, so the page does not jump.

---

## Blocks

```tsx
<SectionCard title="Transactions" description="Payments received this year" actions={<CardLink href="/fees">View all</CardLink>} flush>
    <MyTable … />
</SectionCard>
```

- Use a card for things that belong together. A page is not a pile of cards: a list or a toolbar
  stands on the sheet by itself.
- The title is type alone. No icon in front, no coloured header, no coloured edge at the left.
- `flush` when the content is a table, a strip or a list of rows. Those drop their own frame.
- Never a card in a card. Inside a card, separate things with space or a hairline.

---

## Status

`StatusPill` with a `tone` and a word. Use it when the state is what people look for: "Failed",
"Waiting for approval". If nearly every row says the same thing ("Active"), write it as grey text
and keep the pill for the exceptions.

Codes from the server never reach the screen. `codeToWords('PENDING_APPROVAL')` gives "Pending
approval"; a proper label from the text files is better. For a list of setting names, which may be
written `recentNotifications`, use `codeWords` from `@/lib/code-words`.

Labels, tags and initials are grey. A colour per tag, per role or per person says nothing.

Every other small label has the shape of the pill, without the dot:

```tsx
<span className="rounded-full bg-neutral-100 px-2 py-0.5 text-caption font-medium text-neutral-700">Draft</span>
```

A name or code to be typed exactly as it stands: `<code className="rounded-sm bg-neutral-100 px-1 py-0.5 text-caption">`.

---

## Notes

A sentence that explains something stands in a grey box, never a blue one:

```tsx
<div className="rounded-lg border border-neutral-200 bg-neutral-50 p-3 text-caption text-neutral-700">
    Learners see the marks once the results are out.
</div>
```

Yellow and red are for what went wrong or is about to. A page with three notes has two too many: put
the words beside the field they explain.

---

## Dialogs

`MyDialog` for a form or a detail, `AlertDialog` for a question, `Sheet` for something read beside
the page. Title at the top, buttons at the bottom right: `Cancel`, then the main one. A dialog
never opens another dialog of the same size.

The title bar is white with a hairline under it. Its title is `DialogTitle` (or `heading` of
`MyDialog`) without a size, a colour or an icon of its own.

The buttons of a dialog are 8px apart, and the shared footer sets that. Do not add a `gap-*` or
`space-x-*` to `DialogFooter`.

---

## Steps and numbered lists

- Every job in several parts shows the same line, `Steps`. Do not draw your own circles and lines.
- The number of a step, a question or a rule is a plain number in grey, not a coloured disc.
- The name of the part someone is in stands above it as one heading (`text-h3`).

---

## A place to drop or add something

A dashed frame means one thing only: drop a file here, or add the next one here. Anything else has a
plain border.

```tsx
<div {...getRootProps()} className="cursor-pointer rounded-lg border border-dashed border-neutral-300">
    <input {...getInputProps()} />
    <DropHint hint="PDF or Word, up to 20 MB" file={file && { name: file.name, size: '2.4 MB' }}>
        Drop the question paper here, or click to choose
    </DropHint>
</div>
```

---

## Charts

1. Is it a chart at all? One number is a `Stat`. A ranking is a list of `BarRow`.
2. One axis. Two things measured differently are two charts.
3. One series: `CHART.brand`. Compared with a result or an earlier period: `CHART.ink`,
   `CHART.previous`. Several kinds: `chartColor(0)`, `chartColor(1)` … in that order.
4. `CHART.good`, `CHART.warning`, `CHART.bad` only when it means that.
5. Spread `chartAxis`, `chartGrid` and `chartMargin`; use `ChartTooltip` and, from two series on,
   `ChartLegend`. No gradient under a line, no animation on load.
6. The colour of a thing stays with the thing when a filter hides its neighbours.

---

## Before you add a component

It needs: every size and state (hover, focus, pressed, disabled, loading, wrong), a keyboard path,
a name for screen readers, mirrored layout in Arabic (`ms-`, `pe-`, `start-`), and one real page
that uses it. Then add it to the tables above.
