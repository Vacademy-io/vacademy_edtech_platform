/**
 * What the plugin decides, apart from BBB and the page: who gets the class
 * page, what its messages mean, and what is shown when. No DOM here, so all of
 * it is tested with plain node (plan.test.ts).
 */

export const FROM_PAGE = "vacademy-ai-class";
export const FROM_MEETING = "vacademy-ai-class-meeting";

/** teacher = a person teaches, she helps in a side panel. ai = she teaches, on the main stage. */
export type Mode = "teacher" | "ai";

export interface Pass {
  /** The page with the person's ticket behind the `#`: it never reaches a server's log. */
  src: string;
  origin: string;
  mode: Mode;
}

interface Row {
  parameter: string;
  value: string;
}

const param = (rows: unknown, name: string): string | null => {
  if (!Array.isArray(rows)) return null;
  const row = rows.find((r: Row | null) => r && r.parameter === name) as Row | undefined;
  return typeof row?.value === "string" && row.value !== "" ? row.value : null;
};

/** This person's way to the class page, from what their join link carried. Null = no AI teacher for them. */
export function passFrom(rows: unknown): Pass | null {
  const ticket = param(rows, "vacademy_ai_class");
  const address = param(rows, "vacademy_ai_class_url");
  const mode = param(rows, "vacademy_ai_class_mode");
  if (!ticket || !address || (mode !== "teacher" && mode !== "ai")) return null;
  try {
    const url = new URL(address);
    if (url.protocol !== "https:") return null;
    url.hash = `t=${encodeURIComponent(ticket)}`;
    return { src: url.toString(), origin: url.origin, mode };
  } catch {
    return null;
  }
}

/** How the page stands: the learner app's `MeetingNews`. */
export interface News {
  stage: "loading" | "waiting" | "in" | "over" | "off";
  /** It belongs beside the meeting now. */
  aside: boolean;
  /**
   * Beside a person's class: they called her, and she is to have the main part for as long as she is at it. (Her own
   * class needs no such word: it has the main part whenever it is not `aside`.)
   */
  staged: boolean;
  /** What on it needs this person now, under a name of its own. */
  wanted: string | null;
  waiting: number;
  /** What the meeting opened it for is done (see `lent`): a phone's screen goes back to the meeting. */
  done: boolean;
}

const STAGES = new Set(["loading", "waiting", "in", "over", "off"]);

export function newsFrom(data: unknown): News | null {
  if (typeof data !== "object" || data === null) return null;
  const said = data as Record<string, unknown>;
  if (said.from !== FROM_PAGE || typeof said.stage !== "string" || !STAGES.has(said.stage)) return null;
  const waiting = typeof said.waiting === "number" && Number.isFinite(said.waiting) ? Math.max(0, Math.floor(said.waiting)) : 0;
  const wanted = typeof said.wanted === "string" && said.wanted !== "" ? said.wanted.slice(0, 80) : null;
  return { stage: said.stage as News["stage"], aside: said.aside === true, staged: said.staged === true, wanted, waiting, done: said.done === true };
}

/** They pressed the page's own way back (see `closable`). */
export const closes = (data: unknown): boolean =>
  typeof data === "object" && data !== null && (data as Record<string, unknown>).from === FROM_PAGE && (data as Record<string, unknown>).close === true;

/** She has called this learner: the hand they raised with the meeting's button goes down. */
export const lowers = (data: unknown): boolean =>
  typeof data === "object" && data !== null && (data as Record<string, unknown>).from === FROM_PAGE && (data as Record<string, unknown>).lower === true;

export const badge = (waiting: number): string | null => (waiting <= 0 ? null : waiting > 99 ? "99+" : String(waiting));

/** main = over the meeting's main part; side = a panel beside the chat. */
export type Where = "main" | "side";

/** What has happened with the page so far. */
export interface Story {
  /** Where its place is. Null = it has none: nothing to show. */
  where: Where | null;
  /** Where it was brought into view as the class began. */
  begun: Where[];
  /** What it was brought into view for already, as long as anything needs this person. */
  shown: string[];
  /**
   * It was put over a phone's whole screen, over the whiteboard too, although this person did not ask for it: it goes
   * away again when what it came for is done.
   */
  lent: boolean;
  /** Beside a person's class: they have called her, and she is at it (over the main part, or kept at the side by what else is there). */
  called: boolean;
  /** Its panel at the side was in view as she was called: it is again when she is done and comes back from the main part. */
  back: boolean;
}

export const NOTHING_YET: Story = { where: null, begun: [], shown: [], lent: false, called: false, back: false };

/** One of what BBB has on its main part, the lowest first (the plugin SDK's `CURRENT_ELEMENT`). */
interface Layer {
  currentElement?: unknown;
  genericContentId?: unknown;
}

/** What BBB puts on its main part beside the whiteboard, as the SDK names it. A camera shared like a screen is a SCREEN_SHARE there. */
const OTHERS = new Set<unknown>(["SCREEN_SHARE", "EXTERNAL_VIDEO", "PINNED_SHARED_NOTES", "GENERIC_CONTENT"]);

/**
 * Whether anything but the whiteboard and she herself (`own`: her id there) is on the meeting's main part: a shared
 * screen, a video, pinned notes, another plugin's page. Whichever of them and her came last would lie over the other.
 */
export const taken = (pile: unknown, own: string): boolean =>
  Array.isArray(pile) &&
  pile.some((layer: Layer | null) => typeof layer === "object" && layer !== null && OTHERS.has(layer.currentElement) && layer.genericContentId !== own);

/**
 * She has left the main part, and BBB still has her on top of it: it draws nothing there then, no whiteboard either. (A
 * plugin that leaves is only dropped when it is marked open: she may have been minimised, and then covered by a shared screen.)
 */
export const leftOnTop = (pile: unknown, own: string): boolean => {
  if (!Array.isArray(pile) || pile.length === 0) return false;
  const top: Layer | null = pile[pile.length - 1];
  return typeof top === "object" && top !== null && top.genericContentId === own;
};

/** Narrower than this and than half the window, or lower than `LOW`, BBB's main part is no stage for her. */
const NARROW = 480;
const LOW = 120;

/**
 * Whether BBB's main part is a stage for her, by the place it gave the page there (null = none). In its 'Focus on video'
 * layout that part is a box under the open side panel, as wide as that panel, and has no width at all without one: she
 * is better off at the side then, as she is wherever else BBB does not draw her.
 */
export const roomy = (place: { width: number; height: number } | null, windowWidth: number): boolean =>
  place !== null && place.height >= LOW && (place.width >= NARROW || place.width * 2 >= windowWidth);

/**
 * What one piece of news changes. BBB draws no whiteboard under the main part's plugin content, so she only has that
 * part while she gives the class (`aside`: a person has it), and beside a person's class while they have called her
 * (`staged`). There a shared screen would lie over her, so while one is shared she stays at the side, where the page is
 * brought into view for her (`shared`: so is anything else that has the main part, see `taken`, and a main part without
 * room for her, see `roomy`). Wherever it is, the
 * page is brought into view when the class begins (once, and not over a phone's whole screen) and for each thing that
 * needs this person: once for each, so that closing it is respected. And a panel that was in view as she was called is
 * in view again when she is done: a learner's way to ask is left as they had it.
 */
export function follow(
  story: Story,
  news: News,
  about: { mode: Mode; visible: boolean; phone: boolean; shared?: boolean }
): { story: Story; open: boolean; close: boolean } {
  if (news.stage === "loading") return { story, open: false, close: false }; // whatever is there stays there
  if (news.stage === "off") return { story: { ...story, where: null, shown: [], lent: false, called: false, back: false }, open: false, close: false };
  const hers = about.mode === "ai" || (news.staged && !about.shared);
  const where: Where = hers && !news.aside ? "main" : "side";
  const moves = where !== story.where;
  const shown = moves || news.wanted === null ? [] : story.shown;
  const first = news.stage === "in" && !story.begun.includes(where);
  const needed = news.wanted !== null && !shown.includes(news.wanted);
  // She is still at it and a shared screen took the main part from her: the page stays in view, now at the side. (Whoever
  // runs the class has the way to stop her on it.)
  const pushed = story.where === "main" && where === "side" && news.staged;
  // Beside a person's class: how they had her panel as she was called, for when she is done. (Not over a phone's whole
  // screen: there the whiteboard comes back. And her own class is as it was: there the page comes to the side for a person.)
  const called = about.mode === "teacher" && news.staged;
  const back = called && (story.called ? story.back : story.where === "side" && about.visible);
  const returns = story.called && !called && story.where === "main" && where === "side" && story.back && !about.phone;
  const open = pushed || returns || ((moves || !about.visible) && (needed || (first && !(where === "side" && about.phone))));
  const lent = where === "side" && about.phone && (open || (story.lent && !moves));
  const close = lent && !open && news.done;
  return {
    story: {
      where,
      begun: first ? [...story.begun, where] : story.begun,
      shown: needed ? [...shown, news.wanted as string] : shown,
      lent: lent && !close,
      called,
      back,
    },
    open,
    close,
  };
}

/**
 * Her panel goes from the side: whether the meeting's side menu goes with it. It does when it was closed before, and opened for that panel
 * alone: the middle is as wide again as it was. On a phone held upright it always does, it would lie over all of the middle there. Without
 * her panel in it the menu is theirs: they closed that, or look at something else.
 */
export const folds = (about: { panelOpen: boolean; openedForIt: boolean; phone: boolean }): boolean =>
  about.panelOpen && (about.openedForIt || about.phone);

/** They closed the page, or opened it themselves: from here on it is theirs. */
export const theirs = (story: Story): Story => (story.lent ? { ...story, lent: false } : story);

export interface Box {
  left: number;
  top: number;
  width: number;
  height: number;
}

/** Beside the meeting the page is as small as the meeting's own text: 14 px where the page has 16. */
const BESIDE = 0.875;
/** BBB leaves 14 px free around what is in a panel, and the page has a margin of its own. (The rest is for pulling the panel wider.) */
const SPREAD = 6;
/** Nobody can use less: on a tablet BBB's panel is a fifth of the screen, and cannot be pulled wider. */
const LEAST = 240;

/** The meeting's window, and what BBB makes of its size. */
export interface Around {
  width: number;
  height: number;
  /** BBB gives a panel the whole screen. */
  phone: boolean;
  /** A phone, held either way. */
  handheld: boolean;
  /** BBB's panel around the place, with the line that names and closes it. */
  panel: Box;
}

export interface Fit extends Box {
  scale: number;
  /** It lies over BBB's own way to close the panel: the page has to have one. */
  closable: boolean;
}

/** Where the page is drawn for the place BBB gave it, and how much smaller than it is made. */
export function fit(place: Box, where: Where, around: Around): Fit {
  const { left, top, width, height } = place;
  if (where === "main" || around.phone) return { left, top, width, height, scale: 1, closable: false };
  // In languages written from the right BBB has its panels there.
  const mirrored = left + width / 2 > around.width / 2;
  if (around.handheld) {
    // Held sideways BBB's panel is a sliver, sometimes with the whiteboard below it: nobody could answer a question
    // there. As on a phone held upright she has the screen while she is open, all of it but the side menu.
    const { panel } = around;
    const from = mirrored ? 0 : panel.left;
    const to = mirrored ? panel.left + panel.width : around.width;
    return { left: from, top: panel.top, width: to - from, height: around.height - panel.top, scale: 1, closable: true };
  }
  const wide = Math.max(width + 2 * SPREAD, LEAST);
  return { left: mirrored ? left + width + SPREAD - wide : left - SPREAD, top, width: wide, height, scale: BESIDE, closable: false };
}

/** Silent this long after loading: the page did not start. Try it again, later each time. */
export const silence = (tries: number): number => Math.min(30_000 * 2 ** tries, 240_000);

interface Words {
  /** For whoever runs the class: who is behind it. */
  teacher: string;
  /** For learners: what it is for. The panel is no different from any other beside a teacher's class. */
  ask: string;
  short: string;
  /** For them once the class is over: it holds how it went. */
  summary: string;
  summaryShort: string;
  section: string;
}

/** The languages of the class page. */
const WORDS: Record<string, Words> = {
  en: { teacher: "AI teacher", ask: "Ask a question", short: "Ask", summary: "Class summary", summaryShort: "Summary", section: "Class" },
  hi: { teacher: "AI शिक्षक", ask: "सवाल पूछें", short: "पूछें", summary: "क्लास का सारांश", summaryShort: "सारांश", section: "क्लास" },
  ar: { teacher: "معلمة الذكاء الاصطناعي", ask: "اطرح سؤالًا", short: "اسأل", summary: "ملخص الحصة", summaryShort: "الملخص", section: "الحصة" },
  es: { teacher: "Profesora de IA", ask: "Hacer una pregunta", short: "Preguntar", summary: "Resumen de la clase", summaryShort: "Resumen", section: "Clase" },
  fr: { teacher: "Professeure IA", ask: "Poser une question", short: "Demander", summary: "Résumé du cours", summaryShort: "Résumé", section: "Cours" },
  ru: { teacher: "ИИ-учитель", ask: "Задать вопрос", short: "Спросить", summary: "Итоги урока", summaryShort: "Итоги", section: "Урок" },
  kk: { teacher: "ЖИ мұғалімі", ask: "Сұрақ қою", short: "Сұрау", summary: "Сабақ қорытындысы", summaryShort: "Қорытынды", section: "Сабақ" },
};

export interface Names {
  /** The entry in the meeting's menu, and the panel it opens. */
  name: string;
  /** The same on a phone's button. */
  short: string;
  section: string;
}

/** What the page is called in the meeting, for this person. */
export function wording(locale: string | null | undefined, staff: boolean, over: boolean): Names {
  const { teacher, ask, short, summary, summaryShort, section } = WORDS[(locale ?? "").toLowerCase().split(/[-_]/)[0] ?? ""] ?? (WORDS.en as Words);
  if (staff) return { name: teacher, short: teacher, section };
  return over ? { name: summary, short: summaryShort, section } : { name: ask, short, section };
}
