# Blog topic researcher

The topic engine of the automated blog generator (spec: "Automated blog generator spec", 16 Dec 2026),
built first. An agent per institute finds what the institute's future learners search for, and keeps a
ranked list of blog topics for the course-catalogue blog (`catalogue_blog_post`). It never writes a post.

It feeds the blog engine two ways:

1. **"Find topics" in the Create blog form**: `GET /suggestions` gives 10–20 topics, each with blog type,
   target keyword and why it is timely, plus `form`, the form's fields filled in. Generate on one calls
   `POST /topics/{id}/use` (it leaves the list) and starts the draft from `form`.
2. **Autopilot** (later): the scheduler takes the first suggestion the same way.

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

**The institute's own switch:** Settings → AI Settings → **Blog topics** → "Suggest blog topics"
(`BlogTopicsSettingsSection.tsx`, admins only). On creates the agent (`POST /agent`) or resumes it
(`PATCH /agent {status: ACTIVE}`); off pauses it, keeping the topics found so far. Nothing runs and
nothing is spent for an institute that never turned it on.

**Vacademy's override** (ai_platform_settings, super-admin):

| Setting | Default | Meaning |
|---|---|---|
| `blog_topics.enabled` | on | Off = every agent stops and the AI Settings card is hidden (API answers 403). |
| `blog_topics.institutes` | `["*"]` | JSON string: which institutes may turn it on. |
| `blog_topics.model` | empty | Model tried first; then the `blog_topics` use-case chain. |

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
4. **Enrich** (`scoring.py`): up to 20 topics per tick get Keyword Planner metrics plus the top-10
   difficulty and our own rank.
5. **Score** (0–100):

   | Part | Points |
   |---|---|
   | Buyer fit and intent (Comparison / Alternatives get extra) | 35 |
   | Volume (log scale; 10k a month = full) | 20 |
   | Winnability (100 − difficulty; bonus if we already rank) | 20 |
   | Momentum (last 3 months vs the 3 before, and vs a year ago) | 15 |
   | Evidence (number of sources; leads' questions count extra) | 10 |

   A part with no data counts as half its points and is listed in `score_notes`.
6. **Expire**: SUGGESTED topics that are past `expires_at`, or unseen for 60 days, become EXPIRED.

Scheduler (`scheduler.py`):
- Ticks every 5 minutes and leases one agent at a time (`tick_owner` / `tick_until`, SKIP LOCKED).
- The daily sweep runs on the first tick after `settings.sweep_hour` (default 01:00, Asia/Kolkata).
- Retention runs once a day: cache older than 31 days, signals unseen for 120 days.

AI calls are system work: they are written as record-only usage rows under use case `blog_topics`, and
never charged to the institute per call.

## Tables (V851)

- `blog_topic_agent`: one live agent per institute.
- `blog_topic_signal`: the signals.
- `blog_topic`: the topics; unique on (agent, normalised keyword).
- `blog_topic_day`: per-day counters and cost.
- `blog_topic_search_cache`: cached provider replies.
- `blog_topic_competitor_url`: URLs seen per competitor.

## API (`/blog-topics/v1`)

Staff of the institute can read, use a topic and mark it written; set-up and accept / reject need an
institute admin. Every call answers 403 `not_available`
unless the institute is switched on.

| Method | Path | Does |
|---|---|---|
| GET | `/agent` | Agent, brief, settings, last sweeps, watched competitors, topic counts, month cost |
| POST | `/agent` | Create, `{monthly_usd_cap?, settings?{tz, sweep_hour}}`; the first sweep runs at the next tick |
| PATCH | `/agent` | `{status ACTIVE/PAUSED, monthly_usd_cap, settings}` |
| PUT | `/agent/brief` | Edit the brief (stored as EDITED) |
| POST | `/agent/rebuild-brief` | Derive it again on the next tick |
| POST | `/agent/run` | `{sweeps: [daily, news, weekly, brief]}`: run them on the next tick |
| GET | `/agent/stats?days=30` | Per-day counters |
| GET | `/suggestions?limit=20&kind=` | "Find topics": best open topics, each with `form` (staff) |
| GET | `/topics?status=SUGGESTED,ACCEPTED&kind=&limit=&offset=` | Ranked list, any status |
| GET | `/topics/{id}` | Topic, metrics, score parts, evidence signals, `form` |
| POST | `/topics/{id}/use {post_id?}` | Generate pressed: SUGGESTED/ACCEPTED -> IN_DRAFT, 409 if taken (staff) |
| POST | `/topics/{id}/written {post_id?}` | Post published (staff) |
| POST | `/topics/{id}/accept`, `/reject {reason}`, `/reopen` | Admin decisions; reopen clears the draft link |

`PATCH /agent` settings also take `tone`, `lead_campaign_id` and `category`, the form's defaults.

## Admin dashboard: "Find topics" on the New post form

As in the spec, there is no separate topics page. Website Builder → Blog → **New post** has a
**Find topics** button next to the title (`FindTopicsDialog.tsx`):

- It shows only once an admin turned on Blog topics in AI Settings (the agent is ACTIVE); otherwise
  the form looks as before. It lists new-post suggestions: blog type, title, why now, keyword, searches a month, ranking difficulty; details show
  sources, audience, what to cover and the angle. "Not relevant" removes one with a reason.
- **Use topic** fills title, category, layout and the keyword as a tag, and shows a writing brief
  (keyword, audience, cover, angle and questions, sources) above the article. When the post is saved,
  the topic is marked used (`/use` with the post id) and leaves the list.
- When the generator's Create blog form ships, the same button fills its fields from `form`.

## Not in this phase

- The Create blog form, the writer and autopilot (the spec's other steps).
- Sources the spec lists for later: Google Ads search terms report, Search Console queries, G2 / Capterra
  reviews, competitors' pricing pages and changelogs, the exam and admission calendar, city and Hindi
  variants.
- An MCP tool.
- Per-post view counts, and leads attributed to a post. The data for these doesn't exist yet.
