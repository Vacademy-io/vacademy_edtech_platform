import { QUESTION_TYPES, type QuestionDto } from "@/types/assessment";
import { parseHtmlToString } from "@/lib/utils";

/**
 * How a survey section is drawn. A run of single-choice statements that share
 * one answer scale (the 1-5 agree/disagree rows of a culture survey) becomes
 * ONE grid instead of a page per statement; everything else is a single card.
 */
export type SurveyBlock =
  | { kind: "grid"; key: string; questions: QuestionDto[] }
  | { kind: "single"; key: string; question: QuestionDto };

/** Plain text of an option, used to decide whether two scales are the same. */
export const optionLabel = (html: string): string =>
  parseHtmlToString(html).trim();

const scaleSignature = (q: QuestionDto): string =>
  [...(q.options ?? [])]
    .sort((a, b) => a.option_order - b.option_order)
    .map((o) => optionLabel(o.text.content).toLowerCase())
    .join("|");

/** A statement is gridable when it is single choice with a real scale. */
const isScaleQuestion = (q: QuestionDto): boolean =>
  q.question_type === QUESTION_TYPES.MCQS && (q.options?.length ?? 0) >= 3;

/** Two or more neighbours with the same scale make a grid. */
export function buildSurveyBlocks(questions: QuestionDto[]): SurveyBlock[] {
  const ordered = [...questions].sort(
    (a, b) => a.question_order - b.question_order,
  );
  const blocks: SurveyBlock[] = [];
  let run: QuestionDto[] = [];

  const flush = () => {
    if (run.length >= 2) {
      blocks.push({ kind: "grid", key: `grid-${run[0].question_id}`, questions: run });
    } else if (run.length === 1) {
      blocks.push({ kind: "single", key: run[0].question_id, question: run[0] });
    }
    run = [];
  };

  for (const q of ordered) {
    if (!isScaleQuestion(q)) {
      flush();
      blocks.push({ kind: "single", key: q.question_id, question: q });
      continue;
    }
    if (run.length > 0 && scaleSignature(run[0]) !== scaleSignature(q)) flush();
    run.push(q);
  }
  flush();
  return blocks;
}

/** Options in the order the author set them. */
export const sortedOptions = (q: QuestionDto) =>
  [...(q.options ?? [])].sort((a, b) => a.option_order - b.option_order);

/**
 * A 0-10 style scale: every option is a short number. It is drawn as one row
 * of number buttons, not a list of eleven rows.
 */
export const isNumberScale = (q: QuestionDto): boolean => {
  const opts = sortedOptions(q);
  return (
    q.question_type === QUESTION_TYPES.MCQS &&
    opts.length >= 5 &&
    opts.every((o) => /^\d{1,2}$/.test(optionLabel(o.text.content)))
  );
};
