/**
 * Pure helpers for the "covered in class" line and progress-bar marker.
 * The server sends 0-based slide indexes; the learner sees 1-based numbers.
 */

export interface CoveredInfo {
  /** 1-based number of the last slide covered in class. */
  slideNo: number;
  /** Slides in the deck. */
  total: number;
}

const asCount = (value: unknown): number | null =>
  typeof value === "number" && Number.isFinite(value) ? Math.floor(value) : null;

/**
 * "Covered up to slide N of M". The deck the learner has open is the truth for
 * M when it is known; the record's total is only the fallback. Returns null when
 * the numbers are unusable, so the caller shows nothing rather than nonsense.
 */
export function coveredInfo(
  maxSlideReached: unknown,
  totalSlides: unknown,
  deckSlideCount?: number
): CoveredInfo | null {
  const max = asCount(maxSlideReached);
  if (max === null || max < 0) return null;
  const deck = asCount(deckSlideCount);
  const total = deck && deck > 0 ? deck : asCount(totalSlides);
  if (!total || total <= 0) return null;
  return { slideNo: Math.min(max + 1, total), total };
}

/**
 * Where the covered point sits on the deck progress bar, as a percentage.
 * The bar tracks build steps, so the point is the last step of the covered
 * slide. `stepSlideIndexes[i]` is the 0-based slide of flat step `i`.
 */
export function coveredProgressPercent(
  stepSlideIndexes: readonly number[],
  coveredSlideIndex: number
): number | null {
  const total = stepSlideIndexes.length;
  if (!total || !Number.isFinite(coveredSlideIndex) || coveredSlideIndex < 0) return null;
  let last = -1;
  for (let i = 0; i < total; i++) {
    if ((stepSlideIndexes[i] as number) <= coveredSlideIndex) last = i;
  }
  if (last < 0) return null;
  if (total === 1) return 100;
  return (last / (total - 1)) * 100;
}

/**
 * The server's timestamp as a Date. Accepts epoch milliseconds or an ISO-like
 * string; a string without a zone is read as UTC (how the backend writes them).
 */
export function parseTaughtAt(raw: unknown): Date | null {
  if (typeof raw === "number" && Number.isFinite(raw)) {
    const d = new Date(raw);
    return Number.isNaN(d.getTime()) ? null : d;
  }
  if (typeof raw !== "string" || raw.trim() === "") return null;
  const text = raw.trim();
  const hasZone = /Z$|[+-]\d{2}:?\d{2}$/i.test(text);
  const d = new Date(hasZone ? text : `${text.replace(" ", "T")}Z`);
  return Number.isNaN(d.getTime()) ? null : d;
}

/** Short day label in the app's language, e.g. "28 Nov"; adds the year when it differs. */
export function formatTaughtDay(date: Date, locale: string, now: Date = new Date()): string {
  const options: Intl.DateTimeFormatOptions = {
    day: "numeric",
    month: "short",
    year: date.getFullYear() === now.getFullYear() ? undefined : "numeric",
  };
  try {
    return new Intl.DateTimeFormat(locale, options).format(date);
  } catch {
    return new Intl.DateTimeFormat("en", options).format(date);
  }
}
