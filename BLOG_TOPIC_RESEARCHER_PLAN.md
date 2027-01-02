# Blog topic researcher

The topic engine of the automated blog generator (spec: "Automated blog generator spec", 16 Dec 2026),
built first. It finds what an institute's future learners search for and suggests ONE blog topic at a
time for the course-catalogue blog (`catalogue_blog_post`), with why it beat the others. It never writes
a post, and **nothing runs in the background**: research runs only when someone presses **Find topics**
on Blog → New post, and each run is charged to the institute's AI credits.

## The form, filled from a topic (`form.py`)

| Form field | From |
|---|---|
| Topic or working title | `title` |
| Blog type | `format`: COMPARISON, ALTERNATIVES, BEST_LIST, HOW_TO, TREND, CASE_STUDY |
| Target keyword | `primary_keyword` |
| Audience | the topic's audience, else the brief's |
| Competitors or tools to cover | the AI names them per topic |
| Our angle or key points | the AI's angle + the questions the post must answer |
| Facts and sources | links from the evidence (news, competitors' posts, threads, AI-answer citations) |
| Length | by blog type: TREND short, BEST_LIST long, the rest standard |
| Tone and language | `settings.tone` (PROFESSIONAL / FRIENDLY), the topic's language |
| Lead campaign | `settings.lead_campaign_id` |
| Category and layout | `settings.category`; layout by blog type (spec's template table) |
| (REFRESH) | `refresh_post_id`: the existing post to update instead |

The person can change any field before Generate.

## Switches

There is no institute setting: Find topics shows on New post for anyone who can write posts.
Vacademy's override (ai_platform_settings, super-admin):

| Setting | Default | Meaning |
|---|---|---|
| `blog_topics.enabled` | on | Off = the button is hidden everywhere and `/find` answers 403. |
| `blog_topics.institutes` | `["*"]` | JSON string: which institutes see it. |
| `blog_topics.model` | empty | Model tried first; then the `blog_topics` use-case chain. |

Per institute, `blog_topic_agent.monthly_usd_cap` (default $30) stops runs for the rest of the month
(`/find` answers 429 `monthly_cap`).

## Data sources (no DataForSEO)

| Data | Source | Cost | Cadence |
|---|---|---|---|
| Autocomplete | Own scraper of Google's suggest endpoint, ~1 req/s per replica; Serper `/autocomplete` when refused (30-min cool-down) | free | daily, 6 seeds × 10 modifiers |
| People also ask, related searches | Serper `/search` | ~$0.001 each | daily, 6 seeds |
| Reddit / Quora threads | Serper `/search` with `site:` | ~$0.001 each | daily, 3 seeds |
| Competitors' new posts | Own fetcher (`safe_http`): feeds, else sitemap / sitemap index | free | daily |
| Leads' questions and objections | `call_intelligence.analysis_json`, `site_assistant_message` (user turns), anonymised | free | daily |
| News | Serper `/news`, past week | ~$0.001 each | every 6 h, 3 seeds |
| AI answers | Perplexity Sonar via OpenRouter: answer, citations, follow-up questions | ~$0.005 each | weekly, ≤ 8 buyer questions |
| Volume, CPC, competition, 12 months | **Google Ads Keyword Planner** on Vacademy's own Google Ads account, via admin_core | free | per topic, cached 30 days |
| Keyword ideas | Keyword Planner `generateKeywordIdeas` | free | weekly |
| Difficulty | Own estimate from the Serper top 10 for the topic's keyword | ~$0.001 per topic | per topic, cached 7 days |
| Rivals near the institute | Serper `/places` (Google Maps) for "<category> in <city>": name, rating, reviews, website | ~$0.003 | per Find, cached 14 days |
| Local searches | Autocomplete for "<category> in <city>", "best <category> in <city>", nearby areas; People also ask for the best-of search | free + ~$0.001 | per Find |
| Searches about rivals | Autocomplete for "<rival> vs", "<rival> fees" (2 rivals per Find, rotated) | free | per Find |

**Institute data in the brief** (read once, rebuilt when it changes): profile (city, address, board,
affiliation, founded, staff and school strength, description, cover text), the text of its live Manage
Pages sites (`course_catalogue.catalogue_json`, text-like keys only, ~3,000 chars), lead campaigns with
enquiries in 6 months (`audience` / `audience_response`, counts only), lead cities (the forms' city
field, counts only) and call objections (anonymised; they name the rivals leads compare with). The brief
adds `brand`, `category`, `local_areas`, `selling_points` (facts from the input only) and `rival_names`.
Rivals = named by leads + Google Maps + sites that keep ranking, merged (one rival found twice keeps the
Maps rating), the institute itself left out; kept in `cursor_json.rivals`.

Every reply is cached in `blog_topic_search_cache`. Expected spend is about $5–15 a month per institute.
`monthly_usd_cap` (default $30) stops paid sources and AI for the rest of the month; free sources go on.

### Keyword Planner setup (admin_core)

- `GOOGLE_ADS_DEVELOPER_TOKEN` must have **Basic** access. Explorer tokens get `DEVELOPER_TOKEN_NOT_APPROVED`.
- The Vacademy Admin institute (`GOOGLE_ADS_KEYWORD_PLANNER_INSTITUTE_ID`, default `ca3c4734-…`) connects
  Google Ads on its Marketing screen. The first ACTIVE Google ad account is used, or the one in
  `GOOGLE_ADS_KEYWORD_PLANNER_CUSTOMER_ID`.
- Endpoints (HMAC internal auth): `POST /admin-core-service/internal/marketing/v1/keyword-planner/historical-metrics`
  and `/ideas`, body `{keywords, geo, language, limit?}`.
- Until this is set up, admin_core answers 503; the researcher marks volume "no data yet" (neutral score)
  and checks again after an hour.

## Pipeline (ai_service `app/services/blog_topics/`)

1. **Brief** (`brief.py`): the AI derives audience, offer, country, languages, seeds, buyer questions,
   competitors and an avoid list from the institute, its active courses and existing posts. It is rebuilt
   when the courses change or after 30 days. An admin's edit (`PUT /agent/brief`) is never overwritten.
2. **Collect** (`collectors.py`): sources → `blog_topic_signal`, deduplicated per (agent, source, text);
   a repeat increments `hits`.
3. **Group** (`clustering.py`): the AI groups new signals into topics, or merges them into existing ones.
   - It checks existing posts: a topic an existing post already covers becomes `REFRESH` with
     `target_post_id`.
   - It is shown rejected topics with their reasons, and must not suggest similar ones again.
   - News-driven topics expire after 7 days.
4. **Enrich** (`scoring.py`): the best candidates of a run get Keyword Planner metrics plus the top-10
   difficulty and our own rank.
5. **Score** (0–100):

   | Part | Points |
   |---|---|
   | Fit with the courses and intent (Comparison / Alternatives get extra) | 20 |
   | Buyer: the searcher's stage (buying 1, considering 0.6, learning 0.15) + a priority course of the plan | 15 |
   | Value: expected money (below), against two students a month of the institute's most valuable course | 25 |
   | Volume (log scale; 10k a month = full) | 10 |
   | Winnability (100 − difficulty; bonus if we already rank) | 15 |
   | Momentum (last 3 months vs the 3 before, and vs a year ago) | 5 |
   | Evidence (number of sources; leads' questions count extra) | 10 |

   **The growth plan** (`strategy.py`, step "plan" of a Find, AI part rebuilt weekly, kept in
   `brief_json.strategy`). The AI reads the business numbers (aggregates only):
   - per course over 12 months: list price (`payment_plan` via the course's enrolment invites), paid
     payments and revenue (`payment_log` → `user_plan` → invite → course), new enrolments, enquiries
     for it (`audience_response.destination_package_session_id`) and how many of those enquirers then
     enrolled;
   - all enquiries by month and by source, and lead cities.
   It writes: a summary, the market scope (LOCAL / REGIONAL / NATIONAL / MIXED; a national plan does not
   sell the city), priority courses with the numbers behind them, buyer segments, buyer searches vs browser
   searches, and the timing. Grouping ties every topic to the one course a reader would buy and the
   searcher's stage.

   **Value** (`scoring.value_estimate`): monthly searches × click share it can win (own rank ≤3: 25%,
   ≤10: 12%; else from difficulty: easy 15%, medium 6%, hard 2%) × enquiry rate for the stage (buying 5%,
   considering 2%, learning 0.5%) × the course's enquiry-to-student rate (its own from 10 enquiries, else
   the institute's) × what one student pays (average real payment, else list price). Without search volume
   it is the value of one enquiry. Without a price or a rate, nothing is guessed: value scores neutral.

   "Why this topic" also says where it targets ("people searching in Indore"), which rival ranks for it
   today and with what rating, and which rivals leads compare the institute with; "Competing with" lists
   the rivals the topic goes up against.

   A part with no data counts as half its points and is listed in `score_notes`.
6. **Expire**: SUGGESTED topics that are past `expires_at`, or unseen for 60 days, become EXPIRED.

One Find run (`finder.py`, `POST /find`, polled with `GET /find/{job}`; ~30–60 s):

| Step | What |
|---|---|
| brief | the niche brief (AI, first run only; reused 30 days) |
| collect | at once: autocomplete (3 seeds × 5 patterns), People also ask (3), forums (2), news (2), competitors' feeds (≤25 s), leads' questions, Keyword Planner ideas; seeds rotate each run |
| group | the AI groups the new signals (≤2 batches) into topics |
| measure | Keyword Planner + Serper top 10 for the 6 best candidates without fresh metrics |
| rank | rescore, pick the best NEW topic not in `exclude_ids`, and explain it (`scoring.explain`): its reasons in plain words, and for up to 3 runners-up the part where each falls furthest behind |

The job lives in `blog_topic_agent.cursor_json.find` (any replica can answer the poll); one run at a time
per institute; a run older than 5 minutes counts as failed. "Find another" posts again with the topics
already shown in `exclude_ids`. Weekly AI-answers (Perplexity) are not part of a run.

**Credits:** before a run, the balance must cover about $0.06 at the live USD→credit rate (else 402
`no_credits`). After it, the run's real cost (Serper searches + AI tokens, `cost.RunCost`) is converted at
the live rate and deducted as ONE row (`record_usage_and_deduct_credits`, use case `blog_topics`,
idempotency key `blog-topics:find:<job>`). No per-call record-only rows.

`scheduler.py` only deletes old cache and signals once a day; it spends nothing.

## API (`/blog-topics/v1`)

Staff of the institute use Find topics, use a topic, mark it written and reject one (with a reason the AI
learns from); editing the brief needs an institute admin. Every call answers 403 `not_available` when
Vacademy switched the feature off.

| Method | Path | Does |
|---|---|---|
| POST | `/find {exclude_ids}` | Start a run (402 `no_credits`, 429 `monthly_cap`); a run already going is returned |
| GET | `/find/{job_id}` | `{status running/done/failed, step, steps, topic{…, form}, why{reasons, versus}, credits}` |
| GET | `/agent` | Brief, topic counts, month cost (also how the editor knows the feature is on) |
| PUT | `/agent/brief` | Edit the brief (stored as EDITED) |
| GET | `/agent/stats?days=30` | Per-day counters |
| GET | `/suggestions`, `/topics`, `/topics/{id}` | Lists and evidence (for later screens) |
| POST | `/topics/{id}/use {post_id?}` | Draft saved from it: -> IN_DRAFT |
| POST | `/topics/{id}/written {post_id?}`, `/reject {reason}` | Published; not relevant |
| POST | `/topics/{id}/accept`, `/reopen` | Admin decisions |

## Admin dashboard: "Find topics" on the New post form

Website Builder → Blog → **New post** shows a strip above the title: "Not sure what to write about?
**Find topics**" (`FindTopicsDialog.tsx`). The dialog:

- runs a search and shows each step as it goes;
- then ONE topic: blog type, title, keyword, searches a month, ranking; **Why this topic** (its reasons)
  and **Chosen over** (runners-up, each with what it lost on); the credits it used;
- **Use this topic** fills title, category, layout and the keyword tag and shows a writing brief above the
  article; the topic is marked used with the post id when the post is saved;
- **Find another** runs again without the topics already shown; **Not relevant** asks for a reason,
  then finds another. Reopening the dialog shows the last topic without a new run.

## Context next to Find topics (`context.py`)

New post's strip has **+ Add context** next to Find topics, so topics (and the writing) can be about
something specific, not only the courses. Up to 5 sources: a web page, a PDF or text file (uploaded like
the editor's images, read by its public URL; scanned pages are OCR'd), a YouTube video (captions), a video
or audio file (transcribed, up to 30 minutes, charged per minute), a Knowledge Base item, or a note. Reading
reuses the Knowledge Base's readers (`kb.parsing`: scrape, PDF, YouTube) and the platform's transcription
(`openrouter_transcription`).

- `POST /context/estimate` (credits: the summary + recording minutes; balance), `POST /context` (a job,
  `cursor_json.context`, polled with `GET /context/{job}`; 402 when short). The AI turns what was read into
  a brief: summary, subjects, facts each with its source, questions, search terms. The newest 10 briefs
  are kept in `cursor_json.contexts`. Charged as one row (`blog-topics:context:<job>`).
- Find (`POST /find {context_id, mode}`): the context's search terms seed the research (they come first;
  with `ONLY` they are the only seeds), its questions and subjects become signals (source `context`),
  grouping is told about it; `ONLY` skips the institute's own sources (competitors, leads' questions,
  Planner ideas, local and rivals) and picks only topics found in this run; `WITH_INSTITUTE` (default)
  connects it to what the institute sells. The result says "From your context: …".
- Writer (`context_id` in the write options): the context's facts come first among the facts it cites,
  with their links in the Sources list, and the post is built on the context.
- "Save to Knowledge Base" (the dashboard, on Use this context) adds the summary and facts as a note to
  the institute's Knowledge Base. The Blog engine has the same sources (see its Context below).
- The source picker (`ContextSourcesEditor.tsx`, with the focus `ContextModePicker`) is shared by the
  Add context dialog and the Blog engine page.

## Writer: "Use this topic" writes the post (`writer.py`)

`POST /topics/{id}/write` starts a job (cursor_json.write, one at a time per institute, polled with
`GET /write/{job}`; 402 `no_credits`); the editor shows each step and then fills every field (title, slug,
excerpt, body, category, tags, SEO title and description, layout, recommended course). Nothing is saved
until the person presses Save draft or Publish. Steps:

| Step | What |
|---|---|
| research | Serper top 5 for the keyword (+ up to 2 rivals' own pages for a comparison), fetched and read; the AI keeps only facts the pages state, each with its URL, and what they cover and miss |
| outline | answer first; sections that cover what the top results miss; shaped by the blog type (comparison: verdict, side-by-side table, best for; list: quick-pick table; how-to: steps) |
| write | the institute's voice; only the facts (each linked) and its selling points; the course placed where it fits; banned AI phrases |
| check | a second AI pass flags claims no fact or selling point supports, plus the banned phrases; one rewrite with the problems; still failing = `needs_review` with the notes shown in the editor |
| seo | SEO title ≤ 60, description ≤ 160, slug from the keyword, tags, category, FAQ, links to 2–4 of its own published posts (relative slugs), an enquiry section for the course, a dated Sources list of the pages the post links; nh3-cleaned with the blog profile |

**Before writing** ("Use this topic" opens a step in the Find topics dialog; the Blog engine has the same
fields): length (as the topic suggests / short / standard / long) and images — cover: AI image / from the
media library / none; images inside the article: 0–2, from the media library first (AI where nothing
fits) / AI only / library only. `POST /topics/{id}/write/estimate` returns the AI credits it will cost
(text by length + every image it may generate × the course form's image price) and the balance; the
write is refused (402) when the balance is short.

**Images** (`images.py`, step `images` after the check): library images are picked by the AI from the
institute's media library (`editor_media_asset`) by caption / prompt / name, only when they fit;
generated images reuse the course form's generator (model, price, OpenRouter call), no text in them, are
stored on S3 (`blog-images/<institute>/…`) and saved to the media library (tags blog, ai). The cover fills
the post's cover image; inside images go after the 1st and 3rd sections with alt text.

Charged to AI credits as one row (`blog-topics:write:<job>`): the text's real cost at the live rate plus
the generated images at the image price.

## Blog engine (autopilot, `engine.py`)

Sidebar → Marketing → Website → **Blog engine**, a page of its own (`/manage-pages/blog-engine`,
`BlogEnginePanel.tsx`; "Open" on a run goes to the draft in the blog editor, `/manage-pages?blog=<post>`). Settings in `settings_json.engine`
(`GET`/`PUT /engine`, admins edit): on/off; the schedule, like the engagement engine's — Daily / Weekly
on chosen weekdays / Every 2 weeks on chosen weekdays / Monthly on a day (31 = the last day) / Custom
(every N days, or every N weeks on chosen weekdays) — at a time (30-minute steps) in a time zone (the
institute's by default), with a start date anchoring every-2-weeks and custom repeats, and the next post
shown (`next_run_at`); the post's length and images (as on Use this topic) with the cost per post; topic mix (comparisons & alternatives, best-of lists, guides/trends/case studies);
approval (a person approves — default — or auto-publish, which still keeps posts that failed the check as
drafts); reviewer emails; author name; monthly AI-credit limit; **context** (optional, below).

**Context** (`context_sources`, up to 5, and `context_mode`, the same sources and focus as Add context):
what every post should be about beyond the courses. It is read once, on the first run after the sources
are saved (charged to that run), and kept as a brief (`cursor_json.contexts`, id `engine-…`); its sources'
hash, read time, summary and per-source results are in `cursor_json.engine` (`context_hash`, …), so later
runs reuse the brief until the sources change. Each run passes it to `finder.research` (seeds, signals,
`ONLY` / `WITH_INSTITUTE`) and to the writer (`context_id`). Nothing readable = the run is skipped with
"The engine's context could not be read; check its sources." The page shows what was read (summary, ✓ per
source) while the saved sources are unchanged, otherwise what reading them will cost (`context.read_credits`);
Run now adds that cost to its credit check when the context is not read yet.

The scheduler (`scheduler.py`, every 10 minutes) runs each due engine once a day (claimed as job
`engine_run`, so replicas never double it). A run: credit limit and balance checks → `finder.research`
preferring the mix group furthest below its share this month → `writer.write` → saved as a DRAFT through
admin_core `POST /admin-core-service/internal/catalogue-blog/v1/post` (HMAC; `createFor`, source AI), and
published through `/post/publish` only with auto-publish and a passing check → topic marked used → one
credit charge (`blog-topics:engine:<run>`) → bell alert to whoever saved the settings and an email to the
reviewers with the link (`<admin portal>/manage-pages?blog=<post>`) → the run is recorded in
`cursor_json.engine.runs` (newest 60), shown on the screen with Open. **Run now** (`POST /engine/run`)
does the same at once.

## Not in this phase

- Cover images, comparison graphics and short videos from the media library; WhatsApp approval and
  social distribution; Search Console and per-post leads feeding back into topic choice.
- Sources the spec lists for later: Google Ads search terms report, Search Console queries, G2 / Capterra
  reviews, competitors' pricing pages and changelogs, the exam and admission calendar, city and Hindi
  variants.
- An MCP tool.
- Per-post view counts, and leads attributed to a post. The data for these doesn't exist yet.
