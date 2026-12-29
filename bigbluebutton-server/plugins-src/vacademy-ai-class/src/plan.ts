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

export interface News {
  stage: "loading" | "waiting" | "in" | "over" | "off";
  wanted: boolean;
  waiting: number;
}

const STAGES = new Set(["loading", "waiting", "in", "over", "off"]);

export function newsFrom(data: unknown): News | null {
  if (typeof data !== "object" || data === null) return null;
  const said = data as Record<string, unknown>;
  if (said.from !== FROM_PAGE || typeof said.stage !== "string" || !STAGES.has(said.stage)) return null;
  const waiting = typeof said.waiting === "number" && Number.isFinite(said.waiting) ? Math.max(0, Math.floor(said.waiting)) : 0;
  return { stage: said.stage as News["stage"], wanted: said.wanted === true, waiting };
}

export const badge = (waiting: number): string | null => (waiting <= 0 ? null : waiting > 99 ? "99+" : String(waiting));

export interface Shown {
  /** There is a place for the page in the meeting. */
  place: boolean;
  /** Bring it into view now. */
  open: boolean;
  badge: string | null;
}

/**
 * What one piece of news changes. The panel is opened when the class begins
 * (once, and not over a phone's whole screen) and each time something begins
 * that needs this person; never again and again while that lasts, so that
 * closing it is respected.
 */
export function follow(before: News | null, news: News, about: { visible: boolean; phone: boolean; begun: boolean }): Shown {
  const place = news.stage === "waiting" || news.stage === "in" || news.stage === "over";
  const begins = news.stage === "in" && !about.begun && !about.phone;
  const needed = news.wanted && before?.wanted !== true;
  return { place, open: place && !about.visible && (begins || needed), badge: about.visible ? null : badge(news.waiting) };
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
