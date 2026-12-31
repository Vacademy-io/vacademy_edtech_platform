# 10. How a page is built

Every page in the admin app is put together the same way, so someone who knows one page knows them
all. Read this before you write a new one.

```tsx
export const Route = createLazyFileRoute('/fees/')({
    component: () => (
        <LayoutContainer>
            <FeesPage />
        </LayoutContainer>
    ),
});

function FeesPage() {
    const { t } = useTranslation('fees');
    const { setNavHeading } = useNavHeadingStore();
    useEffect(() => setNavHeading(t('title')), [setNavHeading, t]);

    return (
        <div className="flex flex-col gap-5">
            <PageHeader
                title={t('title')}
                description={t('description')}
                actions={
                    <>
                        <MyButton buttonType="secondary">{t('export')}</MyButton>
                        <MyButton>{t('recordPayment')}</MyButton>
                    </>
                }
            />
            <StatStrip>…</StatStrip>
            <FeesList />
        </div>
    );
}
```

## The rules

1. **One title.** `PageHeader` prints it. `setNavHeading` gets the same words: the top bar shows
   them only once the page title has scrolled away.
2. **No margins of your own.** `LayoutContainer` sets the page margin. The page is a column with
   `gap-5`.
3. **One filled button**, at the end of the header row: the next thing to do here. When a wizard or
   a form is open, the filled button is inside it and the header has none.
4. **What is waiting comes first.** Overdue, failed and "needs you" stand above totals and charts.
5. **A number stands in one place.** What the strip says is not repeated in a card below.
6. **At most one row of tabs.** It sits under the header and changes the whole page below it. A
   second level is a `Segmented`.
7. **Lists stand on the sheet.** Cards are for a chart, a group of settings, a detail block.
8. **Two columns at most** beside each other for blocks people read. The narrow one holds what
   belongs to the whole page.
9. **A detail page starts with a way back**: `PageHeader onBack`, then the name of the thing, and
   its state as `meta`.

## Kinds of page

| Kind | Shape | A good example |
|---|---|---|
| List | header, strip, search and filters, table | `src/routes/mentorship/mentors` |
| Dashboard | header, what is waiting, strip, two or three blocks | `src/routes/dashboard/-components/crm` |
| Detail | back, name and state, tabs, blocks | `src/routes/mentorship/mentors` (one mentor) |
| Settings | header, one `SectionCard` per subject, save bar | `src/routes/settings` |
| Wizard | back, name, `Steps`, one part at a time | `src/routes/engagement-engines/create` |
| Before signing in | `SignInFrame`: the institute's panel, one form | `src/routes/login` |

## Before signing in

Signing in, a forgotten password, choosing an institute and signing up stand in one frame,
`SignInFrame` (`src/routes/login/-components/LoginPages/layout/sign-in-frame.tsx`):

- The ink panel carries the institute's logo on a white plate, its name, and the strokes of the house
  mark in its colour. Pass `branding`; the frame reads the rest itself.
- **Our own logo and name appear only on our own address.** On an address we do not know, the panel
  stays without a name: it may be a client's.
- One title, one sentence, one form. Buttons and fields are as wide as the form and 40px high
  (`h-10`). Other ways to sign in are quiet links under the button (`OtherWays`, `QuietLink`).
- On a phone the panel becomes a band on top, so the form is in view at once.

## Phones

- The header's buttons go under the title; the filled one stays visible.
- A strip becomes two columns, a table scrolls inside its own frame.
- What sits beside the content on a laptop comes under it.

## Learner previews inside the admin app

Website, page and message previews show what the learner will see, not our look. Wrap them in
`data-learner-true` (or the catalogue theme wrapper), which puts the plain colours, sizes and
corners back.
