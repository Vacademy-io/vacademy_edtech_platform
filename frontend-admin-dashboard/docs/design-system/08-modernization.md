# 08. What the revamp did, and what is left

In December 2026 the whole admin app was brought to one look. This page says what changed, what is
still old, and how to bring the rest over.

## What changed

- **One set of values.** Colour, type, corners and depth live in `src/styles/look.css`. Every
  Tailwind colour name reads them, so `text-green-700` on a page nobody has opened yet is the house
  green too.
- **One frame.** An ink rail with one list of places, a white sheet, one title per page. The pages before
  signing in have a frame of their own, with the institute's logo, name and colour.
- **House components** for what had been drawn again and again: the page header, the block, the strip
  of numbers, the empty and the failed state, search, status, steps, the upload area
  ([02-components.md](./02-components.md)).
- **One main button per screen**, and colour only where it says something.
- **Plain words**, in seven languages ([11-words.md](./11-words.md)).
- **A checker that stops new work from drifting** ([06-governance.md](./06-governance.md)).

## The numbers

What `design-lint --all` finds in `frontend-admin-dashboard/src`.

<!-- numbers:start -->
| | Before | After |
|---|---|---|
| **All** | **17,910** in 2,149 files | **5,889** in 879 files |
| Colour names from outside the palette | 8,323 | 2,386 |
| Colours written as a code (`#3b82f6`) | 1,703 | 1,578 |
| Sizes made up on the spot (`text-[13px]`) | 1,960 | 1,303 |
| Small capitals | 799 | 0 |
| Bold and thin type | 730 | 4 |
| Headings of their own | 639 | 32 |
| Emoji | 364 | 248 |
| Two-tone icons, sparkles, wands, robots | 618 | 3 |
| Icons from another library | 242 | 82 |
| Coloured washes | 339 | 16 |
| Icons on a tile or in a box | 312 | 45 |
| Dates written by hand | 236 | 57 |
| Things that lift, glow or have a coloured edge | 327 | 50 |
| Tables, search fields and tick boxes of their own | 299 | 80 |
| Small labels and notes in a shape of their own | 498 | 1 |
| White words on the institute's colour, frosted glass | 472 | 4 |
| Classes that draw nothing | 49 | 0 |

About 1,180 of what is left is not a page of the admin app: e-mail and certificate templates, pages
written for the AI videos, Vimotion and the landing pages, the classroom panel, column widths,
tests, the code of the drawing board.
<!-- numbers:end -->

## What is left, by place

These screens already have the frame, the font, the colours and the buttons. What is left inside them
is mostly colour names (they draw house colours, but new code should not copy them), type in odd
sizes, and headings of their own.

<!-- places:start -->
| Where | Before | Left | Files |
|---|---|---|---|
| AI video studio and editor | 1,777 | 1,188 | 79 |
| Slide editors and viewers | 1,034 | 516 | 69 |
| AI course maker | 987 | 356 | 20 |
| Certificates and message templates | 745 | 310 | 36 |
| Assessments and homework | 1,071 | 253 | 61 |
| Website and page editor | 766 | 242 | 52 |
| Courses | 597 | 193 | 53 |
| Workflow builder, automations | 633 | 181 | 27 |
| Live classes: planning and reports | 742 | 159 | 23 |
| Learner list and profile | 797 | 134 | 40 |
| Settings | 1,367 | 126 | 27 |
| The presenter's screen of a live class | 993 | 87 | 25 |
| AI tools | 344 | 87 | 26 |
| Challenge reports | 373 | 17 | 6 |
| Everything else | 4,499 | 861 | 214 |
<!-- places:end -->

The order to do them in is how many people see them: assessments, courses and slides, the learner
profile, live classes; then the website editor and the AI video studio.

## What the checker does not see

**People notice these**

- Repeating announcements and e-mail campaigns still ask for a "cron expression"
  (`announcement/create`, `announcement/schedule`, `announcement/email-campaigning`). Use the day and
  time picker of the workflow builder: move `SchedulePickerSection` out of `workflow-builder.tsx`.
- `routes/sales-dashboard` is English only: 12 of its 13 files have their text in the code.
- About 240 blocks in 160 files open something on a click but cannot be reached with the keyboard
  (`<div onClick>`), most of them in courses, slides and live classes. Make them buttons, or put a link
  on the name.
- `PreviewInviteLink.tsx` draws the learner's enrolment page by hand and drifts from the real one.
  Show the real page in a frame, as the website editor does.
- About 240 dates in 113 files are put together with a pattern of their own
  (`format(date, 'dd MMM yyyy')`), most of them in the learner profile, courses and live classes. The
  month stays English in the other six languages.

**Tidying up**

- `/settings/fee-management` is an empty page, and nothing uses the three components in its folder
  (they hold invented fees). The real page is under Fees. Delete the folder.
- Nothing uses `VerifyEmailOTPDialoge.tsx`, `magicui/border-beam.tsx`, `magicui/shimmer-button.tsx`,
  `slides-sidebar/add-assignment-dialog.tsx`, `live-session/-components/pagination.tsx`, the files
  `aadhaar-input`, `study-library-dropdown` and `table2` in `design-system/`, and the package
  `phosphor-react`.
- `lucide-react` is left in 82 files, nearly all in Vimotion, the AI video editor and the landing pages.
- The seven `vite.config.ts.timestamp-….mjs` files beside `vite.config.ts` were left by the build.
- Tabs drawn by hand are left in the website editor (`CatalogueEditorPage.tsx`, `TemplateLibrary.tsx`,
  `ProductPageEditor.tsx`, `PageDesignEditor.tsx`), in `InviteInstructorForm.tsx`, `AddTeachers.tsx`
  and `payload-block-editors.tsx`. Use `TabsList variant="line"`.

**For later**

- The learner app shares the font and the rules, not the values. One file of shared values would keep
  the two apps from drifting apart again.
- Storybook has two stories. The house components deserve one each.

## How to bring a page over

1. Open it beside a finished page of the same kind ([10-pages.md](./10-pages.md) names one for each).
2. `node scripts/design-lint.mjs --all <its folder>` lists the old spots.
3. Start at the top: `PageHeader`, one `StatStrip`, then the list or the blocks. Most old spots go
   away with the markup they stand in. Do not fix them one by one.
4. Take out what is said twice. Leave every function in: a new look never hides a feature.
5. Put the words into the text files, in seven languages.
6. Look at it at 1440px and at 360px, with data and without, and go through
   [07-qa-checklist.md](./07-qa-checklist.md).
7. `node scripts/design-lint.mjs --update-baseline` lowers the numbers, so nothing comes back.

Improve a shared component rather than one page: every page that uses it gets better the same day.

**A page is done** when it passes the checklist and its files are gone from
`scripts/design-lint-baseline.json`.

## Left alone on purpose

- What learners see: the website editor's blocks and previews, page previews, the game show.
- What gets printed or sent: certificates, reports, invoices, e-mail templates.
- The classroom panel, the public landing pages and Vimotion. They have looks of their own.
- The drawing board (Excalidraw). It is not our code.
