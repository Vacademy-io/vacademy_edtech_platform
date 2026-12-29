/** The part of `Intl.Segmenter` used here; the app's TypeScript library predates it. */
type GraphemeSegmenter = new (
  locale: undefined,
  options: { granularity: "grapheme" },
) => { segment(text: string): Iterable<{ segment: string }> };

/** The first letters of a word as a reader sees them (a Hindi letter keeps its vowel sign). */
function graphemes(text: string): string[] {
  const { Segmenter } = Intl as unknown as { Segmenter?: GraphemeSegmenter };
  if (!Segmenter) return Array.from(text);
  return Array.from(new Segmenter(undefined, { granularity: "grapheme" }).segment(text), (part) => part.segment);
}

/**
 * The two letters on a row's square tile: "Ph" for Physics, "Bo" for Botany.
 * Two words give their initials ("Organic Chemistry" is "OC").
 */
export function monogram(name: string | null | undefined): string {
  const words = (name ?? "").trim().split(/[\s\-_/&,.()]+/).filter(Boolean);
  if (words.length === 0) return "•";
  if (words.length === 1) {
    const [first = "", second = ""] = graphemes(words[0]!);
    return first.toLocaleUpperCase() + second.toLocaleLowerCase();
  }
  return words
    .slice(0, 2)
    .map((word) => (graphemes(word)[0] ?? "").toLocaleUpperCase())
    .join("");
}

/**
 * The code on a chapter card: "CH - 01". The letters come from the institute's
 * own word for the level ("Unit" gives "UN"); a word in a script without
 * capitals is kept whole, since two of its letters would not read as a code.
 */
export function levelCode(term: string, index: number): string {
  const number = String(index).padStart(2, "0");
  const word = term.trim();
  const latin = /^[A-Za-z]{2}/.exec(word);
  return latin ? `${latin[0].toUpperCase()} - ${number}` : `${word} ${number}`.trim();
}
