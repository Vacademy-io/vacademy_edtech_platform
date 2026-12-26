/**
 * Placeholders for the public live-class page templates.
 *
 * One designed template serves every public class: the same markup is filled from each session's own data.
 *   {{session.title}}            text, HTML-escaped
 *   {{session.description_html}} the institute's own rich text, inserted raw (the whole page is sanitised after)
 *   {{#session.cover}}…{{/session.cover}}   kept only when the value is non-empty
 *   {{^session.cover}}…{{/session.cover}}   kept only when the value is empty
 * Unknown placeholders render as ''. Nothing in a template is fixed wording: headings and button text are
 * {{label.*}} placeholders that default from the app's translations and can be overridden per institute.
 */

export const TEMPLATE_LABEL_KEYS = [
  "live_badge",
  "register_heading",
  "register_cta",
  "starts_in",
  "about",
  "date",
  "time",
  "entry",
  "admit",
  "place",
] as const;
export type TemplateLabelKey = (typeof TEMPLATE_LABEL_KEYS)[number];

export type TemplateMode = "default" | "builtin" | "custom" | "site";

/** `LIVE_SESSION_SETTING.publicPage`, as returned by the open registration-data endpoint. */
export interface PublicPageConfig {
  mode: TemplateMode;
  templateId?: string;
  customHtml?: string;
  customCss?: string;
  siteTag?: string;
  pageRoute?: string;
  labels?: Record<string, string>;
}

const BLOCK_NOT_RE = /\{\{\^\s*([\w.]+)\s*\}\}([\s\S]*?)\{\{\/\s*\1\s*\}\}/g;
const BLOCK_RE = /\{\{#\s*([\w.]+)\s*\}\}([\s\S]*?)\{\{\/\s*\1\s*\}\}/g;
const TOKEN_RE = /\{\{\s*([\w.]+)\s*\}\}/g;

/** Tokens whose value is already markup the institute wrote. Everything else is escaped. */
const RAW_TOKENS = new Set(["session.description_html"]);

export const escapeHtml = (s: string): string =>
  s
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;")
    .replace(/'/g, "&#39;");

export const applySessionTokens = (
  html: string,
  tokens: Record<string, string>,
): string =>
  html
    .replace(BLOCK_NOT_RE, (_m, key: string, body: string) =>
      tokens[key] ? "" : body,
    )
    .replace(BLOCK_RE, (_m, key: string, body: string) =>
      tokens[key] ? body : "",
    )
    .replace(TOKEN_RE, (_m, key: string) => {
      const value = tokens[key] ?? "";
      return RAW_TOKENS.has(key) ? value : escapeHtml(value);
    });

/** Which `{{session.*}}` media tokens a template actually uses, so only those need a media-service round trip. */
export const templateUsesToken = (html: string, css: string, token: string) =>
  new RegExp(`\\{\\{\\s*[#^]?\\s*${token.replace(".", "\\.")}\\s*\\}\\}`).test(
    `${html}\n${css}`,
  );

export interface SessionTokenInput {
  title?: string | null;
  subject?: string | null;
  /** Start as an ISO instant, already converted to the viewer's timezone. */
  startIso?: string | null;
  descriptionHtml?: string | null;
  coverUrl?: string | null;
  thumbnailUrl?: string | null;
  hasMusic?: boolean;
  /** "Room 4, Main Block, Floor 2" — empty for an online class. */
  location?: string | null;
  mapUrl?: string | null;
  /** "₹499" — empty for a free class. */
  price?: string | null;
  instituteName?: string | null;
  instituteLogoUrl?: string | null;
  labels: Record<TemplateLabelKey, string> & Record<string, string>;
  /** Shown as the entry fee of a free class. */
  freeLabel: string;
  /** Formats; injected so the tokens stay testable and follow the app's locale. */
  format: {
    date: (iso: string) => string;
    dateShort: (iso: string) => string;
    month: (iso: string) => string;
    dayNum: (iso: string) => string;
    weekday: (iso: string) => string;
    time: (iso: string) => string;
    timezone: () => string;
  };
}

const orEmpty = (v: string | null | undefined) => (v ?? "").trim();

/** A live class saved without a subject stores the placeholder "NONE": treat it as no subject. */
const realSubject = (v: string | null | undefined) => {
  const s = orEmpty(v);
  return ["none", "null", "undefined", "-"].includes(s.toLowerCase()) ? "" : s;
};

export const buildSessionTokens = (
  input: SessionTokenInput,
): Record<string, string> => {
  const iso = orEmpty(input.startIso);
  const when = (f: (iso: string) => string) => (iso ? f(iso) : "");
  const background = orEmpty(input.thumbnailUrl) || orEmpty(input.coverUrl);
  const tokens: Record<string, string> = {
    "session.title": orEmpty(input.title),
    "session.subject": realSubject(input.subject),
    "session.date": when(input.format.date),
    "session.date_short": when(input.format.dateShort),
    "session.month": when(input.format.month),
    "session.day_num": when(input.format.dayNum),
    "session.weekday": when(input.format.weekday),
    "session.time": when(input.format.time),
    "session.timezone": iso ? input.format.timezone() : "",
    "session.location": orEmpty(input.location),
    "session.map_url": orEmpty(input.mapUrl),
    "session.price": orEmpty(input.price),
    "session.entry": orEmpty(input.price) || input.freeLabel,
    "session.cover": orEmpty(input.coverUrl),
    "session.thumbnail": orEmpty(input.thumbnailUrl),
    "session.background": background,
    "session.music": input.hasMusic ? "1" : "",
    // The institute's own rich text. Wrapped so images in it are sized by the template base styles.
    "session.description_html": orEmpty(input.descriptionHtml)
      ? `<div class="vx-rich">${orEmpty(input.descriptionHtml)}</div>`
      : "",
    "institute.name": orEmpty(input.instituteName),
    "institute.logo": orEmpty(input.instituteLogoUrl),
  };
  for (const [key, value] of Object.entries(input.labels)) {
    tokens[`label.${key}`] = value;
  }
  return tokens;
};

/** Institute label overrides win over the translated defaults; only known keys, only non-blank strings. */
export const mergeLabels = (
  defaults: Record<TemplateLabelKey, string>,
  overrides?: Record<string, string> | null,
): Record<TemplateLabelKey, string> => {
  const out = { ...defaults };
  for (const key of TEMPLATE_LABEL_KEYS) {
    const v = overrides?.[key];
    if (typeof v === "string" && v.trim()) out[key] = v.trim();
  }
  return out;
};

/**
 * Base rules every template renders on top of. The page sits in a shadow root with no app stylesheet, so browser
 * defaults apply (lists keep bullets, headings stay bold); these only size the images and embeds an institute puts
 * inside its description.
 */
export const TEMPLATE_BASE_CSS = `
:host{display:block}
.vx-rich img{max-width:100%;height:auto;display:block;border-radius:14px;margin:14px 0}
.vx-rich video,.vx-rich iframe,.vx-rich table{max-width:100%}
.vx-rich table{display:block;overflow-x:auto}
`;
