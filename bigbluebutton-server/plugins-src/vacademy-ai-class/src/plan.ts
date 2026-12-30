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
  /** What on it needs this person now, under a name of its own. */
  wanted: string | null;
  waiting: number;
}

const STAGES = new Set(["loading", "waiting", "in", "over", "off"]);

export function newsFrom(data: unknown): News | null {
  if (typeof data !== "object" || data === null) return null;
  const said = data as Record<string, unknown>;
  if (said.from !== FROM_PAGE || typeof said.stage !== "string" || !STAGES.has(said.stage)) return null;
  const waiting = typeof said.waiting === "number" && Number.isFinite(said.waiting) ? Math.max(0, Math.floor(said.waiting)) : 0;
  const wanted = typeof said.wanted === "string" && said.wanted !== "" ? said.wanted.slice(0, 80) : null;
  return { stage: said.stage as News["stage"], aside: said.aside === true, wanted, waiting };
}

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
}

export const NOTHING_YET: Story = { where: null, begun: [], shown: [] };

/**
 * What one piece of news changes. BBB draws no whiteboard under the main part's plugin content, so she only has that
 * part while she gives the class (`aside`: a person has it). Wherever it is, the page is brought into view when the
 * class begins (once, and not over a phone's whole screen) and for each thing that needs this person: once for each,
 * so that closing it is respected.
 */
export function follow(story: Story, news: News, about: { mode: Mode; visible: boolean; phone: boolean }): { story: Story; open: boolean } {
  if (news.stage === "loading") return { story, open: false }; // whatever is there stays there
  if (news.stage === "off") return { story: { ...story, where: null, shown: [] }, open: false };
  const where: Where = about.mode === "ai" && !news.aside ? "main" : "side";
  const moves = where !== story.where;
  const shown = moves || news.wanted === null ? [] : story.shown;
  const first = news.stage === "in" && !story.begun.includes(where);
  const needed = news.wanted !== null && !shown.includes(news.wanted);
  return {
    story: {
      where,
      begun: first ? [...story.begun, where] : story.begun,
      shown: needed ? [...shown, news.wanted as string] : shown,
    },
    open: (moves || !about.visible) && (needed || (first && !(where === "side" && about.phone))),
  };
}

/** Silent this long after loading: the page did not start. Try it again, later each time. */
export const silence = (tries: number): number => Math.min(30_000 * 2 ** tries, 240_000);

/** The languages of the class page. */
const NAMES: Record<string, { name: string; section: string }> = {
  en: { name: "AI teacher", section: "Class" },
  hi: { name: "AI शिक्षक", section: "क्लास" },
  ar: { name: "معلمة الذكاء الاصطناعي", section: "الحصة" },
  es: { name: "Profesora de IA", section: "Clase" },
  fr: { name: "Professeure IA", section: "Cours" },
  ru: { name: "ИИ-учитель", section: "Урок" },
  kk: { name: "ЖИ мұғалімі", section: "Сабақ" },
};

export const wording = (locale: string | null | undefined): { name: string; section: string } =>
  NAMES[(locale ?? "").toLowerCase().split(/[-_]/)[0] ?? ""] ?? (NAMES.en as { name: string; section: string });
