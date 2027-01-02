/**
 * A question an assistant puts to the whole class on the spot, as it is typed
 * into the form and as the teacher wants it. The limits are the teacher's own
 * (she cuts longer text and refuses a single choice).
 */
import type { QuestionNow } from "@/lib/ai-class/protocol";

export const PROMPT_CHARS = 300;
export const OPTION_CHARS = 120;
export const MOST_OPTIONS = 6;
/** The form starts with this many empty choices. */
export const FIRST_OPTIONS = 4;
export const SECONDS_CHOICES: readonly number[] = [15, 20, 30, 45, 60, 90];
export const USUAL_SECONDS = 30;
/** The value of "no right answer" among the choices. */
export const NO_RIGHT = "none";

export interface QuestionDraft {
  prompt: string;
  /** Empty ones are left out. */
  options: string[];
  /** The place of the right choice in `options` as text, or `NO_RIGHT`. */
  right: string;
  seconds: number;
}

/** The form as it is typed: every choice in a field of its own, and the seconds as the list gives them. */
export interface QuestionForm {
  prompt: string;
  options: { text: string }[];
  right: string;
  seconds: string;
}

export const EMPTY_FORM: QuestionForm = {
  prompt: "",
  options: Array.from({ length: FIRST_OPTIONS }, () => ({ text: "" })),
  right: NO_RIGHT,
  seconds: String(USUAL_SECONDS),
};

/** prompt = nothing is asked; one_option = a single choice is no choice; right_empty = the choice marked right is empty. */
export type DraftProblem = "prompt" | "one_option" | "right_empty";

const tidy = (text: string): string => text.split(/\s+/).filter(Boolean).join(" ");

/**
 * No choices = everyone types a short answer; choices with a right one = a
 * marked question; choices without = a poll.
 */
export function questionFrom(draft: QuestionDraft): { question: QuestionNow } | { problem: DraftProblem } {
  const prompt = tidy(draft.prompt).slice(0, PROMPT_CHARS);
  if (!prompt) return { problem: "prompt" };
  const kept = draft.options.map((text, place) => ({ text: tidy(text).slice(0, OPTION_CHARS), place })).filter((o) => o.text);
  if (kept.length === 1) return { problem: "one_option" };
  const options = kept.slice(0, MOST_OPTIONS);
  const question: QuestionNow = { prompt, options: options.map((o) => o.text), seconds: draft.seconds };
  if (draft.right !== NO_RIGHT && options.length > 0) {
    const correct = options.findIndex((o) => String(o.place) === draft.right);
    if (correct < 0) return { problem: "right_empty" };
    question.correct = correct;
  }
  return { question };
}
