# 04. Tables and lists

People come to a list to find something, compare a few things, or work through it. Everything here
serves one of those three.

## The order on the page

1. `PageHeader`: name, one sentence, buttons for the whole page.
2. `StatStrip`, if there are numbers worth a look.
3. **Search first, then the filters, then the tools for the table** (columns, export), in one row
   that wraps.
4. How many there are, when a filter is on: "24 of 162 contacts".
5. The table.
6. `MyPagination`.

All of it stands on the sheet. No card around the search row, no card around the table.

```tsx
<div className="flex flex-wrap items-center gap-2">
    <SearchField value={q} onChange={(e) => setQ(e.target.value)} onClear={() => setQ('')} placeholder="Search by name or phone" />
    <FilterSelect label="Status" value={status} onChange={setStatus} options={statuses} />
    <MultiSelectFilter label="Course" options={courses} selected={picked} onChange={setPicked} />
    <MyButton buttonType="secondary" className="ms-auto">Columns</MyButton>
</div>
```

- Every control in this row is 36px high.
- A filter in use is tinted and shows its value or how many are picked. There is one way to clear
  all of them, and it shows only when something is on.
- Filters work at once. "Apply" is only for a search that takes long.
- Two filters fit side by side on a laptop; ten belong behind "More filters".

## `MyTable`

```tsx
<MyTable<StudentRow>
    data={page}                 // { content, total_pages, page_no, page_size, total_elements, last }
    columns={columns}
    isLoading={isLoading}
    error={error}
    currentPage={pageNo}
    onSort={(columnId, direction) => sortBy(columnId, direction)}
    rowSelection={selection}
    onRowSelectionChange={setSelection}
    scrollable
/>
<MyPagination currentPage={pageNo} totalPages={page.total_pages} onPageChange={setPageNo}
              totalElements={page.total_elements} pageSize={page.page_size} />
```

- `scrollable` when there are more columns than a laptop shows: the table scrolls inside its own
  frame, the page does not.
- Give each column a `size`. The table fills the page and shares out the spare width; `size` is the
  least a column gets.
- It draws its own frame. Inside `<SectionCard flush>` it drops the frame and lines up with the
  card's title.

## `Table`, for small ones

`Table`, `TableHeader`, `TableHead`, `TableBody`, `TableRow`, `TableCell` from
`@/components/ui/table`. Three switches:

| Prop | When |
|---|---|
| `compact` | in a dialog or a side panel |
| `flush` | in a card that keeps its padding: the first column lines up with the title |
| `bare` | the parent scrolls, and the heading row should stay in view |

On the sheet, put it in `rounded-xl border border-neutral-200`. In `<SectionCard flush>` leave that
out. Never write a `<table>` by hand; the exceptions are what people print or paste into an e-mail.

## Columns

- The first column is what the row is called, and it opens the row. Text to the start, numbers to
  the end.
- Headings are short, in `text-caption`, without icons.
- Say it in words. A state gets a `StatusPill` only when it is what people look for; "Active" on
  every row is grey text.
- An empty cell shows `—`, not "N/A", "null" or nothing at all.
- Long text is cut with its full text in `title`. A person's name is never cut before anything else is.
- Two facts about one thing share a cell: name, and under it the batch in `text-caption`.

## Actions

- Up to two buttons in a row, the rest in ⋮. Deleting is always in there, and asks first.
- When rows are ticked, one bar shows how many and what can be done with them.
- A whole row can be clicked: the link sits on the name and is stretched over the row with
  `after:absolute after:inset-0`, so the keyboard and "open in new tab" work too.

## Lists that are not tables

Rows of like things (accounts, invoices, lessons) are one bordered list with lines between them:

```tsx
<ul className="divide-y divide-neutral-100 rounded-xl border border-neutral-200">
    <li className="flex items-center gap-3 px-4 py-3">…</li>
</ul>
```

Not a stack of separate cards. Cards are for things people choose between by looking: courses,
templates, websites.

## Every list has four states

| State | What to show |
|---|---|
| Loading | grey bars in the shape of the rows, at the same height |
| Nothing there yet | `EmptyState`: what belongs here, and the way to add it |
| Nothing found | `EmptyState`: say what was searched, offer to clear it |
| Did not load | `ErrorState` with "Try again" |

With nothing to show, leave the heading row out: a message in the middle of a wide empty table
ends up off centre.

The message stands on the sheet itself: the full `EmptyState`, with the three strokes. It stands in a
card, a table, a side panel or a window: `compact`, words only. A tab with seven empty cards would
otherwise carry the mark seven times. The component sets the type, so hand it plain words, not a
styled `span`.

If the page header already has the button that adds the first one, the empty state does not repeat
it as a second filled button.
