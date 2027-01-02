/**
 * Side-by-side quiz translation: the course's quiz translation language (any
 * language the platform supports) next to the original, keyed by the rich text
 * id of each question, passage, option and the quiz description.
 *
 * The server sends it only for a quiz whose author turned on "Show translation",
 * in a course that has a quiz translation language, and only translations made
 * from the question as it is now. Explanations are never sent, so nothing here
 * gives an answer away.
 */

export interface QuizTranslation {
  /** Language code ("hi", "de", ...), or null when the quiz shows no translation. */
  locale: string | null;
  /** Its native name ("हिन्दी", "Deutsch"). */
  label: string | null;
  /** Rich text id → translated HTML. */
  translations: Record<string, string>;
  /**
   * The same ids → original HTML. The slide list swaps in a published translation that is in
   * the learner's app language, so the side-by-side view shows the original from here.
   */
  originals: Record<string, string>;
}

export const NO_QUIZ_TRANSLATION: QuizTranslation = {
  locale: null,
  label: null,
  translations: {},
  originals: {},
};

/** Reads the server answer; anything unexpected means "no translation". */
export function parseQuizTranslation(data: unknown): QuizTranslation {
  if (!data || typeof data !== "object") return NO_QUIZ_TRANSLATION;
  const raw = data as Record<string, unknown>;
  const locale = typeof raw.locale === "string" && raw.locale.trim() ? raw.locale.trim() : null;
  if (!locale) return NO_QUIZ_TRANSLATION;
  const translations = stringMap(raw.translations, true);
  const originals = stringMap(raw.originals, false);
  const label = typeof raw.label === "string" && raw.label.trim() ? raw.label.trim() : locale;
  return { locale, label, translations, originals };
}

function stringMap(value: unknown, skipBlank: boolean): Record<string, string> {
  const out: Record<string, string> = {};
  if (value && typeof value === "object") {
    for (const [id, html] of Object.entries(value as Record<string, unknown>)) {
      if (typeof html === "string" && (!skipBlank || html.trim())) out[id] = html;
    }
  }
  return out;
}

/** Scripts written right to left: their translation box flows that way. */
const RTL_LANGUAGES = new Set(["ar", "ur", "fa", "he", "ps", "sd", "ks", "ug", "yi", "dv"]);

export function translationDir(locale: string | null | undefined): "rtl" | undefined {
  return locale && RTL_LANGUAGES.has(locale.split("-")[0]!.toLowerCase()) ? "rtl" : undefined;
}

export function hasQuizTranslation(translation: QuizTranslation): boolean {
  return Boolean(translation.locale) && Object.keys(translation.translations).length > 0;
}

/** The original HTML of one rich text, when the server sent it; null otherwise. */
export function originalFor(
  translation: QuizTranslation,
  richTextId: string | null | undefined
): string | null {
  if (!richTextId) return null;
  return translation.originals[richTextId] ?? null;
}

/** The translated HTML of one rich text, or null. */
export function translationFor(
  translation: QuizTranslation,
  richTextId: string | null | undefined
): string | null {
  if (!richTextId) return null;
  return translation.translations[richTextId] ?? null;
}

/** The learner's own choice to see or hide the translation, kept on this device. */
export const QUIZ_TRANSLATION_VISIBLE_KEY = "quiz_translation_visible";

export function readQuizTranslationVisible(): boolean {
  try {
    return localStorage.getItem(QUIZ_TRANSLATION_VISIBLE_KEY) !== "false";
  } catch {
    return true;
  }
}

export function writeQuizTranslationVisible(visible: boolean): void {
  try {
    localStorage.setItem(QUIZ_TRANSLATION_VISIBLE_KEY, visible ? "true" : "false");
  } catch {
    // Private mode or a full store: the choice lasts for this screen only.
  }
}
