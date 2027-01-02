/**
 * The text of a quiz's numeric answer box while the learner types.
 *
 * The quiz stores a numeric answer as a number. It used to show that number back in
 * the box on every keystroke, so "0." became 0 and then an empty box ("0" is falsy),
 * "-" became 0 too, and "12." lost its dot: no decimal or negative answer could be
 * typed at all. The typed text is now kept apart from the stored number.
 */

/** Every prefix of a number on the way: '', '-', '.', '0.', '-0.05'. */
export const NUMERIC_DRAFT = /^-?\d*\.?\d*$/;

/** The number a typed draft means, or null while it is empty or only "-" / "." / "-.". */
export const numericDraftValue = (text: string): number | null => {
  const trimmed = text.trim();
  if (trimmed === "" || trimmed === "-" || trimmed === "." || trimmed === "-.") return null;
  const parsed = Number(trimmed);
  return Number.isFinite(parsed) ? parsed : null;
};

/**
 * What the box shows: the learner's draft while it still means the stored answer,
 * otherwise the stored answer itself (0 included). Once the answer changes elsewhere
 * (a reset, a retake, another tab) the stale draft gives way.
 */
export const numericInputText = (draft: string | undefined, answer: unknown): string => {
  const stored = answer === undefined || answer === null ? "" : String(answer);
  if (draft === undefined || draft === stored) return draft ?? stored;
  const meant = numericDraftValue(draft);
  if (meant === null) return stored === "" ? draft : stored;
  return typeof answer === "number" && meant === answer ? draft : stored;
};
