# 11. Words

The people who read this work at a school, a coaching centre or a university. They did not build
the software. Write to them the way you would say it across a desk.

## Say what it is

| ❌ | ✅ |
|---|---|
| Complete insights into your mentorship program | How your mentors, sessions and ratings are doing |
| Seamlessly manage all your leads in one powerful place | Every lead, with who is on it and what is next |
| Unlock the power of AI | Write a first draft |
| Oops! Something went wrong | The leads did not load. Try again |
| No data available | No leads yet |
| Are you sure? | Delete 3 leads? Their calls and notes go too |
| Submit | Send to 24 students |

## Never on screen

- Names from the code or the server: `PENDING_APPROVAL`, `campaign_id`, "endpoint", "payload",
  "deployed", "cron", "null", an ID nobody typed.
- What the team still has to build ("not wired yet", "backend pending"). Hide it, or say what the
  person can do today.
- Emoji, exclamation marks, "please", "successfully".

## How to write it

- **Titles** name the thing: "Lead lists". **Buttons** say what will happen: "Add mentor".
- **Descriptions** are one sentence. If the title already says it, leave the description out.
- Like a sentence, not Like A Headline: "Waiting for approval".
- The same thing has the same name everywhere. What a class, a course or a learner is called comes
  from the institute's own names: `getTerminology(…)`.
- Numbers as digits. Dates day first: "4 Oct 2026", with the time "4 Oct 2026, 5:30 PM". Ranges:
  "1 – 30 Dec 2026". Money with its currency, rupees in lakhs: "₹1,42,41,000".
- All of these come from `@/lib/formatters`: `formatDate`, `formatDateTime`, `formatTime`,
  `formatDay` for a plain day from the server, `formatDayRange`, `formatRelative` ("3 days ago"),
  `formatNumber`, `formatPercent`, `formatCurrency`. Never a pattern of your own, never a bare
  `toLocaleString()`.
- An error says what happened and what to do. Something that was refused says who can allow it.

## Seven languages

- Every text goes into `public/locales/en/<file>.json` and the six others: ar, es, fr, hi, kk, ru.
- Counts use plural forms (`_one`, `_other`; Russian and Arabic have more). Never glue words and
  numbers together in code.
- Leave room: Russian and French run a third longer. Buttons and tabs wrap or scroll, they do not cut.
- Arabic reads from the right: `ms-`, `me-`, `ps-`, `pe-`, `start-`, `end-`, `text-start`. Arrows
  get `rtl:-scale-x-100`.
- Check with `node ../scripts/check-catalogs.mjs`.
