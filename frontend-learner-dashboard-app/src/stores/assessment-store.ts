import { create } from "zustand";
import { Storage } from "@capacitor/storage";
import {
  type QuestionState,
  type AssessmentPreviewData,
  distribution_duration_types,
  type QuestionDto,
} from "../types/assessment";
import { safeParse } from "@/lib/storage";
import {
  CBE_QUESTION_TYPE,
  isCbeAnswerEmpty,
  parseCbeConfig,
  type CbeAnswer,
  type CbeConfig,
} from "@/components/cbe/types";
import {
  effectiveAnswerCommit,
  resolveExamTheme,
} from "@/components/common/questionLiveTest/themes";
import type { AnswerCommit } from "@/types/exam-theme";
import { isForwardSectionStep } from "@/components/common/questionLiveTest/engine/navigation-logic";

const LEGACY_STATE_KEY_PREFIX = "ASSESSMENT_STATE_";

const buildStateKey = (assessmentId: string, attemptId: string) =>
  `ASSESSMENT_STATE_${assessmentId}_${attemptId}`;

const getAssessmentIdFromStorage = async (): Promise<string | null> => {
  const { value } = await Storage.get({ key: "InstructionID_and_AboutID" });
  const parsed = safeParse<{ assessment_id?: string } | null>(value, null);
  return parsed?.assessment_id ?? null;
};

const isQuotaExceeded = (error: unknown): boolean =>
  error instanceof DOMException &&
  (error.name === "QuotaExceededError" ||
    error.name === "NS_ERROR_DOM_QUOTA_REACHED" ||
    error.code === 22);

/**
 * Removes every persisted live-test snapshot except `keepKey`. Each snapshot
 * holds the whole assessment (all question HTML), so a learner who has taken
 * many tests can fill the ~5MB localStorage quota with them.
 */
const purgeOtherAssessmentStates = async (keepKey: string) => {
  const { keys } = await Storage.keys();
  await Promise.all(
    keys
      .filter((key) => key.startsWith(LEGACY_STATE_KEY_PREFIX) && key !== keepKey)
      .map((key) => Storage.remove({ key }))
  );
};

/** Marks a snapshot saved without `assessment` because storage was full. */
const SLIM_SNAPSHOT_FLAG = "__slimSnapshot";

// Logged once per page load; saveState runs every few seconds.
let localSaveSkippedLogged = false;

/** Drops an attempt's local snapshot (current and legacy key) once it is submitted. */
export const removePersistedAssessmentState = async (attemptId: string) => {
  const assessmentId = await getAssessmentIdFromStorage();
  if (assessmentId) {
    await Storage.remove({ key: buildStateKey(assessmentId, attemptId) });
  }
  await Storage.remove({ key: `${LEGACY_STATE_KEY_PREFIX}${attemptId}` });
};

/**
 * Whether a question actually holds an answer, derived from the answer maps.
 *
 * `isAnswered` is bookkeeping kept alongside the answers, so it can drift out of
 * sync with them (a resume that rebuilds one but not the other leaves a question
 * that shows its answer in the question pane while the navigator and the submit
 * summary count it as unattempted). Deriving from the answer itself is the
 * single source of truth — anything restoring state should use this.
 *
 * Non-MCQ answers are stored as a single-element array of free text, so an empty
 * or whitespace-only string must not count as answered.
 */
export const hasAnswerFor = (
  questionId: string,
  answers: Record<string, string[]>,
  codingAnswers: Record<string, { sourceCode?: string }>,
  cbeAnswers?: Record<string, CbeAnswer>,
  /** The question's CBE config, so content identical to its template does not count. */
  cbeConfig?: CbeConfig | null
): boolean => {
  const cbe = cbeAnswers?.[questionId];
  if (cbe && !isCbeAnswerEmpty(cbe, cbeConfig)) return true;

  const coding = codingAnswers?.[questionId];
  if (coding?.sourceCode && coding.sourceCode.trim().length > 0) return true;

  const answer = answers?.[questionId];
  if (!Array.isArray(answer) || answer.length === 0) return false;

  return answer.some(
    (value) => value !== null && value !== undefined && String(value).trim() !== ""
  );
};

/**
 * Whether the current question holds an answer: a chosen option / typed
 * answer, or a CBE workspace holding more than its starting template. The
 * footer uses it to enable "Clear response" and to label the primary button
 * "Save & Next" (answered) or "Next" (not answered).
 * Coding answers are left out on purpose: clearResponse does not touch them
 * (the code editor keeps its own buffer), so enabling Clear would do nothing.
 */
export const canClearResponse = (
  questionId: string | undefined,
  state: {
    assessment: AssessmentPreviewData | null | undefined;
    answers: Record<string, string[]>;
    cbeAnswers: Record<string, CbeAnswer>;
  }
): boolean =>
  !!questionId &&
  hasAnswerFor(
    questionId,
    state.answers,
    {},
    state.cbeAnswers,
    cbeConfigOf(state.assessment, questionId)
  );

/** The learner-safe CBE config of a question in the loaded paper, or null. */
export const cbeConfigOf = (
  assessment: AssessmentPreviewData | null | undefined,
  questionId: string
): CbeConfig | null => {
  for (const section of assessment?.section_dtos ?? []) {
    const question = section.question_preview_dto_list?.find(
      (q) => q.question_id === questionId
    );
    if (question) {
      return question.question_type === CBE_QUESTION_TYPE
        ? parseCbeConfig(question.evaluation_json)
        : null;
    }
  }
  return null;
};

/**
 * How a picked answer is saved for the loaded paper: `auto` (counts at once,
 * the default) or `explicit` (a draft until Save & Next commits it). Comes
 * from the assessment's exam theme; see `themes/layouts.ts`.
 */
export const answerCommitModeOf = (state: {
  assessment: AssessmentPreviewData | null | undefined;
}): AnswerCommit =>
  effectiveAnswerCommit(resolveExamTheme(state.assessment?.exam_interface));

/**
 * The answer the question pane shows: the unsaved draft when there is one,
 * else the saved answer. Drafts exist only in explicit mode, so in auto mode
 * this is always the saved answer.
 */
export const displayedAnswerFor = (
  state: {
    answers: Record<string, string[]>;
    draftAnswers: Record<string, string[]>;
  },
  questionId: string
): string[] | undefined => state.draftAnswers[questionId] ?? state.answers[questionId];

/** `draftAnswers` without one question's entry (the same object when it has none). */
const withoutDraft = (
  draftAnswers: Record<string, string[]>,
  questionId: string | undefined
): Record<string, string[]> => {
  if (!questionId || !(questionId in draftAnswers)) return draftAnswers;
  const next = { ...draftAnswers };
  delete next[questionId];
  return next;
};

interface PdfFile {
  fileId: string;
  fileName: string;
  size: number;
  file: File;
  fileUrl: string;
}

export interface CodingTestCaseResult {
  id: string;
  label?: string;
  visible: boolean;
  passed: boolean;
  stdout?: string;
  expected?: string;
  stderr?: string;
  timeMs?: number;
  memoryKb?: number;
  error?: string | null;
}

export interface CodingAnswerData {
  language: string;
  sourceCode: string;
  // ACCEPTED | PARTIAL | REJECTED | ERROR | TIMED_OUT
  verdict: string;
  passedCount: number;
  totalCount: number;
  score: number;
  totalTimeMs: number;
  peakMemoryKb: number;
  testCaseResults: CodingTestCaseResult[];
  pasteAttemptCount: number;
}

interface SectionTimer {
  timeLeft: number;
  isRunning: boolean;
  hasStarted: boolean;
}

interface AssessmentStore {
  assessment: AssessmentPreviewData | null;
  resetAssessment: () => void;
  currentSection: number;
  currentQuestion: QuestionDto | null;
  currentQuestionIndex: number | null;
  questionStates: Record<string, QuestionState>;
  answers: Record<string, string[]>;
  /**
   * Explicit-commit mode only: picks not yet saved with Save & Next. Never
   * persisted, autosaved or submitted; leaving the question discards it.
   */
  draftAnswers: Record<string, string[]>;
  codingAnswers: Record<string, CodingAnswerData>;
  /** CBE_RESPONSE answers by question id (contract §4 `answer`). */
  cbeAnswers: Record<string, CbeAnswer>;
  /** Blocked pastes (text not copied inside the CBE workspace) by question id. */
  cbePasteAttempts: Record<string, number>;
  sectionTimers: Record<number, SectionTimer>;
  questionTimers: Record<string, number>;
  setAssessment: (assessment: AssessmentPreviewData) => void;
  setCurrentSection: (sectionIndex: number) => void;
  setCurrentQuestion: (question: QuestionDto) => void;
  setQuestionState: (questionId: string, state: Partial<QuestionState>) => void;
  /** Auto mode: saves the answer. Explicit mode: writes the draft only. */
  setAnswer: (questionId: string, answerId: string[]) => void;
  /** Saves the question's draft as its answer (no-op without a draft). */
  commitDraft: (questionId: string) => void;
  /** Throws the question's unsaved draft away. */
  discardDraft: (questionId: string) => void;
  setCodingAnswer: (questionId: string, data: CodingAnswerData) => void;
  incrementCodingPasteAttempt: (questionId: string) => void;
  setCbeAnswer: (questionId: string, answer: CbeAnswer) => void;
  incrementCbePasteAttempt: (questionId: string) => void;
  markForReview: (questionId: string) => void;
  /** Sets (not toggles) the review flag, for "Mark for Review & Next". */
  setMarkedForReview: (questionId: string, value: boolean) => void;
  clearResponse: (questionId: string) => void;
  updateSectionTimer: (sectionIndex: number, timeLeft: number) => void;
  updateQuestionTimer: (questionId: string, timeLeft: number) => void;
  toggleSectionTimer: (sectionIndex: number, isRunning: boolean) => void;
  isSubmitted: boolean;
  submitAssessment: () => void;
  findNextAvailableSection: () => number | null;
  moveToNextAvailableSection: () => void;
  moveToNextQuestion: () => void;
  entireTestTimer: number;
  setEntireTestTimer: (time: number) => void;
  /**
   * The institute added time to this attempt: the paper's duration becomes the attempt's new
   * max time, the whole-test clock gains `wholeTestExtraSeconds` and, on a section-timed paper,
   * the open section's clock gains `sectionExtraSeconds`.
   */
  extendAttemptTime: (
    newDurationMinutes: number,
    wholeTestExtraSeconds: number,
    sectionExtraSeconds: number,
  ) => void;
  updateEntireTestTimer: () => void;
  isSectionComplete: (sectionIndex: number) => boolean;
  isSectionAvailable: (sectionIndex: number) => boolean;
  tabSwitchCount: number;
  incrementTabSwitchCount: () => void;
  /** Set once by the proctoring layer when the admin's violation ceiling is hit; the navbar submits. */
  proctorAutoSubmitRequested: boolean;
  requestProctorAutoSubmit: () => void;
  /**
   * The proctoring layer has switched on for this attempt. The exam then
   * counts focus loss and fullscreen exits, not just hidden tabs. Owned by
   * the layer alone (set while mounted, cleared on unmount); not saved, and
   * not touched by resetAssessment.
   */
  proctoringEnabled: boolean;
  setProctoringEnabled: (enabled: boolean) => void;
  saveState: () => Promise<void>;
  loadState: () => Promise<void>;
  clearPersistedState: () => Promise<void>;
  remoteSaveStatus: "idle" | "saving" | "success" | "failed";
  setRemoteSaveStatus: (status: "idle" | "saving" | "success" | "failed") => void;
  questionStartTime: Record<string, number>;
  setQuestionStartTime: (questionId: string, startTime: number) => void;
  calculateTimeTaken: (questionId: string) => number;
  questionTimeSpent: Record<string, number>;
  initializeQuestionTime: (questionId: string) => void;
  incrementQuestionTime: (questionId: string) => void;
  // PDF file handling for manual evaluation
  pdfFile: PdfFile | null;
  setPdfFile: (file: PdfFile | null) => void;
}

export const useAssessmentStore = create<AssessmentStore>((set, get) => ({
  assessment: null,
  currentSection: 0,
  currentQuestion: null,
  currentQuestionIndex: 0,
  questionStates: {},
  answers: {},
  draftAnswers: {},
  codingAnswers: {},
  cbeAnswers: {},
  cbePasteAttempts: {},
  sectionTimers: {},
  questionTimers: {},
  questionStartTime: {},
  questionTimeSpent: {},
  pdfFile: null,

  resetAssessment: () =>
    set({
      assessment: null,
      currentSection: 0,
      currentQuestion: null,
      currentQuestionIndex: 0,
      questionStates: {},
      answers: {},
      draftAnswers: {},
      codingAnswers: {},
      cbeAnswers: {},
      cbePasteAttempts: {},
      sectionTimers: {},
      questionTimers: {},
      questionStartTime: {},
      questionTimeSpent: {},
      pdfFile: null,
      tabSwitchCount: 0,
      // Else the next test opened without a reload auto-submits on load.
      proctorAutoSubmitRequested: false,
      isSubmitted: false,
    }),

  setPdfFile: (file) => set({ pdfFile: file }),

  setAssessment: (assessment) =>
    set((state) => {
      if (!assessment || !assessment.section_dtos) {
        console.error("Invalid assessment object:", assessment);
        return state;
      }
      const currentQuestion: QuestionDto =
        assessment.section_dtos[0].question_preview_dto_list[0];
      const questionStates: Record<string, QuestionState> = {};
      const sectionTimers: Record<number, SectionTimer> = {};
      const questionTimers: Record<string, number> = {};
      const questionStartTime: Record<string, number> = {};

      assessment.section_dtos.forEach((section, index) => {
        if (
          assessment.distribution_duration ===
          distribution_duration_types.SECTION
        ) {
          const minutes = section.duration;
          sectionTimers[index] = {
            timeLeft: minutes * 60 * 1000,
            isRunning: !assessment.can_switch_section ? index === 0 : false,
            hasStarted: index === 0,
          };
        }

        section.question_preview_dto_list.forEach((question) => {
          // Re-entering an in-progress attempt (the preview screen calls this on
          // mount) must not erase progress: a blind reset here left `answers`
          // populated but every flag false, so the navigator showed "Not Visited"
          // and submission counted answered questions as unattempted. Keep any
          // existing flags and re-derive isAnswered from the answers we hold.
          const previous = state.questionStates[question.question_id];
          questionStates[question.question_id] = {
            isAnswered: hasAnswerFor(
              question.question_id,
              state.answers,
              state.codingAnswers,
              state.cbeAnswers,
              question.question_type === CBE_QUESTION_TYPE
                ? parseCbeConfig(question.evaluation_json)
                : null
            ),
            isVisited: previous?.isVisited ?? false,
            isMarkedForReview: previous?.isMarkedForReview ?? false,
            isDisabled: previous?.isDisabled ?? false,
          };

          if (
            assessment.distribution_duration ===
            distribution_duration_types.QUESTION
          ) {
            const minutes = question.question_duration;
            questionTimers[question.question_id] = minutes * 60 * 1000;
          }
        });
      });

      // Guard against a missing/0/NaN duration. `undefined * 60` is NaN and
      // `0 * 60`/`null * 60` is 0 — both make the live-test timer read as
      // "00:00 / time's up" from the start (the root of the 0-score glitch).
      // Never let a bad duration produce 0/NaN: fall back to any timer already
      // computed for this attempt so we don't clobber a good value.
      const durationMinutes = Number(assessment.duration);
      const entireTestTimer =
        Number.isFinite(durationMinutes) && durationMinutes > 0
          ? durationMinutes * 60
          : state.entireTestTimer > 0
            ? state.entireTestTimer
            : 0;

      return {
        assessment,
        questionStates,
        sectionTimers,
        questionTimers,
        entireTestTimer,
        currentSection: 0,
        currentQuestion,
        questionStartTime,
        // Unsaved picks never survive a (re)load of the paper.
        draftAnswers: {},
      };
    }),

  setCurrentSection: (sectionIndex) =>
    set((state) => {
      if (!state.assessment) return {};

      if (!state.assessment.can_switch_section) {
        const previousSectionsComplete = [...Array(sectionIndex)].every(
          (_, idx) => state.sectionTimers[idx]?.timeLeft === 0
        );
        // Sections without their own clocks open one after another: the step
        // from the open section to the next one is always allowed.
        const forwardStep = isForwardSectionStep(
          false,
          state.sectionTimers,
          state.currentSection,
          sectionIndex
        );
        if (!previousSectionsComplete && !forwardStep) return {};
      }

      const updatedTimers = { ...state.sectionTimers };
      Object.keys(updatedTimers).forEach((key) => {
        const idx = Number(key);
        if (!state.assessment?.can_switch_section) {
          updatedTimers[idx].isRunning = idx === sectionIndex;
        }
      });

      return {
        currentSection: sectionIndex,
        sectionTimers: updatedTimers,
      };
    }),

  setCurrentQuestion: (question) =>
    set((state) => ({
      currentQuestion: question,
      // Leaving a question without saving discards its unsaved pick (explicit
      // mode; there are no drafts in auto mode).
      draftAnswers:
        state.currentQuestion?.question_id === question.question_id
          ? state.draftAnswers
          : withoutDraft(state.draftAnswers, state.currentQuestion?.question_id),
      questionStates: {
        ...state.questionStates,
        [question.question_id]: {
          ...state.questionStates[question.question_id],
          isVisited: true,
        },
      },
      questionStartTime: {
        ...state.questionStartTime,
        [question.question_id]: Date.now(),
      },
    })),

  setQuestionState: (questionId, state) =>
    set((prevState) => ({
      questionStates: {
        ...prevState.questionStates,
        [questionId]: { ...prevState.questionStates[questionId], ...state },
      },
    })),

  setAnswer: (questionId, answerIds) =>
    set((state) => {
      if (answerCommitModeOf(state) === "explicit") {
        return {
          draftAnswers: { ...state.draftAnswers, [questionId]: answerIds },
        };
      }
      return {
        answers: { ...state.answers, [questionId]: answerIds },
        questionStates: {
          ...state.questionStates,
          [questionId]: {
            ...state.questionStates[questionId],
            isAnswered: answerIds.length > 0,
          },
        },
      };
    }),

  commitDraft: (questionId) =>
    set((state) => {
      const pending = state.draftAnswers[questionId];
      if (!pending) return {};
      // A number box holding only "-", "." or "-." has no number in it yet:
      // saving it saves no answer (it would otherwise count as Answered).
      const draft =
        pending.length === 1 && /^(?:-|-?\.)$/.test(pending[0] ?? "") ? [] : pending;
      return {
        answers: { ...state.answers, [questionId]: draft },
        draftAnswers: withoutDraft(state.draftAnswers, questionId),
        questionStates: {
          ...state.questionStates,
          [questionId]: {
            ...state.questionStates[questionId],
            isAnswered: hasAnswerFor(questionId, { [questionId]: draft }, {}),
          },
        },
      };
    }),

  discardDraft: (questionId) =>
    set((state) => {
      const draftAnswers = withoutDraft(state.draftAnswers, questionId);
      return draftAnswers === state.draftAnswers ? {} : { draftAnswers };
    }),

  setCodingAnswer: (questionId, data) =>
    set((state) => ({
      codingAnswers: { ...state.codingAnswers, [questionId]: data },
      questionStates: {
        ...state.questionStates,
        [questionId]: {
          ...state.questionStates[questionId],
          isAnswered: !!data.sourceCode && data.sourceCode.length > 0,
        },
      },
    })),

  setCbeAnswer: (questionId, answer) =>
    set((state) => ({
      cbeAnswers: { ...state.cbeAnswers, [questionId]: answer },
      questionStates: {
        ...state.questionStates,
        [questionId]: {
          ...state.questionStates[questionId],
          // Typing into the workspace means the learner is on this question.
          isVisited: true,
          isAnswered: !isCbeAnswerEmpty(
            answer,
            cbeConfigOf(state.assessment, questionId)
          ),
        },
      },
    })),

  incrementCbePasteAttempt: (questionId) =>
    set((state) => ({
      cbePasteAttempts: {
        ...state.cbePasteAttempts,
        [questionId]: (state.cbePasteAttempts[questionId] || 0) + 1,
      },
    })),

  incrementCodingPasteAttempt: (questionId) =>
    set((state) => {
      const existing = state.codingAnswers[questionId];
      if (existing) {
        return {
          codingAnswers: {
            ...state.codingAnswers,
            [questionId]: {
              ...existing,
              pasteAttemptCount: (existing.pasteAttemptCount || 0) + 1,
            },
          },
        };
      }
      // Counter even if learner hasn't run/submitted yet
      return {
        codingAnswers: {
          ...state.codingAnswers,
          [questionId]: {
            language: "",
            sourceCode: "",
            verdict: "",
            passedCount: 0,
            totalCount: 0,
            score: 0,
            totalTimeMs: 0,
            peakMemoryKb: 0,
            testCaseResults: [],
            pasteAttemptCount: 1,
          },
        },
      };
    }),

  markForReview: (questionId) =>
    set((state) => ({
      questionStates: {
        ...state.questionStates,
        [questionId]: {
          ...state.questionStates[questionId],
          isMarkedForReview:
            !state.questionStates[questionId].isMarkedForReview,
        },
      },
    })),

  setMarkedForReview: (questionId, value) =>
    set((state) => {
      // Guard: a question with no state yet (unlike markForReview, never throws).
      const previous: QuestionState | undefined = state.questionStates[questionId];
      return {
        questionStates: {
          ...state.questionStates,
          [questionId]: previous
            ? { ...previous, isMarkedForReview: value }
            : {
                isAnswered: false,
                isVisited: false,
                isDisabled: false,
                isMarkedForReview: value,
              },
        },
      };
    }),

  clearResponse: (questionId) =>
    set((state) => {
      // Dropping the entry (not storing an empty one) puts the CBE workspace
      // back on each part's starting template.
      const cbeAnswers = { ...state.cbeAnswers };
      delete cbeAnswers[questionId];
      return {
        answers: { ...state.answers, [questionId]: [] },
        draftAnswers: withoutDraft(state.draftAnswers, questionId),
        cbeAnswers,
        questionStates: {
          ...state.questionStates,
          [questionId]: {
            ...state.questionStates[questionId],
            isAnswered: false,
          },
        },
      };
    }),

  updateSectionTimer: (sectionIndex, timeLeft) =>
    set((state) => {
      if (
        state.assessment?.distribution_duration !==
        distribution_duration_types.SECTION
      ) {
        return {};
      }

      const updatedTimers = {
        ...state.sectionTimers,
        [sectionIndex]: {
          ...state.sectionTimers[sectionIndex],
          timeLeft,
        },
      };

      if (timeLeft === 0 && sectionIndex === state.currentSection) {
        const nextSectionIndex = state.findNextAvailableSection();
        if (nextSectionIndex !== null) {
          updatedTimers[nextSectionIndex].isRunning = true;
          const firstQuestion =
            state.assessment?.section_dtos[nextSectionIndex]
              .question_preview_dto_list[0];

          return {
            sectionTimers: updatedTimers,
            currentSection: nextSectionIndex,
            currentQuestion: firstQuestion,
            draftAnswers: withoutDraft(
              state.draftAnswers,
              state.currentQuestion?.question_id
            ),
          };
        } else {
          if (state.entireTestTimer <= 0) {
            return {
              sectionTimers: updatedTimers,
              isSubmitted: true,
            };
          }
        }
      }

      return { sectionTimers: updatedTimers };
    }),

  updateQuestionTimer: (questionId, timeLeft) =>
    set((state) => ({
      questionTimers: {
        ...state.questionTimers,
        [questionId]: timeLeft,
      },
    })),

  toggleSectionTimer: (sectionIndex, isRunning) =>
    set((state) => ({
      sectionTimers: {
        ...state.sectionTimers,
        [sectionIndex]: {
          ...state.sectionTimers[sectionIndex],
          isRunning,
        },
      },
    })),

  isSubmitted: false,
  submitAssessment: () => set({ isSubmitted: true }),

  findNextAvailableSection: () => {
    const state = get();
    if (!state.assessment) return null;

    for (
      let i = state.currentSection + 1;
      i < state.assessment.section_dtos.length;
      i++
    ) {
      if (state.sectionTimers[i]?.timeLeft > 0 && !state.isSectionComplete(i)) {
        return i;
      }
    }

    for (let i = 0; i < state.currentSection; i++) {
      if (state.sectionTimers[i]?.timeLeft > 0 && !state.isSectionComplete(i)) {
        return i;
      }
    }

    return null;
  },

  moveToNextAvailableSection: () => {
    const state = get();
    if (!state.assessment) return;

    if (
      state.assessment?.distribution_duration ===
      distribution_duration_types.SECTION
    ) {
      const currentSectionTimer = state.sectionTimers[state.currentSection];

      if (
        !state.assessment.can_switch_section &&
        currentSectionTimer?.timeLeft > 0
      ) {
        return;
      }

      const updatedTimers = { ...state.sectionTimers };
      if (updatedTimers[state.currentSection]) {
        updatedTimers[state.currentSection].timeLeft = 0;
        updatedTimers[state.currentSection].isRunning = false;
      }

      let nextSection = state.currentSection + 1;
      while (nextSection < state.assessment.section_dtos.length) {
        if (updatedTimers[nextSection]?.timeLeft > 0) {
          updatedTimers[nextSection].isRunning = true;

          set({
            currentSection: nextSection,
            sectionTimers: updatedTimers,
          });

          const firstQuestion =
            state.assessment.section_dtos[nextSection]
              .question_preview_dto_list[0];
          if (firstQuestion) {
            state.setCurrentQuestion(firstQuestion);
          }
          return;
        }
        nextSection++;
      }
    } else {
      const nextSection = state.currentSection + 1;
      if (nextSection < state.assessment.section_dtos.length) {
        set({ currentSection: nextSection });
        const firstQuestion =
          state.assessment.section_dtos[nextSection]
            .question_preview_dto_list[0];
        if (firstQuestion) {
          state.setCurrentQuestion(firstQuestion);
        }
        return;
      }
    }

    if (state.entireTestTimer === 0) {
      set({ isSubmitted: true });
    }
  },

  moveToNextQuestion: () => {
    const state = get();
    const { assessment, currentSection, currentQuestion } = state;
    if (!assessment || !currentQuestion) return;

    const currentSectionQuestions =
      assessment.section_dtos[currentSection].question_preview_dto_list;
    const currentIndex = currentSectionQuestions.findIndex(
      (q) => q.question_id === currentQuestion.question_id
    );

    if (currentIndex < currentSectionQuestions.length - 1) {
      state.setCurrentQuestion(currentSectionQuestions[currentIndex + 1]);
    } else {
      state.moveToNextAvailableSection();
    }
  },

  isSectionComplete: (sectionIndex: number) => {
    const state = get();
    if (!state.assessment) return false;

    const section = state.assessment.section_dtos[sectionIndex];
    if (!section) return false;

    return (
      state.sectionTimers[sectionIndex]?.timeLeft === 0 ||
      section.question_preview_dto_list.every(
        (question) => state.questionStates[question.question_id]?.isAnswered
      )
    );
  },

  isSectionAvailable: (sectionIndex: number) => {
    const state = get();
    if (!state.assessment) return false;

    if (
      state.assessment?.distribution_duration !==
      distribution_duration_types.SECTION
    ) {
      return true;
    }

    if (state.assessment.can_switch_section) {
      return state.sectionTimers[sectionIndex]?.timeLeft > 0;
    }

    return (
      [...Array(sectionIndex)].every(
        (_, idx) => state.sectionTimers[idx]?.timeLeft === 0
      ) && state.sectionTimers[sectionIndex]?.timeLeft > 0
    );
  },

  tabSwitchCount: 0,
  incrementTabSwitchCount: () =>
    set((state) => ({ tabSwitchCount: state.tabSwitchCount + 1 })),

  proctorAutoSubmitRequested: false,
  requestProctorAutoSubmit: () => set({ proctorAutoSubmitRequested: true }),

  proctoringEnabled: false,
  setProctoringEnabled: (enabled) => set({ proctoringEnabled: enabled }),

  entireTestTimer: 0,
  setEntireTestTimer: (time) => set({ entireTestTimer: time }),
  extendAttemptTime: (newDurationMinutes, wholeTestExtraSeconds, sectionExtraSeconds) =>
    set((state) => {
      if (!state.assessment || state.isSubmitted) return {};
      const openSection = state.sectionTimers[state.currentSection];
      const sectionTimers =
        state.assessment.distribution_duration === distribution_duration_types.SECTION &&
        openSection &&
        sectionExtraSeconds > 0
          ? {
              ...state.sectionTimers,
              [state.currentSection]: {
                ...openSection,
                timeLeft: openSection.timeLeft + sectionExtraSeconds * 1000,
              },
            }
          : state.sectionTimers;
      return {
        // The visibility re-sync counts down from duration, so it must carry the new limit.
        assessment: { ...state.assessment, duration: newDurationMinutes },
        entireTestTimer: state.entireTestTimer + Math.max(0, wholeTestExtraSeconds),
        sectionTimers,
      };
    }),

  remoteSaveStatus: "idle",
  setRemoteSaveStatus: (status) => set({ remoteSaveStatus: status }),
  updateEntireTestTimer: () =>
    set((state) => {
      const newTimer = Math.max(0, state.entireTestTimer - 1);
      return { entireTestTimer: newTimer };
    }),

  saveState: async () => {
    const state = get();
    const attemptId = state?.assessment?.attempt_id;
    const assessmentId = await getAssessmentIdFromStorage();

    if (!attemptId || !assessmentId) {
      console.error("Attempt ID or Assessment ID is missing");
      return;
    }

    const dataToSave = {
      assessment: state.assessment,
      currentSection: state.currentSection,
      currentQuestion: state.currentQuestion,
      questionStates: state.questionStates,
      answers: state.answers,
      codingAnswers: state.codingAnswers,
      // Spreadsheet answers can be large (capped at 300 KB each); if they push
      // the snapshot past the storage quota, see the fallbacks below.
      cbeAnswers: state.cbeAnswers,
      cbePasteAttempts: state.cbePasteAttempts,
      sectionTimers: state.sectionTimers,
      questionTimers: state.questionTimers,
      entireTestTimer: state.entireTestTimer,
      tabSwitchCount: state.tabSwitchCount,
      questionStartTime: state.questionStartTime,
      questionTimeSpent: state.questionTimeSpent,
      pdfFile: state.pdfFile
        ? {
            id: state.pdfFile.fileId,
            name: state.pdfFile.fileName,
            // size: state.pdfFile.size,
            fileUrl: state.pdfFile.fileUrl,
          }
        : null,
    };

    const key = buildStateKey(assessmentId, attemptId);
    const value = JSON.stringify(dataToSave);

    try {
      await Storage.set({ key, value });
    } catch (error) {
      if (!isQuotaExceeded(error)) throw error;
      // Storage is full, usually with snapshots of earlier attempts. Clear
      // them and retry once; the server copy stays the source of truth, so a
      // skipped local snapshot must not break the test.
      try {
        await purgeOtherAssessmentStates(key);
        await Storage.set({ key, value });
      } catch {
        // Never leave the OLDER snapshot behind: a reload would restore its
        // stale answers and the next server autosave would overwrite newer
        // work with them. Try a slim snapshot without the paper (loadState
        // re-reads it from "Assessment_questions"); failing that, drop it.
        try {
          const { assessment: _paper, ...slim } = dataToSave;
          void _paper;
          await Storage.set({
            key,
            value: JSON.stringify({ ...slim, [SLIM_SNAPSHOT_FLAG]: true }),
          });
        } catch (slimError) {
          await Storage.remove({ key }).catch(() => undefined);
          if (!localSaveSkippedLogged) {
            localSaveSkippedLogged = true;
            console.warn("saveState: storage full, local snapshot dropped", slimError);
          }
        }
      }
    }
  },

  loadState: async () => {
    const { value } = await Storage.get({ key: "Assessment_questions" });
    const parsedAssessment = safeParse<{ attempt_id?: string } | null>(
      value,
      null
    );
    const attemptId = parsedAssessment?.attempt_id;
    const assessmentId = await getAssessmentIdFromStorage();

    if (!attemptId || !assessmentId) {
      console.error("Attempt ID or Assessment ID is required to load state");
      return;
    }

    const storageKey = buildStateKey(assessmentId, attemptId);
    let { value: savedState } = await Storage.get({ key: storageKey });

    // Backwards compat: migrate from the legacy attempt-only key if present.
    if (!savedState) {
      const legacyKey = `${LEGACY_STATE_KEY_PREFIX}${attemptId}`;
      const { value: legacyValue } = await Storage.get({ key: legacyKey });
      if (legacyValue) {
        savedState = legacyValue;
        await Storage.set({ key: storageKey, value: legacyValue });
        await Storage.remove({ key: legacyKey });
      }
    }

    if (!savedState) return;

    const parsedState = safeParse<Record<string, unknown> | null>(
      savedState,
      null
    );
    if (!parsedState) return;

    // A slim snapshot (saved when storage was full) has no paper: take it
    // from the attempt's stored question payload.
    if (parsedState[SLIM_SNAPSHOT_FLAG]) {
      delete parsedState[SLIM_SNAPSHOT_FLAG];
      if (!parsedAssessment) return;
      parsedState.assessment = parsedAssessment;
    }

    set(parsedState);
  },

  clearPersistedState: async () => {
    const state = get();
    const attemptId = state?.assessment?.attempt_id;
    if (!attemptId) return;

    await removePersistedAssessmentState(attemptId);
  },

  setQuestionStartTime: (questionId: string, startTime: number) =>
    set((state) => ({
      questionStartTime: {
        ...state.questionStartTime,
        [questionId]: startTime,
      },
    })),

  calculateTimeTaken: (questionId: string) => {
    const state = get();
    const startTime = state.questionStartTime[questionId];
    if (!startTime) return 0;
    return Date.now() - startTime;
  },

  initializeQuestionTime: (questionId) =>
    set((state) => ({
      questionTimeSpent: {
        ...state.questionTimeSpent,
        [questionId]: state.questionTimeSpent[questionId] || 0,
      },
    })),

  incrementQuestionTime: (questionId) =>
    set((state) => ({
      questionTimeSpent: {
        ...state.questionTimeSpent,
        [questionId]: (state.questionTimeSpent[questionId] || 0) + 1,
      },
    })),
}));

export default useAssessmentStore;
