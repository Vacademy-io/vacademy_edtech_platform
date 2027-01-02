import type {
  RespondentSurvey,
  SurveyAnswerIn,
  SurveyQuestion,
  SurveySection,
} from "@/services/survey";

/** What a respondent has entered so far, by question id. */
export interface SurveyAnswerValue {
  optionIds?: string[];
  text?: string;
  number?: number;
}
export type SurveyAnswers = Record<string, SurveyAnswerValue>;

/** Same cap as the server (MAX_TEXT). */
export const SURVEY_MAX_TEXT = 5000;

/** A run of rating statements that share one scale is drawn as ONE grid. */
export type SurveyBlock =
  | { kind: "grid"; key: string; questions: SurveyQuestion[] }
  | { kind: "single"; key: string; question: SurveyQuestion };

const scaleSignature = (q: SurveyQuestion): string =>
  (q.options ?? []).map((o) => o.label.trim().toLowerCase()).join("|");

/** Two or more neighbouring RATING questions with identical options make a grid. */
export function buildSurveyBlocks(questions: SurveyQuestion[]): SurveyBlock[] {
  const blocks: SurveyBlock[] = [];
  let run: SurveyQuestion[] = [];

  const flush = () => {
    if (run.length >= 2) {
      blocks.push({ kind: "grid", key: `grid-${run[0].id}`, questions: run });
    } else if (run.length === 1) {
      blocks.push({ kind: "single", key: run[0].id, question: run[0] });
    }
    run = [];
  };

  for (const q of questions) {
    if (q.type !== "RATING" || (q.options?.length ?? 0) < 2) {
      flush();
      blocks.push({ kind: "single", key: q.id, question: q });
      continue;
    }
    if (run.length > 0 && scaleSignature(run[0]) !== scaleSignature(q)) flush();
    run.push(q);
  }
  flush();
  return blocks;
}

/** Question types whose answer is typed text (a date is sent as text too). */
const TEXT_ANSWER_TYPES = new Set<SurveyQuestion["type"]>([
  "SHORT_TEXT",
  "LONG_TEXT",
  "DATE",
  "EMAIL",
  "PHONE",
  "NUMBER",
  "URL",
]);

/** The contact-style fields whose text has to look like what they ask for. */
export type SurveyFormatType = "EMAIL" | "PHONE" | "NUMBER" | "URL";
const FORMAT_TYPES = new Set<SurveyQuestion["type"]>(["EMAIL", "PHONE", "NUMBER", "URL"]);

// The same rules the server applies, so a person is told before they submit.
export const isValidEmail = (s: string): boolean =>
  s.length <= 254 && /^[^\s@]+@[^\s@]+\.[^\s@]{2,}$/.test(s);

/** 7 to 15 digits with an optional leading +, spaces, dashes, dots and brackets allowed. */
export const isValidPhone = (s: string): boolean => {
  if (s.length > 32 || !/^\+?[0-9()\-\s.]+$/.test(s)) return false;
  const digits = s.replace(/\D/g, "").length;
  return digits >= 7 && digits <= 15;
};

export const isValidNumber = (s: string): boolean =>
  s.length <= 40 && /^[+-]?(\d+\.?\d*|\.\d+)([eE][+-]?\d+)?$/.test(s);

export const isValidUrl = (s: string): boolean => {
  if (s.length > 2000) return false;
  try {
    const u = new URL(s);
    return (u.protocol === "http:" || u.protocol === "https:") && u.hostname.length > 0;
  } catch {
    return false;
  }
};

const FORMAT_CHECKS: Record<SurveyFormatType, (s: string) => boolean> = {
  EMAIL: isValidEmail,
  PHONE: isValidPhone,
  NUMBER: isValidNumber,
  URL: isValidUrl,
};

/** Whether a question has a usable answer. Blank text and an empty pick do not count. */
export function isAnswered(q: SurveyQuestion, a: SurveyAnswerValue | undefined): boolean {
  if (!a) return false;
  if (q.type === "SCALE") return typeof a.number === "number" && !Number.isNaN(a.number);
  if (TEXT_ANSWER_TYPES.has(q.type)) return (a.text ?? "").trim().length > 0;
  return (a.optionIds?.length ?? 0) > 0;
}

export type SurveyIssue =
  | { kind: "required" }
  | { kind: "minSelect"; min: number }
  | { kind: "maxSelect"; max: number }
  | { kind: "tooLong" }
  | { kind: "invalid"; field: SurveyFormatType };

/** The first problem with one question's answer, or null when it is fine. */
export function questionIssue(
  q: SurveyQuestion,
  a: SurveyAnswerValue | undefined,
): SurveyIssue | null {
  if (!isAnswered(q, a)) {
    return q.required ? { kind: "required" } : null;
  }
  if (q.type === "MULTI_CHOICE") {
    const n = a?.optionIds?.length ?? 0;
    if (q.min_select && n < q.min_select) return { kind: "minSelect", min: q.min_select };
    if (q.max_select && n > q.max_select) return { kind: "maxSelect", max: q.max_select };
  }
  if ((q.type === "SHORT_TEXT" || q.type === "LONG_TEXT") && (a?.text ?? "").length > SURVEY_MAX_TEXT) {
    return { kind: "tooLong" };
  }
  if (FORMAT_TYPES.has(q.type)) {
    const field = q.type as SurveyFormatType;
    if (!FORMAT_CHECKS[field]((a?.text ?? "").trim())) return { kind: "invalid", field };
  }
  return null;
}

/** Question id → issue for one section; empty when the page can be left. */
export function sectionIssues(
  section: SurveySection,
  answers: SurveyAnswers,
): Record<string, SurveyIssue> {
  const out: Record<string, SurveyIssue> = {};
  for (const q of section.questions) {
    const issue = questionIssue(q, answers[q.id]);
    if (issue) out[q.id] = issue;
  }
  return out;
}

/** Index of the first section with an unanswered required question, or -1. */
export function firstSectionWithIssue(
  survey: RespondentSurvey,
  answers: SurveyAnswers,
): number {
  return survey.sections.findIndex(
    (s) => Object.keys(sectionIssues(s, answers)).length > 0,
  );
}

/** Seconds a person needs for one question of each kind, for the "about N minutes" line. */
const SECONDS_PER_TYPE: Partial<Record<SurveyQuestion["type"], number>> = {
  RATING: 10,
  SINGLE_CHOICE: 10,
  DROPDOWN: 10,
  SCALE: 10,
  MULTI_CHOICE: 20,
  SHORT_TEXT: 20,
  EMAIL: 20,
  PHONE: 20,
  NUMBER: 10,
  URL: 20,
  DATE: 15,
  LONG_TEXT: 60,
};

/** A rounded-up estimate in whole minutes, at least one. Typing takes far longer than ticking. */
export function estimateMinutes(survey: RespondentSurvey): number {
  let seconds = 0;
  for (const s of survey.sections) for (const q of s.questions) seconds += SECONDS_PER_TYPE[q.type] ?? 15;
  return Math.max(1, Math.ceil(seconds / 60));
}

export function countQuestions(survey: RespondentSurvey): number {
  return survey.sections.reduce((n, s) => n + s.questions.length, 0);
}

export function countAnswered(survey: RespondentSurvey, answers: SurveyAnswers): number {
  return survey.sections.reduce(
    (n, s) => n + s.questions.filter((q) => isAnswered(q, answers[q.id])).length,
    0,
  );
}

/** The request body: only answered questions are sent. */
export function toAnswerPayload(
  survey: RespondentSurvey,
  answers: SurveyAnswers,
): SurveyAnswerIn[] {
  const out: SurveyAnswerIn[] = [];
  for (const s of survey.sections) {
    for (const q of s.questions) {
      const a = answers[q.id];
      if (!isAnswered(q, a)) continue;
      if (q.type === "SCALE") {
        out.push({ question_id: q.id, number: a?.number });
      } else if (TEXT_ANSWER_TYPES.has(q.type)) {
        out.push({ question_id: q.id, text: (a?.text ?? "").trim() });
      } else {
        out.push({ question_id: q.id, option_ids: a?.optionIds ?? [] });
      }
    }
  }
  return out;
}

/** A scale 1..5 as the list of numbers to draw. */
export function scaleValues(q: SurveyQuestion): number[] {
  const min = q.scale_min ?? 1;
  const max = q.scale_max ?? 5;
  const out: number[] = [];
  for (let v = min; v <= max && out.length < 11; v += 1) out.push(v);
  return out;
}
