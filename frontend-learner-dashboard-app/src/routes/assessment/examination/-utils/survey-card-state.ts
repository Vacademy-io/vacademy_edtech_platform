/**
 * What a finished assessment card offers the learner.
 *
 * A survey has no marks, so it has neither a report to open nor a result to
 * wait for — but both of the original flags keyed off `result_type`, which on a
 * survey is incidental. The 147 older surveys carry MANUAL (so they showed
 * "Results pending" forever), while a survey created today defaults to
 * AUTO_AFTER_SUBMISSION and would have offered "Show Report" and
 * "Show AI Report" on an unmarked questionnaire.
 */
import { hasNoExpiry, toUtcDate } from "@/utils/assessment-window";

export interface CardResultInput {
  play_mode?: string | null;
  /** Nullable on the wire — older rows carry no result type at all. */
  result_type?: string | null;
  report_release_status?: string | null;
  /** UTC, no zone marker on the wire. Drives AUTO_AFTER_ASSESSMENT_END. */
  bound_end_time?: string | null;
}

/** Result types whose report stays hidden until the admin presses Release Result. */
const HELD_UNTIL_RELEASE_RESULT_TYPES = ["MANUAL", "NO_AUTO_RELEASE"];

/**
 * Mock and practice tests never end (their window closes in 9999), so the
 * backend releases them on submission even when "after the assessment ends"
 * is chosen. Mirrors StudentAttemptService.OPEN_ENDED_PLAY_MODES.
 */
const OPEN_ENDED_PLAY_MODES = ["MOCK", "PRACTICE"];

/**
 * AUTO_AFTER_ASSESSMENT_END: a learner who submits before the end date must not
 * see the result until the window closes. The attempt carries no release status
 * until the hourly job marks it RELEASED, so the end date itself is the gate.
 * Same rule as LearnerReportService.isHeldUntilAssessmentEnd.
 */
export const isHeldUntilAssessmentEnd = (
  info: CardResultInput,
  now: number = Date.now()
): boolean => {
  if (info.result_type !== "AUTO_AFTER_ASSESSMENT_END") return false;
  if (info.report_release_status === "RELEASED") return false;
  if (OPEN_ENDED_PLAY_MODES.includes((info.play_mode ?? "").toUpperCase())) {
    return false;
  }
  const end = toUtcDate(info.bound_end_time);
  // No usable end date: there is nothing to wait for, so do not hold forever.
  if (!end || hasNoExpiry(end)) return false;
  return now <= end.getTime();
};

/**
 * Whether the learner's latest result is still hidden from them.
 * PENDING = held for a teacher on any result type (an uploaded copy, or typed
 * answers the AI is grading); MANUAL and NO_AUTO_RELEASE (auto-marked, but the
 * admin releases by hand) wait for RELEASED; AUTO_AFTER_ASSESSMENT_END
 * waits for the end date.
 */
export const isResultHeld = (
  info: CardResultInput,
  now: number = Date.now()
): boolean =>
  info.report_release_status === "PENDING" ||
  (HELD_UNTIL_RELEASE_RESULT_TYPES.includes(info.result_type ?? "") &&
    info.report_release_status !== "RELEASED") ||
  isHeldUntilAssessmentEnd(info, now);

export const surveyCardState = (
  info: CardResultInput,
  isPast: boolean,
  usedAttempts: number,
  now: number = Date.now()
) => {
  const isSurvey = info.play_mode === "SURVEY";
  const attempted = isPast && usedAttempts > 0;
  const held = isResultHeld(info, now);

  return {
    canShowReport: !isSurvey && attempted && !held,
    resultsPending: !isSurvey && attempted && held,
    surveySubmitted: isSurvey && attempted,
  };
};

/**
 * A live test can be taken again (unlimited or remaining attempts), so its card
 * keeps the start button. When the learner has already finished an attempt and
 * the result is not held, the card also offers that attempt's report.
 */
export const canShowLatestAttemptReport = (
  info: CardResultInput & {
    recent_attempt_status?: string | null;
    last_attempt_id?: string | null;
  },
  usedAttempts: number,
  now: number = Date.now()
): boolean =>
  info.play_mode !== "SURVEY" &&
  usedAttempts > 0 &&
  info.recent_attempt_status === "ENDED" &&
  Boolean(info.last_attempt_id) &&
  !isResultHeld(info, now);

/**
 * A teacher-checked (MANUAL) test whose latest attempt is in. The card says so
 * and asks before a fresh attempt: learners who could not tell their paper had
 * gone in were starting new attempts minutes after submitting, just to upload
 * the same copy again. Not every such attempt carries an uploaded copy (typed
 * or on-screen answers submit too), so callers must not claim one.
 */
export const hasSubmittedManualTest = (
  info: {
    evaluation_type?: string | null;
    play_mode?: string | null;
    recent_attempt_status?: string | null;
  },
  usedAttempts: number
): boolean =>
  (info.evaluation_type ?? "").toUpperCase() === "MANUAL" &&
  info.play_mode !== "SURVEY" &&
  usedAttempts > 0 &&
  info.recent_attempt_status === "ENDED";
