/**
 * Play proper (ui-play-vivid) gives every kind of card a hue of its own.
 *
 * A card names its hue with `data-tone`, and everything inside it draws with
 * the `play-tone-*` colours behind the `vivid:` variant (the values are in
 * "Tones" in styles/play-theme.css). In Cleaner Play the attribute is inert:
 * the card stays white with the institute's colour.
 *
 * The same hue always means the same thing, so a learner can find their way
 * by colour:
 *   brand      the institute's own colour (hero, primary action, "get the app")
 *   sky        courses and lessons
 *   grape      tests and badges
 *   coral      live classes, anything happening now
 *   tangerine  the streak
 *   sun        points, review
 *   mint       attendance, done, correct
 */
export type PlayTone = "brand" | "sky" | "grape" | "coral" | "tangerine" | "sun" | "mint";

/**
 * A list with no meaning of its own (course after course) takes these in
 * turn, so neighbours never share a hue. Sun is left out: a yellow bar on a
 * yellow card is hard to see. Coral is left out: it means "live".
 */
export const PLAY_LIST_TONES: readonly PlayTone[] = ["sky", "grape", "tangerine", "mint"];

/** The hue of the row at `index` in such a list. */
export const playListTone = (index: number): PlayTone =>
  PLAY_LIST_TONES[((index % PLAY_LIST_TONES.length) + PLAY_LIST_TONES.length) % PLAY_LIST_TONES.length]!;

/**
 * The side menu and the bottom bar: an entry whose meaning has a hue takes it
 * (the Learning Center is sky like the courses tile, the Assessment Centre
 * grape like the tests tile); any other entry takes one by its place in the
 * list.
 */
const NAV_TONE_BY_ID: Readonly<Record<string, PlayTone>> = {
  dashboard: "brand",
  "learning-center": "sky",
  "my-syllabus": "sky",
  "assessment-center": "grape",
  "assessment-centre": "grape",
  homework: "tangerine",
  attendance: "mint",
  "daily-tasks": "sun",
};
/**
 * An entry an institute added itself has an id that says nothing
 * ("custom-1793…"), but the page it opens often does. Longest address first.
 */
const NAV_TONE_BY_ROUTE: ReadonlyArray<readonly [prefix: string, tone: PlayTone]> = [
  ["/learning-centre/attendance", "mint"],
  ["/study-library/live-class", "coral"],
  ["/study-library", "sky"],
  ["/assessment", "grape"],
  ["/homework", "tangerine"],
  ["/chat", "sky"],
];
const NAV_FALLBACK_TONES: readonly PlayTone[] = ["tangerine", "mint", "coral", "sun", "sky", "grape"];

const routeIsUnder = (route: string, prefix: string) =>
  route === prefix || route.startsWith(`${prefix}/`) || route.startsWith(`${prefix}?`);

/** The hue of a menu entry (its icon), from its id, else the page it opens, else its place. */
export const playNavTone = (id: string | undefined, index: number, route?: string): PlayTone => {
  if (id && Object.prototype.hasOwnProperty.call(NAV_TONE_BY_ID, id)) return NAV_TONE_BY_ID[id]!;
  const byRoute = route ? NAV_TONE_BY_ROUTE.find(([prefix]) => routeIsUnder(route, prefix)) : undefined;
  if (byRoute) return byRoute[1];
  return NAV_FALLBACK_TONES[
    ((index % NAV_FALLBACK_TONES.length) + NAV_FALLBACK_TONES.length) % NAV_FALLBACK_TONES.length
  ]!;
};

/* ── Recipes ──────────────────────────────────────────────────────────────
   The few class lists every toned piece is built from, so that a tinted
   card is the same card wherever it appears. Each is `vivid:` only: added
   to a Play component's classes it changes nothing in Cleaner Play. */

/** A tinted card: surface, edge and lip in its hue (hover keeps the surface). */
export const VIVID_CARD =
  "vivid:border-play-tone-line vivid:bg-play-tone-soft vivid:shadow-play-lip-tone vivid:hover:bg-play-tone-soft";
/** The same card for a slim row, with the shallower lip. */
export const VIVID_ROW =
  "vivid:border-play-tone-line vivid:bg-play-tone-soft vivid:shadow-play-lip-tone-sm vivid:hover:bg-play-tone-soft";
/** For a card whose Play classes are !important (the shared Card component). */
export const VIVID_CARD_FORCED =
  "vivid:!border-play-tone-line vivid:!bg-play-tone-soft vivid:!shadow-play-lip-tone";
/** A white piece set into a tinted card (a figure cell, a list row): white, on a small lip in the hue. */
export const VIVID_INSET = "vivid:border-play-tone-line vivid:bg-white vivid:shadow-play-lip-tone-sm vivid:hover:bg-white";
/** Something filled in the hue: an icon square, a button. Its content takes the label colour. */
export const VIVID_FILL = "vivid:bg-play-tone vivid:text-play-tone-fg";
/** A filled button in the hue, on its lip, pressing down. */
export const VIVID_BUTTON =
  "vivid:border-transparent vivid:bg-play-tone vivid:text-play-tone-fg vivid:shadow-play-3d-tone vivid:active:shadow-none";
/** Text and icons in the hue. */
export const VIVID_INK = "vivid:text-play-tone-ink";
/**
 * The shared `<Button>` in its card's hue. Play pins the brand fill on that
 * button with !important, so these are !important too, and a rule under
 * "A filled button in its card's hue" in play-theme.css lets them win.
 */
export const VIVID_BUTTON_FORCED =
  "vivid:!bg-play-tone vivid:!text-play-tone-fg vivid:shadow-play-3d-tone vivid:hover:shadow-play-3d-tone vivid:active:shadow-none";
/** A tab: the open one is filled with the institute's colour, on a lip. */
export const VIVID_TAB =
  "vivid:data-[state=active]:!bg-play-brand vivid:data-[state=active]:!text-play-brand-fg vivid:data-[state=active]:!shadow-play-2d-brand";
/** A count inside a tab that carries `group`: a white chip on the filled tab. */
export const VIVID_TAB_COUNT =
  "vivid:group-data-[state=active]:bg-white vivid:group-data-[state=active]:text-play-brand-ink";

/* ── The side menu ────────────────────────────────────────────────────────
   Play proper: the open page's row is filled with the institute's colour on
   a lip, and every entry's icon sits on a small square in the entry's hue.
   The square is the icon's own box (an svg takes a background, padding and
   a radius), so the markup is the same in every skin. On the narrow icon
   rail there is no room for a square: the icon is simply drawn in its hue. */

/** The row itself (the menu button): its spacing, and the fill when it is the open page. */
export const VIVID_NAV_ROW =
  // The square is 8px wider than the bare icon, so the row gives 4px back on
  // each side and the title starts where it always did.
  "vivid:gap-2 vivid:px-2 vivid:data-[active=true]:bg-play-brand vivid:data-[active=true]:text-play-brand-fg vivid:data-[active=true]:shadow-play-2d-brand vivid:data-[active=true]:hover:bg-play-brand vivid:data-[active=true]:hover:text-play-brand-fg";
/** The icon: a 32px square that holds a 20px drawing; bare on the icon rail. */
const VIVID_NAV_ICON_BOX =
  "vivid:!size-8 vivid:rounded-lg vivid:p-1.5 vivid:group-data-[collapsible=icon]:!size-6 vivid:group-data-[collapsible=icon]:rounded-none vivid:group-data-[collapsible=icon]:bg-transparent vivid:group-data-[collapsible=icon]:p-0";
/** The icon's classes: tinted in its hue, or white-on-brand on the open page's row. */
export const vividNavIcon = (active: boolean | undefined): string =>
  `${VIVID_NAV_ICON_BOX} ${
    active ? "vivid:bg-white/20 vivid:text-play-brand-fg" : "vivid:bg-play-tone-soft vivid:text-play-tone-ink"
  }`;
