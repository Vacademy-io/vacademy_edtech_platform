/**
 * The Studio page's search params and their parser. Kept apart from StudioPage.tsx because
 * the /studio and /didac routes read them in `validateSearch`, which loads with the app:
 * importing the parser from the page pulled the whole Studio screen into the first download.
 */
export interface StudioSearch {
  /** Kiosk code (stall screen). */
  k?: string;
  /** Visitor code (phones, from the QR). */
  v?: string;
  /** Topic key of the lesson that just ended. */
  done?: string;
  /** Its title and how many seconds it took to build. */
  t?: string;
  s?: string;
}

export const parseStudioSearch = (search: Record<string, unknown>): StudioSearch => {
  const str = (v: unknown) => (v === undefined || v === null || v === "" ? undefined : String(v));
  return { k: str(search.k), v: str(search.v), done: str(search.done), t: str(search.t), s: str(search.s) };
};
