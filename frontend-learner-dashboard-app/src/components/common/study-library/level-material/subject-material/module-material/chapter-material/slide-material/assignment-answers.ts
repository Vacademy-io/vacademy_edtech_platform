/**
 * Answers a learner types into an assignment's own questions: what is sent with the
 * submission, and the draft kept on the device while they work.
 */

export interface AssignmentQuestionResponse {
  value: string | string[];
  type: string;
}

export type AssignmentResponseMap = Record<string, AssignmentQuestionResponse>;

/** One answer as admin-core stores it (assignment_slide_tracked.answers_json). */
export interface AssignmentAnswerPayload {
  question_id: string;
  answer_text?: string;
  selected_option_ids?: string[];
}

export interface AssignmentDraft {
  responses: AssignmentResponseMap;
  numerics: Record<string, string>;
}

const OPTION_TYPES = new Set(["MCQS", "MCQM", "TRUE_FALSE"]);
const SINGLE_CHOICE_TYPES = new Set(["MCQS", "TRUE_FALSE"]);
const TEXT_TYPES = new Set(["ONE_WORD", "LONG_ANSWER"]);

export interface AnswerableQuestion {
  id: string;
  question_type?: string;
}

/**
 * The answers worth sending, each read the way its question asks to be answered now: text for
 * one word and long answer, the keypad for numeric, options for MCQ and true/false. A draft
 * value saved while the question had another type is left out.
 */
export function buildAssignmentAnswers(
  questions: AnswerableQuestion[],
  responses: AssignmentResponseMap,
  numerics: Record<string, string>
): AssignmentAnswerPayload[] {
  const answers: AssignmentAnswerPayload[] = [];
  for (const { id, question_type: type = "" } of questions) {
    if (type === "NUMERIC") {
      const numeric = numerics[id];
      if (numeric != null && numeric.trim() !== "") {
        answers.push({ question_id: id, answer_text: numeric.trim() });
      }
      continue;
    }
    const response = responses[id];
    if (!response || response.type !== type) continue;
    if (OPTION_TYPES.has(type)) {
      const raw = Array.isArray(response.value) ? response.value : [response.value];
      let chosen = raw.filter((v) => typeof v === "string" && v !== "");
      if (SINGLE_CHOICE_TYPES.has(type)) chosen = chosen.slice(0, 1);
      if (chosen.length > 0) answers.push({ question_id: id, selected_option_ids: chosen });
    } else if (TEXT_TYPES.has(type) && typeof response.value === "string") {
      if (response.value.trim() !== "") answers.push({ question_id: id, answer_text: response.value });
    }
  }
  return answers;
}

/**
 * The chapter's slide list carries an assignment's question texts (in the learner's language)
 * but not their types or options; the full slide does. Each question keeps its own text and
 * takes the type and options it lacks from the full slide.
 */
export function mergeQuestionDetails<
  Q extends { id: string; question_type?: string; options?: unknown[] },
>(questions: Q[], details: Q[] | undefined): Q[] {
  if (!details || details.length === 0) return questions;
  const byId = new Map(details.map((d) => [d.id, d]));
  return questions.map((q) => {
    const d = byId.get(q.id);
    if (!d) return q;
    return {
      ...q,
      question_type: q.question_type || d.question_type,
      options: q.options && q.options.length > 0 ? q.options : d.options,
    };
  });
}

/** True when some question has text but no type: the full slide is needed to answer it. */
export const needsQuestionDetails = (
  questions: { question_type?: string; text_data?: { content?: string } }[] | undefined
) => (questions ?? []).some((q) => q.text_data?.content && !q.question_type);

export const assignmentDraftKey = (userId: string, slideId: string) =>
  `assignment-draft:${userId}:${slideId}`;

/** The saved draft, or null when there is none or it cannot be read. */
export function loadAssignmentDraft(key: string): AssignmentDraft | null {
  try {
    const raw = localStorage.getItem(key);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<AssignmentDraft>;
    if (!parsed || typeof parsed !== "object") return null;
    return {
      responses: parsed.responses && typeof parsed.responses === "object" ? parsed.responses : {},
      numerics: parsed.numerics && typeof parsed.numerics === "object" ? parsed.numerics : {},
    };
  } catch {
    return null;
  }
}

/** Saves the draft; an empty one is removed. False when the device refused (storage full). */
export function saveAssignmentDraft(key: string, draft: AssignmentDraft): boolean {
  try {
    const empty =
      Object.keys(draft.responses).length === 0 && Object.keys(draft.numerics).length === 0;
    if (empty) localStorage.removeItem(key);
    else localStorage.setItem(key, JSON.stringify(draft));
    return true;
  } catch {
    return false;
  }
}

export function clearAssignmentDraft(key: string): void {
  try {
    localStorage.removeItem(key);
  } catch {
    // nothing to do: the draft simply stays
  }
}
