import React, { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { addReviewItemsFromActiveSlide, type ReviewItem } from "@/services/review-queue";
import { useTranslation } from "react-i18next";
import type { TFunction } from "i18next";
import { CheckCircle, ListChecks } from "@phosphor-icons/react";
import QuizTimer from "./QuizTimer";
import QuizTimeWarning from "./QuizTimeWarning";
import { MyInput } from "@/components/design-system/input";
import { MyButton } from "@/components/design-system/button";
import { Textarea } from "@/components/ui/textarea";
import { useSubmitQuizSlideActivityLog } from "@/services/study-library/tracking-api/submit-quiz-slide-activity-log";
import { QuizSlideActivityLogPayload } from "@/types/quiz-slide-activity-log";
import { getUserId } from "@/constants/getUserId";
import { v4 as uuidv4, v5 as uuidv5 } from "uuid";
import { toast } from "sonner";
import { trackOrQueue, isNetworkError } from "@/lib/offline/events/track-or-queue";
import QuizReview from "./QuizReview";
import { isMultiSelectQuestion, partialCreditFraction } from "./quiz-scoring";
import { numericToleranceVerdict } from "./numeric-answer-match";
import { NUMERIC_DRAFT, numericDraftValue, numericInputText } from "./numeric-draft";
import { useGetQuizSlideActivityLogs } from "@/services/study-library/tracking-api/get-quiz-slide-activity-logs";
import { getStudentDisplaySettings } from "@/services/student-display-settings";
import confetti from "canvas-confetti";
import katex from "katex";
import "katex/dist/katex.css";
import { useQueryClient } from "@tanstack/react-query";
import type { Slide } from "@/hooks/study-library/use-slides";
import { useSelectedSessionStore } from "@/stores/study-library/selected-session-store";
import { useQuizActiveStore } from "@/stores/study-library/quiz-active-store";
import { refreshProgressAfterSubmit as invalidateProgressCaches } from "@/utils/study-library/tracking/refreshProgressAfterSubmit";
import {
  clearQuizSession,
  quizAttemptEnd,
  quizNeedsStart,
  quizSecondsLeft,
  quizSessionKey,
  readOwnQuizSession,
  readQuizSession,
  writeQuizSession,
  type QuizSession,
} from "./quiz-session";
import { QuizAttemptScreenGuard, QuizStartCard, QuizTimeUpCard } from "./quiz-start-card";
import { QUESTION_SETTLE_MS } from "./press-settle";
import { useFunTheme } from "@/hooks/use-fun-theme";
import { FunQuizQuestion, FunQuizTimer } from "./fun-quiz/FunQuizQuestion";
import { FunQuizEmpty, FunQuizTimeWarning } from "./fun-quiz/FunQuizCards";
import {
  checkAnswerRequestBody,
  feedbackFromLocalKey,
  feedbackFromServer,
  isNumericQuestion,
  numericAnswerMatches,
  optionFeedbackState,
  type InstantFeedback,
} from "./quiz-instant-feedback";
import { QuizInstantFeedbackPanel } from "./quiz-instant-feedback-panel";
import { checkQuizAnswer } from "@/services/study-library/tracking-api/check-quiz-answer";
import {
  getQuizCbeResults,
  gradeQuizCbe,
  type QuizCbeResults,
} from "@/services/study-library/tracking-api/quiz-cbe-grading";
import { cbeQuizResponseJson, cbeStateWantsGrading, isCbeQuizQuestion, parseCbeRow } from "./quiz-cbe";
import { QuizCbeQuestion, type QuizCbeQuestionHandle } from "./quiz-cbe-question";
import { sanitizeContentHtml } from "@/lib/sanitize-content-html";
import { fetchQuizTranslation } from "@/services/study-library/tracking-api/get-quiz-translation";
import {
  NO_QUIZ_TRANSLATION,
  hasQuizTranslation,
  originalFor,
  readQuizTranslationVisible,
  translationFor,
  writeQuizTranslationVisible,
  type QuizTranslation,
} from "./quiz-translation";
import { QuizOptionTranslation, QuizSideBySide, QuizTranslationToggle } from "./quiz-translation-view";

interface Option {
  id: string;
  /** id = the option's rich text id, used to find its side-by-side translation. */
  text: { id?: string; content: string };
}

interface Question {
  id: string;
  parent_rich_text?: {
    id?: string;
    type?: string;
    content?: string;
  }; // Passage for comprehension questions
  text?: {
    id?: string;
    type?: string;
    content?: string;
  } | string; // Question text (always present)
  text_data?: {
    id?: string;
    type?: string;
    content?: string;
  }; // Alternative field name for question text
  options: Option[];
  question_type?: string;
  auto_evaluation_json?: string;
  marks?: number | null;
  negative_marking?: number | null;
  /** The author's explanation, shown by study-mode quizzes once a question is checked. */
  explanation_text?: {
    id?: string;
    type?: string;
    content?: string;
  };
}

export interface ScoreCard {
  earned: number;
  totalMarks: number;
  correct: number;
  /** Not fully correct, but earned a share of the marks (partial-marking quizzes). */
  partial?: number;
  wrong: number;
  skipped: number;
  /** Spreadsheet & Written Response answers still waiting for their AI check (0 marks so far). */
  pending?: number;
}

interface QuizViewerProps {
  /** The slide this quiz belongs to. Attempts and the running clock are kept per slide. */
  slideId: string;
  title?: string;
  description?: string | null;
  questions: Question[];
  onAnswer: (questionId: string, selectedOptionId: string | number | string[]) => void;
  onComplete?: () => void;
  timeLimitMinutes?: number | null;
  marksPerQuestion?: number;
  defaultNegativeMarking?: number;
  /** Multiple-correct questions earn a share of their marks for a subset of the key. */
  partialMarking?: boolean;
  passPercentage?: number | null;
  reAttemptCount?: number | null;
  /**
   * Study mode ("show answer after each question"): the learner checks each answer and
   * sees right or wrong, the correct answer and the explanation; the answer then locks.
   */
  showAnswerAfterEachQuestion?: boolean;
  /**
   * Side-by-side translation: the author turned on "Show translation" for this quiz, so the
   * course's quiz translation (if any) is shown next to each question, passage and option.
   */
  showTranslation?: boolean;
}

const getBaseQuestionTypeDescriptions = (t: TFunction): Record<string, string> => ({
  MCQS: t("quizViewer.questionTypeDescriptions.mcqs"),
  MCQM: t("quizViewer.questionTypeDescriptions.mcqm"),
  NUMERIC: t("quizViewer.questionTypeDescriptions.numeric"),
  ONE_WORD: t("quizViewer.questionTypeDescriptions.oneWord"),
  TEXT: t("quizViewer.questionTypeDescriptions.text"),
  LONG_ANSWER: t("quizViewer.questionTypeDescriptions.longAnswer"),
  TRUE_FALSE: t("quizViewer.questionTypeDescriptions.trueFalse"),
  MATCH: t("quizViewer.questionTypeDescriptions.match"),
  FILL_IN_THE_BLANK: t("quizViewer.questionTypeDescriptions.fillInTheBlank"),
  CBE_RESPONSE: t("cbeSlide.typeLabel"),
});

const formatQuestionTypeLabel = (type: string | undefined, t: TFunction) => {
  if (!type) return t("quizViewer.questionTypeDescriptions.genericQuestion");
  return type
    .split("_")
    .filter(Boolean)
    .map((word) => word.charAt(0).toUpperCase() + word.slice(1).toLowerCase())
    .join(" ");
};

type AnswerValue = string | number | string[] | undefined;

const buildSelectedOptions = (
  q: Question,
  answer: AnswerValue,
): Array<{ id: string; name: string }> => {
  if (answer == null || (typeof answer === "string" && answer.trim() === "")) {
    return [];
  }
  const lookup = (id: string) =>
    q.options?.find((o) => o.id === id)?.text?.content ?? id;
  if (Array.isArray(answer)) {
    return answer.map((id) => ({ id, name: lookup(id) }));
  }
  if (typeof answer === "string" && q.options?.some((o) => o.id === answer)) {
    return [{ id: answer, name: lookup(answer) }];
  }
  const stringified = String(answer);
  return [{ id: stringified, name: stringified }];
};

const getCorrectOptionIds = (q: Question): string[] => {
  if (!q.auto_evaluation_json) return [];
  try {
    const parsed = JSON.parse(q.auto_evaluation_json);
    if (!Array.isArray(parsed.correctAnswers)) return [];
    // Backend may store correct answers as option indices (numbers) OR option IDs (strings).
    const first = parsed.correctAnswers[0];
    if (typeof first === "number" && q.options?.length) {
      return parsed.correctAnswers
        .map((idx: number) => q.options?.[idx]?.id ?? String(idx))
        .map(String);
    }
    return parsed.correctAnswers.map(String);
  } catch {
    return [];
  }
};

const isAnswerCorrect = (q: Question, answer: AnswerValue): boolean => {
  if (answer == null || (typeof answer === "string" && answer.trim() === "")) return false;
  const correct = getCorrectOptionIds(q);
  if (correct.length === 0) return false;
  if (Array.isArray(answer)) {
    const ans = answer.map(String);
    return ans.length === correct.length && correct.every((c) => ans.includes(c));
  }
  return isSingleAnswerCorrect(q, String(answer), correct);
};

// On a multiple-correct question a lone option id must match the WHOLE key: picking
// one of two correct options is not a correct answer. Single-select questions keep
// accepting any keyed option (an author may key two options as both acceptable).
// A numeric question with a ± tolerance is judged on that (null = no tolerance, old rule).
// Without one it also matches as a number (12.5 = "12.50"), as the server and the
// study-mode check grade it; an answer that matched as text before still does.
const isSingleAnswerCorrect = (q: Question, answer: string, correct: string[]): boolean =>
  numericToleranceVerdict(q.question_type, q.auto_evaluation_json, answer) ??
  (isMultiSelectQuestion(q.question_type)
    ? correct.length === 1 && correct[0] === answer
    : correct.includes(answer) ||
      (isNumericQuestion(q.question_type) && numericAnswerMatches(answer, correct)));

/**
 * Single-answer questions go to the learner's review queue once the attempt is
 * sent: wrong or skipped ones come back tomorrow, right ones in a week. Questions
 * marked by AI (spreadsheet, written) and multi-answer ones are left out.
 */
const queueQuizForReview = (qs: Question[], finalAnswers: Record<string, AnswerValue>, slideId: string) => {
  const items: ReviewItem[] = [];
  for (const q of qs) {
    if (isCbeQuizQuestion(q) || isMultiSelectQuestion(q.question_type)) continue;
    const correct = getCorrectOptionIds(q);
    const options = q.options ?? [];
    if (correct.length !== 1 || options.length < 2) continue;
    const idx = options.findIndex((o) => String(o.id) === correct[0]);
    if (idx < 0) continue;
    const front = typeof q.text === "string" ? q.text : q.text_data?.content ?? q.text?.content ?? "";
    if (!front.trim()) continue;
    const answer = finalAnswers[q.id];
    items.push({
      key: String(q.id),
      kind: "MCQ",
      front,
      back: q.explanation_text?.content || undefined,
      options: options.map((o) => o.text?.content ?? ""),
      correct_index: idx,
      answered_correct: answer != null && isAnswerCorrect(q, answer),
    });
  }
  void addReviewItemsFromActiveSlide(items, slideId);
};

const getQuestionTypeDescription = (type: string | undefined, t: TFunction): string => {
  const baseDescriptions = getBaseQuestionTypeDescriptions(t);
  if (!type) {
    return baseDescriptions.MCQS;
  }

  const directMatch = baseDescriptions[type];
  if (directMatch) {
    return directMatch;
  }

  if (type.startsWith("C")) {
    const baseType = type.slice(1);
    const baseDescription = baseDescriptions[baseType];
    if (baseDescription) {
      return t("quizViewer.questionTypeDescriptions.comprehensionPrefix", {
        description: baseDescription,
      });
    }
  }

  return formatQuestionTypeLabel(type, t);
};





export const QuizViewer: React.FC<QuizViewerProps> = ({
  slideId,
  title,
  description,
  questions,
  onAnswer,
  onComplete,
  timeLimitMinutes,
  marksPerQuestion = 1,
  defaultNegativeMarking = 0,
  partialMarking = false,
  passPercentage,
  reAttemptCount,
  showAnswerAfterEachQuestion = false,
  showTranslation = false,
}) => {
  const { t } = useTranslation("libraryCommonB");
  // The Fun skin draws its own question screen and result; every other skin is unchanged.
  // A quiz with a spreadsheet question keeps the standard screen, which has room for the grid.
  const funTheme = useFunTheme();
  const hasCbe = useMemo(() => (questions ?? []).some(isCbeQuizQuestion), [questions]);
  const isFun = funTheme && !hasCbe;
  const timeLimitSeconds = timeLimitMinutes && timeLimitMinutes > 0 ? timeLimitMinutes * 60 : 0;
  const needsStart = quizNeedsStart(timeLimitMinutes, reAttemptCount);
  // Already submitted on this device. Read before the first paint so a finished
  // quiz opens on its review, not on a frame of something else.
  const [submittedAnswers] = useState<QuizSession["answers"] | null>(() => {
    const chapterId = new URLSearchParams(window.location.search).get("chapterId") || "";
    try {
      return JSON.parse(localStorage.getItem(`quiz_answers_${slideId}_${chapterId}`) || "null");
    } catch {
      return null;
    }
  });
  // The attempt in progress. An existing one resumes directly with its own clock.
  const [session, setSession] = useState<QuizSession | null>(() =>
    needsStart && !submittedAnswers ? readQuizSession(slideId) : null
  );
  // The clock has run out, on screen or while the learner was away. From here
  // the attempt can only be submitted: the questions do not come back.
  const [timeUp, setTimeUp] = useState<"submitting" | "failed" | null>(() =>
    session &&
    timeLimitSeconds > 0 &&
    quizSecondsLeft(session.startedAt, timeLimitSeconds, Date.now()) <= 0
      ? "submitting"
      : null
  );
  // Where the attempt had got to, within the questions the quiz has now.
  const resumeAt = Math.min(session?.current ?? 0, Math.max((questions?.length ?? 1) - 1, 0));
  const [current, setCurrent] = useState(resumeAt);
  const [answers, setAnswers] = useState<{ [questionId: string]: string | number | string[] }>(
    submittedAnswers ?? session?.answers ?? {}
  );
  const [numericErrors, setNumericErrors] = useState<{ [questionId: string]: string }>({});
  // What the learner typed in each numeric box ("0.", "-"); the answer itself stays a number.
  const [numericDrafts, setNumericDrafts] = useState<{ [questionId: string]: string }>({});
  // Wherever the answers are replaced as a whole (new attempt, retake, another learner,
  // another tab), the boxes start from those answers, not from the last attempt's text.
  const resetNumericInputs = () => {
    setNumericDrafts({});
    setNumericErrors({});
  };
  // Study mode: questions checked in this attempt (their answers are locked) and what each showed.
  const [checkedIds, setCheckedIds] = useState<string[]>(() =>
    submittedAnswers ? [] : session?.checked ?? []
  );
  const [feedbackById, setFeedbackById] = useState<Record<string, InstantFeedback>>({});
  const [checking, setChecking] = useState(false);
  const [isSubmitting, setIsSubmitting] = useState(false);
  const [showFullPassage, setShowFullPassage] = useState(false);
  const [showReview, setShowReview] = useState(!!submittedAnswers);
  const [moveOnlyOnCorrectAnswer, setMoveOnlyOnCorrectAnswer] = useState(false);
  const [celebrateOnQuizComplete, setCelebrateOnQuizComplete] = useState(true);
  const [showReportAndCorrectAnswers, setShowReportAndCorrectAnswers] = useState(true);
  const [passed, setPassed] = useState<boolean | null>(null);
  const [currentUserId, setCurrentUserId] = useState<string | undefined>(undefined);
  const [userResolved, setUserResolved] = useState(false);
  const [showIncorrectNotice, setShowIncorrectNotice] = useState(false);
  const [showWarning, setShowWarning] = useState(false);
  const timerExpiredRef = useRef(false);
  // Real time the learner has spent on this attempt so the reported "Time
  // Spent" reflects actual engagement, not a fake 1 minute. A timed attempt counts
  // from Start, since its clock kept running. An untimed one resumed later counts
  // what it had spent so far, not the days in between. One without a session
  // counts from mount.
  const activityStartRef = useRef<number>(
    session
      ? timeLimitSeconds > 0
        ? session.startedAt
        : Date.now() - session.spentMs
      : Date.now()
  );
  // Keep a ref to always-current answers so the timer's stale closure gets the latest values
  const answersRef = useRef(answers);
  useEffect(() => { answersRef.current = answers; }, [answers]);
  const [scoreCard, setScoreCard] = useState<ScoreCard | null>(null);
  // The attempt submitted from this screen. Its review shows the learner's own answers until the
  // refetched attempt list has it, so a slow refetch never shows an older attempt's result.
  const [justSubmittedAttemptId, setJustSubmittedAttemptId] = useState<string | null>(null);
  // Spreadsheet & Written Response: marked by AI after the submit (POST .../quiz-slide/cbe/grade).
  const [cbeResults, setCbeResults] = useState<QuizCbeResults | null>(null);
  const [cbeChecking, setCbeChecking] = useState(false);
  /** The attempt whose CBE answers this viewer is grading or showing. */
  const cbeAttemptRef = useRef<string | null>(null);
  /** The attempt whose CBE results were already asked for on opening the review. */
  const cbeLoadedForRef = useRef<string | null>(null);
  const cbePollRef = useRef<number | null>(null);
  const cbeQuestionRef = useRef<QuizCbeQuestionHandle>(null);

  const submitQuizMutation = useSubmitQuizSlideActivityLog();
  const queryClient = useQueryClient();
  const { selectedSession } = useSelectedSessionStore();

  // Side-by-side translation, asked for only when the quiz has it switched on.
  const [quizTranslation, setQuizTranslation] = useState<QuizTranslation>(NO_QUIZ_TRANSLATION);
  const [translationVisible, setTranslationVisible] = useState<boolean>(readQuizTranslationVisible);
  useEffect(() => {
    setQuizTranslation(NO_QUIZ_TRANSLATION);
    if (!showTranslation) return;
    let active = true;
    const params = new URLSearchParams(window.location.search);
    const packageSessionId =
      (params.get("sessionId") || "").trim() || params.get("courseId") || selectedSession?.id || "";
    fetchQuizTranslation(slideId, packageSessionId)
      .then((translation) => {
        if (active) setQuizTranslation(translation);
      })
      .catch(() => {
        // No translation is shown; the quiz itself works as before.
      });
    return () => {
      active = false;
    };
    // selectedSession is only a fallback for the batch; a change of it alone does not refetch.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [showTranslation, slideId]);
  const toggleTranslation = () => {
    setTranslationVisible((visible) => {
      writeQuizTranslationVisible(!visible);
      return !visible;
    });
  };

  // Resolve userId for attempt tracking query
  useEffect(() => {
    getUserId().then((id) => {
      setCurrentUserId(id || undefined);
      setUserResolved(true);
      // A session left by someone else on a shared device is not this learner's.
      const opened = readQuizSession(slideId);
      if (opened?.userId && id && opened.userId !== id) {
        setSession(null);
        setAnswers({});
        resetNumericInputs();
        setCurrent(0);
        setTimeUp(null);
        setCheckedIds([]);
        setFeedbackById({});
      }
    });
    // Once per viewer: each slide mounts its own.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, []);

  // Flag the quiz as active while this viewer is mounted so the floating
  // chatbot button moves up, clear of the Next/Finish controls (bottom-right).
  // Cleared on unmount (slide navigation).
  const setQuizActive = useQuizActiveStore((state) => state.setActive);
  useEffect(() => {
    setQuizActive(true);
    return () => setQuizActive(false);
  }, [setQuizActive]);
  const currentSlideIdForAttempts = slideId;
  const attemptLogsQuery = useGetQuizSlideActivityLogs(currentUserId, currentSlideIdForAttempts);

  // Attempts already consumed (server-recorded). `reAttemptCount` is the TOTAL
  // attempt cap for this quiz (consistent with assignment-slide.tsx); when it is
  // null, attempts are unlimited.
  const usedAttempts = attemptLogsQuery.data?.length ?? 0;
  const attemptsExhausted = reAttemptCount != null && usedAttempts >= reAttemptCount;
  const attemptLogsLoaded = !attemptLogsQuery.isLoading && attemptLogsQuery.data !== undefined;
  // Only a capped quiz has to wait for the count. A failed or offline lookup
  // settles too: the count is then unknown and the server still records submits.
  const attemptsPending = reAttemptCount != null && (!userResolved || attemptLogsQuery.isLoading);

  // Once logs have loaded, if the user has no attempts left, force the
  // review screen so they can never re-enter the answer-collection UI.
  useEffect(() => {
    if (attemptLogsLoaded && attemptsExhausted) {
      setShowReview(true);
      setTimeUp(null);
      clearQuizSession(slideId);
      setSession(null);
    }
  }, [attemptLogsLoaded, attemptsExhausted, slideId]);

  // Keep the attempt's answers and position with its start time, so coming back
  // to it loses neither.
  useEffect(() => {
    if (session) {
      writeQuizSession(slideId, {
        ...session,
        answers,
        current,
        spentMs: Date.now() - activityStartRef.current,
        ...(showAnswerAfterEachQuestion && { checked: checkedIds }),
      });
    }
  }, [session, answers, current, slideId, showAnswerAfterEachQuestion, checkedIds]);

  // Take over an attempt that is already running on this device. It keeps its
  // own clock and its own id, wherever it was started.
  const joinSession = (running: QuizSession) => {
    activityStartRef.current =
      timeLimitSeconds > 0 ? running.startedAt : Date.now() - running.spentMs;
    timerExpiredRef.current = false;
    setShowReview(false);
    setAnswers(running.answers);
    resetNumericInputs();
    setCheckedIds(running.checked ?? []);
    setFeedbackById({});
    setCurrent(Math.min(running.current, Math.max((questions?.length ?? 1) - 1, 0)));
    setSession(running);
    if (
      timeLimitSeconds > 0 &&
      quizSecondsLeft(running.startedAt, timeLimitSeconds, Date.now()) <= 0
    ) {
      setTimeUp("submitting");
    }
  };

  // Another tab can start or finish this attempt while this one is open. Follow
  // it, so a start screen left open never starts a second clock and a finished
  // attempt cannot be answered again here.
  useEffect(() => {
    if (!needsStart) return;
    const answersKey = `quiz_answers_${slideId}_${getUrlParams().chapterId}`;
    const onStorage = (e: StorageEvent) => {
      if (e.key === answersKey && e.newValue) {
        try {
          setAnswers(JSON.parse(e.newValue));
          resetNumericInputs();
          setSession(null);
          setTimeUp(null);
          setShowReview(true);
        } catch {
          // A damaged record says nothing about this attempt.
        }
        queryClient.invalidateQueries({ queryKey: ["quiz-slide-activity-logs", currentUserId, slideId] });
      } else if (e.key === quizSessionKey(slideId)) {
        if (e.newValue === null) {
          queryClient.invalidateQueries({ queryKey: ["quiz-slide-activity-logs", currentUserId, slideId] });
        } else if (!session && !showReview) {
          const running = readOwnQuizSession(slideId, currentUserId);
          if (running) joinSession(running);
        }
      }
    };
    window.addEventListener("storage", onStorage);
    return () => window.removeEventListener("storage", onStorage);
    // joinSession and getUrlParams read nothing beyond these and the props.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [needsStart, slideId, session, showReview, currentUserId, queryClient]);

  // ✅ Helper: Restore 100% for ALL completed quizzes from localStorage
  const restoreLocalStorageCompletions = useCallback((chapterId: string) => {
    queryClient.setQueryData<Slide[]>(["slides", chapterId], (oldSlides) => {
      if (!oldSlides) return oldSlides;

      return oldSlides.map((slide) => {
        // Check if this slide has completed answers in localStorage
        const storageKey = `quiz_answers_${slide.id}_${chapterId}`;
        const hasStoredAnswers = localStorage.getItem(storageKey);

        // If quiz is completed, ensure 100%
        if (hasStoredAnswers && slide.source_type === 'QUIZ') {
          return { ...slide, percentage_completed: 100 };
        }

        return slide;
      });
    });
  }, [queryClient]);

  // Cache invalidation moved to @/utils/study-library/tracking/refreshProgressAfterSubmit
  // so other slide-type submit paths (e.g. coding-question) can reuse it.
  // Quiz still needs its own wrapper to also run the localStorage-based 100%
  // restore, which is quiz-specific.
  const refreshProgressAfterSubmit = useCallback(async (chapterIdToRefresh: string) => {
    await invalidateProgressCaches(queryClient, chapterIdToRefresh);
    restoreLocalStorageCompletions(chapterIdToRefresh);
  }, [queryClient, restoreLocalStorageCompletions]);

  // Helpers: decode HTML entities and render KaTeX spans
  const decodeHtml = (input: string): string => {
    const textarea = document.createElement("textarea");
    textarea.innerHTML = input;
    return textarea.value || textarea.textContent || "";
  };

  const renderHtmlWithMath = (html: string | undefined | null): string => {
    if (!html) return "";
    // If the string is HTML-escaped (contains &lt;), decode it first
    const decoded = html.includes("&lt;") ? decodeHtml(html) : html;
    try {
      const parser = new DOMParser();
      const doc = parser.parseFromString(decoded, "text/html");
      // Basic hardening: strip script tags
      doc.querySelectorAll("script").forEach((s) => s.remove());
      // Find math spans and render using KaTeX
      const mathNodes = doc.querySelectorAll("span.math-inline, span.math-display");
      mathNodes.forEach((node) => {
        const tex = node.getAttribute("data-latex") || node.getAttribute("latex") || node.textContent || "";
        const display = node.classList.contains("math-display");
        try {
          const rendered = katex.renderToString(tex, { displayMode: display, throwOnError: false });
          node.innerHTML = rendered;
        } catch {
          // ignore rendering errors, leave original content
        }
      });
      return sanitizeContentHtml(doc.body.innerHTML);
    } catch {
      return sanitizeContentHtml(decoded);
    }
  };

  // Load student display settings (specifically courseSettings.quiz.moveOnlyOnCorrectAnswer)
  useEffect(() => {
    getStudentDisplaySettings(false)
      .then((s) => {
        const flag = s?.courseSettings?.quiz?.moveOnlyOnCorrectAnswer ?? false;
        setMoveOnlyOnCorrectAnswer(Boolean(flag));
        const celebrate = s?.courseSettings?.quiz?.celebrateOnQuizComplete ?? true;
        setCelebrateOnQuizComplete(Boolean(celebrate));
        const showReport = s?.courseSettings?.quiz?.showReportAndCorrectAnswers ?? true;
        setShowReportAndCorrectAnswers(Boolean(showReport));
      })
      .catch(() => {
        setMoveOnlyOnCorrectAnswer(false);
        setCelebrateOnQuizComplete(true);
        setShowReportAndCorrectAnswers(true);
      });
  }, []);

  // ✅ Load answers from localStorage on mount AND when slide changes
  useEffect(() => {
    const { chapterId } = getUrlParams();
    console.log("🔄 [QuizViewer] useEffect triggered - checking slide:", { slideId, chapterId });
    
    if (!slideId || !chapterId) {
      console.log("⚠️ [QuizViewer] Missing slideId or chapterId");
      return;
    }

    // ✅ STEP 1: Restore 100% for ALL completed quizzes using helper function
    console.log("🔄 [QuizViewer] Restoring all localStorage completions...");
    restoreLocalStorageCompletions(chapterId);
    console.log("✅ [QuizViewer] All completed quizzes restored to 100%");

    // ✅ STEP 2: Check if CURRENT slide has stored answers
    const storageKey = `quiz_answers_${slideId}_${chapterId}`;
    const storedAnswers = localStorage.getItem(storageKey);
    console.log("🔍 [QuizViewer] Checking for stored answers:", { 
      storageKey, 
      found: !!storedAnswers,
      slideId,
      chapterId
    });

    // If we have stored answers for CURRENT slide, show review
    if (storedAnswers) {
      console.log("✅ [QuizViewer] Found stored answers for current slide - showing Quiz Review");
      try {
        const parsedAnswers = JSON.parse(storedAnswers);
        console.log("✅ [QuizViewer] Parsed answers from localStorage:", parsedAnswers);
        setAnswers(parsedAnswers);
        setShowReview(true);
      } catch (e) {
        console.error("❌ [QuizViewer] Failed to parse stored answers:", e);
      }
    } else {
      console.log("ℹ️ [QuizViewer] No stored answers - quiz not completed yet, resetting state");
      // ✅ Reset state when navigating to a different quiz that hasn't been completed
      setAnswers(session?.answers ?? {});
      resetNumericInputs();
      setShowReview(false);
      setCurrent(resumeAt);
    }
    // Runs on arrival; the session it reads is the one this viewer opened with.
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [queryClient, questions, restoreLocalStorageCompletions]);

  // Helper to get URL params
  const getUrlParams = () => {
    const urlParams = new URLSearchParams(window.location.search);
    
    /**
     * IMPORTANT: In the study library flow, courseId IS the package session ID.
     * The slides route always has courseId in the URL, so we use that as the primary source.
     * 
     * Fallback order (only for backward compatibility):
     * 1. sessionId (if explicitly provided and non-empty)
     * 2. courseId (primary - always present in study library routes)
     * 3. selectedSession from store (for edge cases)
     */
    const courseId = urlParams.get("courseId") || "";
    const sessionId = urlParams.get("sessionId") || "";
    const sessionFromStore = selectedSession?.id || "";
    
    // Use sessionId only if it's explicitly provided and non-empty
    const packageSessionId = (sessionId && sessionId.trim()) || courseId || sessionFromStore;
    
    return {
      slideId,
      chapterId: urlParams.get("chapterId") || "",
      moduleId: urlParams.get("moduleId") || "",
      subjectId: urlParams.get("subjectId") || "",
      packageSessionId,
    };
  };

  // The single quiz payload builder, shared by the "Finish" button and the
  // timer-expiry auto-submit.
  //
  // The Finish path used to have its own version that sent
  // `{answer: <optionId>}` with response_status "SUBMITTED" for every question.
  // The server stores that status verbatim, so a learner who scored 16/18 was
  // recorded as having got nothing right — which is what the AI report, the
  // marks-by-subject report and the pulse weak-area queries all then read.
  // The server now grades from the answer key rather than trusting this, but
  // there is no reason for the two paths to disagree in the first place.
  const buildQuizPayload = async (
    finalAnswers: typeof answers
  ): Promise<QuizSlideActivityLogPayload> => {
    queueQuizForReview(questions, finalAnswers, slideId);
    const userId = (await getUserId()) || "";
    const now = Date.now();
    return {
      id: session?.attemptId ?? uuidv4(),
      source_id: slideId,
      source_type: "QUIZ",
      user_id: userId,
      slide_id: slideId,
      start_time_in_millis: activityStartRef.current,
      end_time_in_millis: quizAttemptEnd(activityStartRef.current, timeLimitSeconds, now),
      percentage_watched: 100,
      videos: [],
      documents: [],
      question_slides: [],
      assignment_slides: [],
      video_slides_questions: [],
      new_activity: true,
      concentration_score: {
        id: uuidv4(),
        concentration_score: 100,
        tab_switch_count: 0,
        pause_count: 0,
        answer_times_in_seconds: [],
      },
      quiz_sides: questions.map((q) => {
        const answer = finalAnswers[q.id];
        const questionName =
          typeof q.text === "string"
            ? q.text
            : q.text_data?.content ?? q.text?.content ?? "";
        if (isCbeQuizQuestion(q)) {
          // Marked by AI on the server after the submit: no key here, and no marks claimed.
          const answered = typeof answer === "string" && answer.trim() !== "";
          return {
            id: session ? uuidv5(q.id, session.attemptId) : uuidv4(),
            response_json: cbeQuizResponseJson(
              questionName,
              answer,
              q.marks != null ? q.marks : marksPerQuestion,
            ),
            response_status: answered ? "SUBMITTED" : "SKIPPED",
            activity_id: slideId,
            question_id: q.id,
          };
        }
        const selectedOptions = buildSelectedOptions(q, answer);
        const correctIds = getCorrectOptionIds(q);
        const correctOptions = correctIds.map((id) => ({
          id,
          name: q.options?.find((o) => o.id === id)?.text?.content ?? id,
        }));
        const qMaxMarks = q.marks != null ? q.marks : marksPerQuestion;
        const qNeg = q.negative_marking != null ? q.negative_marking : defaultNegativeMarking;
        const isAnswered =
          answer != null && !(typeof answer === "string" && answer.trim() === "");
        const correct = isAnswered && isAnswerCorrect(q, answer);
        const partial =
          !correct && isAnswered && partialMarking ? partialCreditFraction(answer, correctIds) : 0;
        const earnedMarks = correct
          ? qMaxMarks
          : partial > 0
            ? qMaxMarks * partial
            : isAnswered
              ? -qNeg
              : 0;
        const responseStatus = !isAnswered ? "SKIPPED" : correct ? "CORRECT" : "WRONG";
        return {
          id: session ? uuidv5(q.id, session.attemptId) : uuidv4(),
          response_json: JSON.stringify({
            questionName,
            selectedOptions,
            correctOptions,
            marks: earnedMarks,
            maxMarks: qMaxMarks,
            isCorrect: correct,
            isPartial: partial > 0,
            questionType: q.question_type ?? "",
          }),
          response_status: responseStatus,
          activity_id: slideId,
          question_id: q.id,
        };
      }),
    };
  };

  // Submit an attempt whose time is up, once it is known that an attempt is still
  // available. Retrying goes back through "submitting".
  const submitTimeUpRef = useRef<(() => void) | null>(null);
  const timeUpSendingRef = useRef(false);
  useEffect(() => {
    if (timeUp !== "submitting" || !userResolved || attemptsPending || timeUpSendingRef.current) return;
    timeUpSendingRef.current = true;
    submitTimeUpRef.current?.();
  }, [timeUp, userResolved, attemptsPending]);

  const currentQuestion = questions?.[current];
  const total = questions?.length || 0;
  const questionType = currentQuestion?.question_type || "MCQS";
  const questionTypeDescription = useMemo(
    () => getQuestionTypeDescription(questionType, t),
    [questionType, t]
  );
  // Derive correct answers from auto_evaluation_json
  const correctAnswers = useMemo<(string | number)[]>(() => {
    const q = currentQuestion;
    if (!q?.auto_evaluation_json) return [];
    try {
      const parsed = JSON.parse(q.auto_evaluation_json);
      if (Array.isArray(parsed.correctAnswers)) {
        // If numbers represent indices, map to option ids
        if (typeof parsed.correctAnswers[0] === "number" && q.options?.length) {
          return parsed.correctAnswers.map((idx: number) => q.options[idx]?.id ?? idx);
        }
        return parsed.correctAnswers;
      }
      if (typeof parsed.correctAnswers === "string" || typeof parsed.correctAnswers === "number") {
        return [parsed.correctAnswers];
      }
      if (parsed.data) {
        if (typeof parsed.data.answer === "string" || typeof parsed.data.answer === "number") {
          return [parsed.data.answer];
        }
        if (parsed.data.answer && typeof parsed.data.answer === "object" && typeof parsed.data.answer.content === "string") {
          return [parsed.data.answer.content];
        }
      }
    } catch {
      // ignore parsing errors
    }
    return [];
  }, [currentQuestion]);

  const isCurrentAnswerCorrect = useMemo(() => {
    // If there are no correct answers available, don't block progression
    if (!correctAnswers || correctAnswers.length === 0) return true;
    if (!currentQuestion) return true;

    const userAns = answers[currentQuestion.id];
    if (userAns == null || (typeof userAns === "string" && userAns.trim() === "")) return false;

    // Multiple answers
    if (Array.isArray(userAns)) {
      const asStrings = userAns.map((x) => String(x));
      const correctAsStrings = correctAnswers.map((x) => String(x));
      if (asStrings.length !== correctAsStrings.length) return false;
      // Set equality
      return correctAsStrings.every((c) => asStrings.includes(c));
    }

    // Single answer (a numeric question with a ± tolerance is judged on that; without one
    // it also matches as a number, as in isSingleAnswerCorrect)
    const keyed = correctAnswers.map((x) => String(x));
    return (
      numericToleranceVerdict(currentQuestion.question_type, currentQuestion.auto_evaluation_json, userAns) ??
      (keyed.includes(String(userAns)) ||
        (isNumericQuestion(currentQuestion.question_type) && numericAnswerMatches(userAns, keyed)))
    );
  }, [answers, correctAnswers, currentQuestion]);

  // Study mode: mark from the key the app holds; ask the server only when it was withheld.
  const resolveFeedback = useCallback(
    async (q: Question, answer: AnswerValue): Promise<InstantFeedback> => {
      const local = feedbackFromLocalKey(q, answer);
      if (local) return local;
      const response = await checkQuizAnswer(
        checkAnswerRequestBody(slideId, q.id, q.question_type, answer)
      );
      return feedbackFromServer(q.question_type, answer, response);
    },
    [slideId]
  );

  // A resumed attempt knows which questions were checked but not what they showed.
  useEffect(() => {
    if (!showAnswerAfterEachQuestion || !currentQuestion) return;
    const id = currentQuestion.id;
    if (!checkedIds.includes(id) || feedbackById[id]) return;
    let cancelled = false;
    resolveFeedback(currentQuestion, answersRef.current[id])
      .then((feedback) => {
        if (!cancelled) setFeedbackById((prev) => ({ ...prev, [id]: feedback }));
      })
      .catch(() => {
        // The answer stays locked; Next still works without the feedback.
      });
    return () => {
      cancelled = true;
    };
  }, [showAnswerAfterEachQuestion, currentQuestion, checkedIds, feedbackById, resolveFeedback]);

  // --- Spreadsheet & Written Response: the AI check after the submit -------------------
  const stopCbePolling = useCallback(() => {
    if (cbePollRef.current !== null) {
      window.clearTimeout(cbePollRef.current);
      cbePollRef.current = null;
    }
  }, []);
  useEffect(() => stopCbePolling, [stopCbePolling]);

  /** Another call is still grading (another tab, or a check started before a reload): read back until it lands. */
  const pollCbeResults = useCallback(
    (attemptId: string, round = 0) => {
      stopCbePolling();
      if (round >= 15) return;
      cbePollRef.current = window.setTimeout(async () => {
        cbePollRef.current = null;
        if (cbeAttemptRef.current !== attemptId) return;
        try {
          const result = await getQuizCbeResults(slideId, attemptId);
          if (cbeAttemptRef.current !== attemptId) return;
          setCbeResults(result);
          if (result.questions.some((q) => q.state === "EVALUATING" || q.state === "PENDING")) {
            pollCbeResults(attemptId, round + 1);
          } else {
            queryClient.invalidateQueries({ queryKey: ["quiz-slide-activity-logs", currentUserId, slideId] });
          }
        } catch {
          pollCbeResults(attemptId, round + 1);
        }
      }, 8000);
    },
    [slideId, queryClient, currentUserId, stopCbePolling],
  );

  /** Grades the attempt's CBE answers that are not marked yet; the review shows each one's progress. */
  const runCbeGrading = useCallback(
    async (attemptId: string) => {
      cbeAttemptRef.current = attemptId;
      cbeLoadedForRef.current = attemptId;
      stopCbePolling();
      setCbeChecking(true);
      try {
        const { chapterId, packageSessionId } = getUrlParams();
        const result = await gradeQuizCbe({
          slide_id: slideId,
          attempt_id: attemptId,
          chapter_id: chapterId || undefined,
          package_session_id: packageSessionId || undefined,
        });
        if (cbeAttemptRef.current !== attemptId) return;
        setCbeResults(result);
        // The marks are on the attempt now: the review's score reads them from the attempt logs.
        queryClient.invalidateQueries({ queryKey: ["quiz-slide-activity-logs", currentUserId, slideId] });
        if (result.questions.some((q) => q.state === "EVALUATING")) pollCbeResults(attemptId);
      } catch {
        // The answers are recorded; show where they stand and let the learner ask again.
        try {
          const result = await getQuizCbeResults(slideId, attemptId);
          if (cbeAttemptRef.current === attemptId) setCbeResults(result);
        } catch {
          // The review falls back to the recorded rows.
        }
      } finally {
        if (cbeAttemptRef.current === attemptId) setCbeChecking(false);
      }
    },
    // getUrlParams reads the URL and the session store, never stale state.
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [slideId, queryClient, currentUserId, stopCbePolling, pollCbeResults],
  );

  /**
   * After a submit: the review now belongs to this attempt. When it reached the server,
   * grade the CBE answers the learner wrote; one queued offline is graded when the review
   * is next opened online.
   */
  const afterSubmitCbe = (attemptId: string, finalAnswers: typeof answers, reachedServer: boolean) => {
    if (!hasCbe) return;
    stopCbePolling();
    cbeAttemptRef.current = attemptId;
    cbeLoadedForRef.current = null;
    setCbeResults(null);
    setCbeChecking(false);
    const anyWritten = (questions ?? []).some(
      (q) => isCbeQuizQuestion(q) && typeof finalAnswers[q.id] === "string" && String(finalAnswers[q.id]).trim() !== "",
    );
    if (!anyWritten) return;
    if (reachedServer) {
      void runCbeGrading(attemptId);
    } else {
      // Not on the server yet: nothing to read back until the queued submit syncs.
      cbeLoadedForRef.current = attemptId;
      toast.info(t("quizCbe.savedOffline"));
    }
  };

  /** Saves the spreadsheet cell still being typed in on the question on screen. */
  const withCommittedCbe = (base: typeof answers): typeof answers => {
    const question = questions?.[current];
    if (!question || !isCbeQuizQuestion(question)) return base;
    // Not on screen (e.g. the time-up card replaced it): what the answers map holds stands.
    const handle = cbeQuestionRef.current;
    if (!handle) return base;
    const committed = handle.commit();
    if (committed === null || (committed === undefined && base[question.id] === undefined)) return base;
    if (committed !== undefined && base[question.id] === committed) return base;
    const next = { ...base };
    if (committed === undefined) delete next[question.id];
    else next[question.id] = committed;
    answersRef.current = next;
    setAnswers(next);
    return next;
  };

  // The latest recorded attempt, as the review picks it.
  const latestAttemptId = useMemo(() => {
    type LogLite = { id: string; end_time?: string | null; start_time?: string | null; quiz_sides?: unknown[] };
    const logs = (attemptLogsQuery.data ?? []) as LogLite[];
    const ts = (l: LogLite) => new Date(l.end_time ?? l.start_time ?? 0).getTime();
    const sorted = [...logs].sort((a, b) => ts(b) - ts(a));
    return (sorted.find((l) => (l.quiz_sides?.length ?? 0) > 0) ?? sorted[0])?.id ?? null;
  }, [attemptLogsQuery.data]);

  // Opening the review of a quiz with CBE questions: read where their AI checks stand,
  // and run a check that never ran (offline submit, closed tab) or failed (no credits then).
  useEffect(() => {
    if (!hasCbe || !showReview) return;
    const attemptId = cbeAttemptRef.current ?? latestAttemptId;
    if (!attemptId || cbeLoadedForRef.current === attemptId) return;
    cbeLoadedForRef.current = attemptId;
    cbeAttemptRef.current = attemptId;
    (async () => {
      try {
        const result = await getQuizCbeResults(slideId, attemptId);
        if (cbeAttemptRef.current !== attemptId) return;
        setCbeResults(result);
        if (result.questions.some((q) => cbeStateWantsGrading(q.state))) {
          void runCbeGrading(attemptId);
        } else if (result.questions.some((q) => q.state === "EVALUATING")) {
          pollCbeResults(attemptId);
        }
      } catch {
        // No results: the review shows what the attempt recorded.
      }
    })();
  }, [hasCbe, showReview, latestAttemptId, slideId, runCbeGrading, pollCbeResults]);

  if (!questions || questions.length === 0) {
    if (isFun) return <FunQuizEmpty />;
    return (
      <div className="flex items-center justify-center h-64">
        <div className="text-center space-y-4">
          <div className="w-16 h-16 mx-auto bg-gray-100 rounded-full flex items-center justify-center">
            <div className="w-8 h-8 text-gray-400 text-2xl font-bold">?</div>
          </div>
          <p className="text-gray-500">{t("quizViewer.noQuestionsAvailable")}</p>
        </div>
      </div>
    );
  }

  // Score computation (called once before showing review)
  const computeScore = (finalAnswers: typeof answers): ScoreCard => {
    let earned = 0;
    let totalMarks = 0;
    let correct = 0;
    let partial = 0;
    let wrong = 0;
    let skipped = 0;
    let pending = 0;

    const checkAnswerCorrect = (q: Question, userAns: string | number | string[] | undefined): boolean => {
      if (userAns == null || (typeof userAns === "string" && userAns.trim() === "")) return false;
      if (!q.auto_evaluation_json) return false;
      try {
        const parsed = JSON.parse(q.auto_evaluation_json);
        const correctAnswers: (string | number)[] = Array.isArray(parsed.correctAnswers)
          ? parsed.correctAnswers[0] !== undefined && typeof parsed.correctAnswers[0] === "number" && q.options?.length
            ? parsed.correctAnswers.map((idx: number) => q.options[idx]?.id ?? idx)
            : parsed.correctAnswers
          : [];
        if (correctAnswers.length === 0) return false;
        if (Array.isArray(userAns)) {
          const asStr = userAns.map(String);
          const corrStr = correctAnswers.map(String);
          return asStr.length === corrStr.length && corrStr.every((c) => asStr.includes(c));
        }
        return isSingleAnswerCorrect(q, String(userAns), correctAnswers.map(String));
      } catch {
        return false;
      }
    };

    questions.forEach((q) => {
      const qMarks = q.marks != null ? q.marks : marksPerQuestion;
      const qNeg = q.negative_marking != null ? q.negative_marking : defaultNegativeMarking;
      totalMarks += qMarks;
      if (isCbeQuizQuestion(q)) {
        // Marked by AI after the submit: no marks yet and never a wrong answer here. The
        // review reads the marks from the attempt once they are recorded.
        const written = typeof finalAnswers[q.id] === "string" && String(finalAnswers[q.id]).trim() !== "";
        if (written) pending++;
        else skipped++;
        return;
      }
      // Same rule as buildSubmission: a blank box ("", or a lone "-" / ".") is skipped, so
      // the score shown matches the one recorded.
      const given = finalAnswers[q.id];
      const isAnswered = given != null && !(typeof given === "string" && given.trim() === "");
      const isCorrect = isAnswered && checkAnswerCorrect(q, finalAnswers[q.id]);
      const partialShare =
        !isCorrect && isAnswered && partialMarking
          ? partialCreditFraction(finalAnswers[q.id], getCorrectOptionIds(q))
          : 0;
      if (isCorrect) {
        earned += qMarks;
        correct++;
      } else if (partialShare > 0) {
        earned += qMarks * partialShare;
        partial++;
      } else if (isAnswered) {
        earned -= qNeg;
        wrong++;
      } else {
        skipped++;
      }
    });

    return { earned: Math.max(0, earned), totalMarks, correct, partial, wrong, skipped, pending };
  };

  // Show review whenever we have answers OR the user has exhausted attempts
  // (so re-entering an exhausted quiz never lands them in the answer UI).
  // A clock can run out before anything is answered, and that submission still
  // has a result to show.
  if (showReview && (Object.keys(answers).length > 0 || attemptsExhausted || scoreCard)) {
    const logsCount = attemptLogsQuery.data?.length ?? 0;
    // Display attempt number = how many attempts have been recorded. If we just
    // submitted but the refetch hasn't arrived, fall back to 1 so we don't show 0.
    const rawAttemptNumber = logsCount > 0 ? logsCount : 1;
    // Never display attemptNumber larger than the cap — protects against legacy
    // data where the user accumulated more attempts than now allowed.
    const displayedAttemptNumber = reAttemptCount != null
      ? Math.min(rawAttemptNumber, reAttemptCount)
      : rawAttemptNumber;
    const canReattempt = reAttemptCount == null || logsCount < reAttemptCount;
    // Logs come newest-first; show only the most recent `reAttemptCount`
    // entries so the "Past Attempts" list never exceeds the allowed cap.
    const displayedAttemptLogs = reAttemptCount != null && attemptLogsQuery.data
      ? attemptLogsQuery.data.slice(0, reAttemptCount)
      : attemptLogsQuery.data;
    // Always prefer the backend's persisted answers (the source of truth) for
    // the review, falling back to localStorage only when no backend data is
    // available yet. This handles cross-device revisits and stale local
    // storage. Supports both legacy `{answer:<id>}` and enriched
    // `{selectedOptions:[{id,name}]}` payload shapes.
    const backendAnswers: typeof answers = (() => {
      type LogWithSides = {
        id?: string;
        end_time?: string | null;
        start_time?: string | null;
        quiz_sides?: Array<{
          question_id: string;
          response_json: string | null;
        }>;
      };
      const logs = (attemptLogsQuery.data ?? []) as LogWithSides[];
      // Backend ordering varies (asc vs desc). Pick the attempt with the
      // latest timestamp AND non-empty quiz_sides — that's the one the
      // learner expects to see in the review.
      const ts = (l: LogWithSides) =>
        new Date(l.end_time ?? l.start_time ?? 0).getTime();
      const sorted = [...logs].sort((a, b) => ts(b) - ts(a));
      // Just submitted: this attempt's own record, and until the refetched list has it the
      // learner's own answers (an empty result here) - never the previous attempt's.
      const own = justSubmittedAttemptId
        ? logs.find((l) => l.id === justSubmittedAttemptId)
        : undefined;
      if (justSubmittedAttemptId && !own) return {};
      const candidate = own ?? sorted.find((l) => (l.quiz_sides?.length ?? 0) > 0)
        ?? sorted[0];
      const sides = candidate?.quiz_sides;
      if (!sides || sides.length === 0) return {};
      const result: typeof answers = {};
      sides.forEach((s) => {
        if (!s.question_id || !s.response_json) return;
        try {
          const parsed = JSON.parse(s.response_json);
          const cbeRow = parseCbeRow(s.response_json);
          if (cbeRow) {
            // A spreadsheet answer: kept as JSON text, as the answers map holds it.
            if (cbeRow.answer) result[s.question_id] = JSON.stringify(cbeRow.answer);
          } else if (
            Array.isArray(parsed.selectedOptions) &&
            parsed.selectedOptions.length > 0
          ) {
            const ids = parsed.selectedOptions.map((o: { id: string }) =>
              String(o.id),
            );
            result[s.question_id] = ids.length === 1 ? ids[0] : ids;
          } else if (parsed.answer != null) {
            result[s.question_id] = Array.isArray(parsed.answer)
              ? parsed.answer.map(String)
              : (parsed.answer as string | number);
          }
        } catch {
          // ignore malformed entries
        }
      });
      return result;
    })();
    const reconstructedAnswers: typeof answers =
      Object.keys(backendAnswers).length > 0 ? backendAnswers : answers;
    // Recompute the score whenever we don't already have one in component state
    // (i.e. learner revisited after submission — fresh submissions still use the
    // server-validated scoreCard).
    const effectiveScoreCard = scoreCard
      ?? (Object.keys(reconstructedAnswers).length > 0 ? computeScore(reconstructedAnswers) : undefined);
    const effectivePassed =
      passed
      ?? (effectiveScoreCard && passPercentage != null && effectiveScoreCard.totalMarks > 0
        ? (effectiveScoreCard.earned / effectiveScoreCard.totalMarks) * 100 >= passPercentage
        : null);
    return <QuizReview
      title={title}
      questions={questions}
      userAnswers={reconstructedAnswers}
      scoreCard={effectiveScoreCard}
      showCorrectAnswers={showReportAndCorrectAnswers}
      passed={effectivePassed}
      passPercentage={passPercentage}
      partialMarking={partialMarking}
      marksPerQuestion={marksPerQuestion}
      defaultNegativeMarking={defaultNegativeMarking}
      attemptNumber={displayedAttemptNumber}
      maxAttempts={reAttemptCount}
      canReattempt={canReattempt}
      attemptLogs={displayedAttemptLogs}
      freshAttemptId={justSubmittedAttemptId}
      cbeResults={cbeResults}
      cbeChecking={cbeChecking}
      onRetryCbe={() => {
        const attemptId = cbeResults?.attempt_id ?? cbeAttemptRef.current;
        if (attemptId && !cbeChecking) void runCbeGrading(attemptId);
      }}
      onRestart={() => {
        if (attemptsExhausted) {
          toast.error(t("quizViewer.toast.noAttemptsRemaining"));
          return;
        }
        // A new attempt: the last one's AI checks are no longer on screen.
        stopCbePolling();
        cbeAttemptRef.current = null;
        cbeLoadedForRef.current = null;
        setCbeResults(null);
        setCbeChecking(false);
        const { chapterId } = getUrlParams();
        const storageKey = `quiz_answers_${slideId}_${chapterId}`;
        localStorage.removeItem(storageKey);

        setShowReview(false);
        setCurrent(0);
        setAnswers({});
        resetNumericInputs();
        setCheckedIds([]);
        setFeedbackById({});
        setScoreCard(null);
        setJustSubmittedAttemptId(null);
        setPassed(null);
        timerExpiredRef.current = false;
      }}
    />;
  }

  // Auto-submit handler when timer expires
  const handleTimerExpire = () => {
    if (timerExpiredRef.current) return;
    timerExpiredRef.current = true;
    setTimeUp("submitting");
  };

  // Resolves false if the attempt is still unsent.
  const handleQuizSubmit = async (finalAnswers: typeof answers): Promise<boolean> => {
    if (attemptsExhausted) {
      toast.error(t("quizViewer.toast.noAttemptsRemaining"));
      setShowReview(true);
      return true;
    }
    setIsSubmitting(true);
    try {
      const { chapterId, moduleId, subjectId, packageSessionId } = getUrlParams();
      const userId = (await getUserId()) || "";

      if (!slideId || !chapterId || !moduleId || !subjectId || !packageSessionId || !userId) {
        toast.error(t("quizViewer.toast.missingContext"));
        return false;
      }

      const payload = await buildQuizPayload(finalAnswers);

      let offlineQueued = await trackOrQueue({
        userId,
        eventType: "QUIZ",
        context: { slideId, chapterId, moduleId, subjectId, packageSessionId },
        payload,
      });
      if (!offlineQueued) {
        try {
          await submitQuizMutation.mutateAsync({
            slideId, chapterId, moduleId, subjectId,
            packageSessionId, userId,
            requestPayload: payload,
          });
        } catch (error) {
          // Never lose an attempt to flaky connectivity: a network-failed
          // submit is force-queued for background sync instead of thrown.
          if (!isNetworkError(error)) throw error;
          await trackOrQueue({
            userId,
            eventType: "QUIZ",
            context: { slideId, chapterId, moduleId, subjectId, packageSessionId },
            payload,
            force: true,
          });
          offlineQueued = true;
        }
      }

      toast.success(
        offlineQueued
          ? t("quizViewer.toast.savedOffline")
          : timerExpiredRef.current
            ? t("quizViewer.toast.timeUpSubmitted")
            : t("quizViewer.toast.quizSubmitted"),
        { className: "text-center" }
      );
      // Answers before the session: another tab reads these in this order.
      const storageKey = `quiz_answers_${slideId}_${chapterId}`;
      localStorage.setItem(storageKey, JSON.stringify(finalAnswers));
      clearQuizSession(slideId);
      setSession(null);

      // Refresh attempt history
      queryClient.invalidateQueries({ queryKey: ["quiz-slide-activity-logs", currentUserId, currentSlideIdForAttempts] });

      queryClient.setQueryData<Slide[]>(["slides", chapterId], (oldSlides) => {
        if (!oldSlides) return oldSlides;
        return oldSlides.map((slide) =>
          slide.id === slideId ? { ...slide, percentage_completed: 100 } : slide
        );
      });

      // Offline, this refetch resolves to nothing and resets the quiz UI on top
      // of an answer that was already safely queued. The flusher reconciles
      // server-side progress once connectivity returns.
      if (!offlineQueued) {
        void refreshProgressAfterSubmit(chapterId);
      }

      const card = computeScore(finalAnswers);
      setScoreCard(card);
      setJustSubmittedAttemptId(payload.id);
      if (passPercentage != null && card.totalMarks > 0) {
        const pct = (card.earned / card.totalMarks) * 100;
        // Spreadsheet answers still to be marked could lift a fail: wait for them.
        setPassed(pct >= passPercentage ? true : (card.pending ?? 0) > 0 ? null : false);
      } else {
        setPassed(null);
      }
      setAnswers(finalAnswers);
      setShowReview(true);
      afterSubmitCbe(payload.id, finalAnswers, !offlineQueued);
      if (onComplete) onComplete();
      return true;
    } catch {
      return false;
    } finally {
      setIsSubmitting(false);
    }
  };

  submitTimeUpRef.current = () => {
    timerExpiredRef.current = true;
    // Use ref to avoid stale closure — answersRef always holds the latest answers
    void handleQuizSubmit(withCommittedCbe(answersRef.current)).then((sent) => {
      timeUpSendingRef.current = false;
      setTimeUp(sent ? null : "failed");
    });
  };

  // Study mode: a checked question's answer is locked.
  const currentLocked =
    showAnswerAfterEachQuestion && !!currentQuestion && checkedIds.includes(currentQuestion.id);
  const currentFeedback = currentLocked ? feedbackById[currentQuestion.id] : undefined;

  const handleOptionSelect = (optionId: string) => {
    if (currentLocked) return;
    setAnswers((prev) => ({ ...prev, [currentQuestion.id]: optionId }));
    onAnswer(currentQuestion.id, optionId);
    setShowIncorrectNotice(false);
  };

  const handleTextInput = (value: string) => {
    if (currentLocked) return;
    setAnswers((prev) => ({ ...prev, [currentQuestion.id]: value }));
    onAnswer(currentQuestion.id, value);
    setShowIncorrectNotice(false);
  };

  const handleNumericInput = (value: string) => {
    if (currentLocked) return;
    // Check if the input is a valid number. A leading minus is allowed, as on question,
    // video and assignment slides: accounting answers are often negative (-500).
    const isNumeric = NUMERIC_DRAFT.test(value);
    // The box keeps the typed text; only its number is the answer (see numeric-draft.ts).
    setNumericDrafts((prev) => ({ ...prev, [currentQuestion.id]: value }));

    if (value === "") {
      setNumericErrors((prev) => ({ ...prev, [currentQuestion.id]: "" }));
      setAnswers((prev) => ({ ...prev, [currentQuestion.id]: "" }));
      onAnswer(currentQuestion.id, "");
    } else if (!isNumeric) {
      setNumericErrors((prev) => ({ ...prev, [currentQuestion.id]: t("quizViewer.invalidNumber") }));
      setAnswers((prev) => ({ ...prev, [currentQuestion.id]: value }));
      onAnswer(currentQuestion.id, value);
    } else {
      setNumericErrors((prev) => ({ ...prev, [currentQuestion.id]: "" }));
      // "-" or "." alone is not an answer yet.
      const meant = numericDraftValue(value);
      const numericValue = meant === null ? "" : meant;
      setAnswers((prev) => ({ ...prev, [currentQuestion.id]: numericValue }));
      onAnswer(currentQuestion.id, numericValue);
      setShowIncorrectNotice(false);
    }
  };

  // For MCQM (multiple choice, multiple answers)
  const handleMultiOptionSelect = (optionId: string) => {
    if (currentLocked) return;
    let current = Array.isArray(answers[currentQuestion.id]) ? [...(answers[currentQuestion.id] as string[])] : [];
    if (current.includes(optionId)) {
      current = current.filter((id) => id !== optionId);
    } else {
      current.push(optionId);
    }
    setAnswers((prev) => ({ ...prev, [currentQuestion.id]: current }));
    onAnswer(currentQuestion.id, current);
    setShowIncorrectNotice(false);
  };

  const handlePrev = () => {
    withCommittedCbe(answers);
    if (current > 0) setCurrent(current - 1);
  };

  // Study mode: show right or wrong, the key and the explanation, and lock the answer.
  const handleCheckAnswer = async () => {
    if (!currentQuestion || checking || currentLocked) return;
    const id = currentQuestion.id;
    setChecking(true);
    try {
      const feedback = await resolveFeedback(currentQuestion, answers[id]);
      setFeedbackById((prev) => ({ ...prev, [id]: feedback }));
      setCheckedIds((prev) => (prev.includes(id) ? prev : [...prev, id]));
      setShowIncorrectNotice(false);
    } catch {
      toast.error(t("quizViewer.instantFeedback.checkFailed"));
    } finally {
      setChecking(false);
    }
  };

  const handleNext = async () => {
    // A spreadsheet answer: keep the cell still being typed in before moving or submitting.
    const latestAnswers = withCommittedCbe(answers);
    // When showReportAndCorrectAnswers is on, don't block on wrong answers —
    // correct answers will be shown in the final report after the quiz.
    // Study mode never blocks either: the learner has seen the answer and cannot
    // change a checked one, so the move-on-when-correct gate would trap them.
    if (
      !showAnswerAfterEachQuestion &&
      !showReportAndCorrectAnswers &&
      moveOnlyOnCorrectAnswer &&
      !isCurrentAnswerCorrect
    ) {
      setShowIncorrectNotice(true);
      toast.error(t("quizViewer.toast.incorrectAnswer"));
      return;
    }

    if (current < total - 1) {
      setCurrent(current + 1);
      setShowIncorrectNotice(false);
    } else {
      // On Finish: submit quiz
      setIsSubmitting(true);
      try {
        const { chapterId, moduleId, subjectId, packageSessionId } = getUrlParams();
        const userId = (await getUserId()) || "";

        if (!slideId || !chapterId || !moduleId || !subjectId || !packageSessionId || !userId) {
          console.error("❌ 391 [QuizViewer] Missing required params for quiz submission", {
            slideId,
            chapterId,
            moduleId,
            subjectId,
            packageSessionId: packageSessionId,
            userId,
          });
          toast.error(t("quizViewer.toast.missingContext"));
          return;
        }

        const payload = await buildQuizPayload(latestAnswers);

        console.group("📤 [QuizViewer] Submitting quiz activity log");
        console.log("Params:", { slideId, chapterId, moduleId, subjectId, packageSessionId, userId });
        console.log("Payload summary:", {
          id: payload.id,
          slide_id: payload.slide_id,
          questionsCount: payload.quiz_sides?.length || 0,
          new_activity: payload.new_activity,
        });
        console.debug("Full payload:", payload);
        let offlineQueued = await trackOrQueue({
          userId,
          eventType: "QUIZ",
          context: { slideId, chapterId, moduleId, subjectId, packageSessionId },
          payload,
        });
        if (!offlineQueued) {
          try {
            const response = await submitQuizMutation.mutateAsync({
              slideId,
              chapterId,
              moduleId,
              subjectId,
              packageSessionId: packageSessionId,
              userId,
              requestPayload: payload,
            });
            console.log("✅ [QuizViewer] API response:", response?.data ?? response);
          } catch (error) {
            // Force-queue on network failure — the attempt must survive.
            if (!isNetworkError(error)) throw error;
            await trackOrQueue({
              userId,
              eventType: "QUIZ",
              context: { slideId, chapterId, moduleId, subjectId, packageSessionId },
              payload,
              force: true,
            });
            offlineQueued = true;
          }
        }
        console.groupEnd();
        console.log("Quiz submitted successfully");
        toast.success(
          offlineQueued
            ? t("quizViewer.toast.savedOffline")
            : t("quizViewer.toast.quizSubmittedSuccessfully"),
          { className: "text-center" }
        );
        queryClient.invalidateQueries({ queryKey: ["quiz-slide-activity-logs", currentUserId, currentSlideIdForAttempts] });

        // ✅ STEP 1: Save answers to localStorage for persistence across refreshes
        // Answers before the session: another tab reads these in this order.
        const storageKey = `quiz_answers_${slideId}_${chapterId}`;
        localStorage.setItem(storageKey, JSON.stringify(latestAnswers));
        console.log("💾 [QuizViewer] Saved answers to localStorage:", storageKey);
        clearQuizSession(slideId);
        setSession(null);
        
        // ✅ STEP 2: Optimistic UI update - instantly show 100% in sidebar
        queryClient.setQueryData<Slide[]>(["slides", chapterId], (oldSlides) => {
          if (!oldSlides) return oldSlides;
          return oldSlides.map((slide) =>
            slide.id === slideId
              ? { ...slide, percentage_completed: 100 }
              : slide
          );
        });

        // ✅ STEP 3: Refresh every progress-bearing cache (slides + module rollup + course %)
        // Skipped when the attempt was queued offline — see the note above.
        if (!offlineQueued) {
          void refreshProgressAfterSubmit(chapterId);
        }
        // The Fun skin keeps the celebration for an attempt that did not miss the pass mark.
        const funMissedPassMark =
          isFun &&
          passPercentage != null &&
          (() => {
            const card = computeScore(latestAnswers);
            return card.totalMarks > 0 && (card.earned / card.totalMarks) * 100 < passPercentage;
          })();
        if (celebrateOnQuizComplete && !funMissedPassMark) {
          try {
            // Confetti: multi-wave, spread across screen with streamers and bursts
            const shoot = (opts: Partial<import("canvas-confetti").Options>) => confetti({
              particleCount: 120,
              spread: 90,
              startVelocity: 55,
              ticks: 240,
              gravity: 0.9,
              scalar: 1.0,
              origin: { x: Math.random() * 0.8 + 0.1, y: Math.random() * 0.2 + 0.05 },
              // Fun: no confetti for a learner who asked for reduced motion.
              ...(isFun && { disableForReducedMotion: true }),
              ...opts,
            });

            // Fan-shaped side bursts
            const sideBurst = (x: number) => confetti({
              particleCount: 80,
              angle: x < 0.5 ? 60 : 120,
              spread: 55,
              origin: { x, y: 0.6 },
              colors: ["#22C55E", "#3B82F6", "#A78BFA", "#F59E0B"], // design-lint-ignore: confetti animation colors
              ...(isFun && { disableForReducedMotion: true }),
            });

            // Main waves
            shoot({ colors: ["#00C2FF", "#3B82F6", "#22C55E", "#F59E0B"], shapes: ["square", "circle"], scalar: 1.1 }); // design-lint-ignore: confetti animation colors
            setTimeout(() => shoot({ colors: ["#A78BFA", "#EC4899", "#F43F5E", "#10B981"], scalar: 1.25 }), 250); // design-lint-ignore: confetti animation colors
            setTimeout(() => shoot({ colors: ["#FBBF24", "#34D399", "#60A5FA", "#F472B6"], scalar: 1.2 }), 600); // design-lint-ignore: confetti animation colors

            // Side streamers
            setTimeout(() => sideBurst(0.15), 150);
            setTimeout(() => sideBurst(0.85), 320);
            setTimeout(() => sideBurst(0.25), 520);
            setTimeout(() => sideBurst(0.75), 700);

            // Simple fanfare using Web Audio API (no external asset)
            type WindowWithWebAudio = Window & { webkitAudioContext?: typeof AudioContext; AudioContext?: typeof AudioContext };
            const w = window as WindowWithWebAudio;
            const AudioCtx: typeof AudioContext | undefined = w.AudioContext || w.webkitAudioContext;
            if (AudioCtx) {
              const ctx = new AudioCtx();
              const now = ctx.currentTime;

              // Create a short triumphant chord progression with percussion hit
              const makeVoice = (freqs: number[], type: OscillatorType, startOffset = 0) => {
                freqs.forEach((freq, i) => {
                  const o = ctx.createOscillator();
                  const g = ctx.createGain();
                  o.type = type;
                  o.frequency.value = freq;
                  o.connect(g);
                  g.connect(ctx.destination);
                  const t0 = now + startOffset + i * 0.14;
                  g.gain.setValueAtTime(0, t0);
                  g.gain.linearRampToValueAtTime(0.15, t0 + 0.03);
                  g.gain.exponentialRampToValueAtTime(0.0001, t0 + 0.35);
                  o.start(t0);
                  o.stop(t0 + 0.36);
                });
              };

              // Melody and harmony (C major): C5 E5 G5 C6 -> E5 G5 B5 E6
              makeVoice([523.25, 659.25, 783.99, 1046.5], "triangle", 0); // melody
              makeVoice([392.0, 523.25, 659.25, 987.77], "sine", 0.02);   // harmony

              // Percussive hit (noise burst)
              const noiseBuffer = ctx.createBuffer(1, ctx.sampleRate * 0.2, ctx.sampleRate);
              const data = noiseBuffer.getChannelData(0);
              for (let i = 0; i < data.length; i += 1) data[i] = Math.random() * 2 - 1;
              const noise = ctx.createBufferSource();
              noise.buffer = noiseBuffer;
              const noiseGain = ctx.createGain();
              noise.connect(noiseGain);
              noiseGain.connect(ctx.destination);
              noiseGain.gain.setValueAtTime(0.0001, now);
              noiseGain.gain.exponentialRampToValueAtTime(0.4, now + 0.01);
              noiseGain.gain.exponentialRampToValueAtTime(0.0001, now + 0.25);
              noise.start(now + 0.02);
              noise.stop(now + 0.3);
            }
          } catch {
            // ignore celebration errors
          }
        }
        const card = computeScore(latestAnswers);
        setScoreCard(card);
        setJustSubmittedAttemptId(payload.id);
        if (passPercentage != null && card.totalMarks > 0) {
          const pct = (card.earned / card.totalMarks) * 100;
          // Spreadsheet answers still to be marked could lift a fail: wait for them.
          setPassed(pct >= passPercentage ? true : (card.pending ?? 0) > 0 ? null : false);
        } else {
          setPassed(null);
        }
        setShowReview(true); // <-- Show review page
        afterSubmitCbe(payload.id, latestAnswers, !offlineQueued);
        if (onComplete) onComplete();
      } catch (err) {
        console.error("❌ [QuizViewer] Quiz submission failed", err);
        toast.error(t("quizViewer.toast.submitFailed"));
      } finally {
        setIsSubmitting(false);
      }
    }
  };

  if (timeUp) {
    return (
      <QuizTimeUpCard failed={timeUp === "failed"} onRetry={() => setTimeUp("submitting")} />
    );
  }

  if (needsStart && !session) {
    return (
      <QuizStartCard
        title={title}
        description={description}
        questionCount={total}
        timeLimitMinutes={timeLimitMinutes}
        maxAttempts={reAttemptCount}
        usedAttempts={attemptLogsQuery.data?.length}
        attemptsPending={attemptsPending}
        passPercentage={passPercentage}
        negativeMarking={defaultNegativeMarking}
        canStart={userResolved && !attemptsPending}
        onStart={() => {
          // Started already in another tab: there is one attempt and one clock.
          const running = readOwnQuizSession(slideId, currentUserId);
          if (running) {
            joinSession(running);
            return;
          }
          const startedAt = Date.now();
          activityStartRef.current = startedAt;
          timerExpiredRef.current = false;
          // A new attempt replaces whatever this device kept from the last one.
          localStorage.removeItem(`quiz_answers_${slideId}_${getUrlParams().chapterId}`);
          setShowReview(false);
          setAnswers({});
          resetNumericInputs();
          setCheckedIds([]);
          setFeedbackById({});
          setCurrent(0);
          // Saved now, not after the next render, so another tab cannot miss it.
          const started: QuizSession = {
            userId: currentUserId ?? null,
            attemptId: uuidv4(),
            startedAt,
            spentMs: 0,
            answers: {},
            current: 0,
          };
          writeQuizSession(slideId, started);
          setSession(started);
        }}
      />
    );
  }

  // Progress bar width
  const progress = ((current + 1) / total) * 100;

  // Check if question has a passage (comprehension question)
  const hasPassage = currentQuestion.parent_rich_text?.content && currentQuestion.parent_rich_text.content.trim() !== "";
  console.log("Has passage:", hasPassage, "Passage content:", currentQuestion.parent_rich_text?.content);

  // Helper function to safely get question text content
  const getQuestionText = () => {
    // Try different possible field names for question text
    if (currentQuestion.text && typeof currentQuestion.text === 'object' && currentQuestion.text.content) {
      return currentQuestion.text.content;
    }
    if (currentQuestion.text_data?.content) {
      return currentQuestion.text_data.content;
    }
    if (typeof currentQuestion.text === 'string') {
      return currentQuestion.text;
    }
    return "";
  };

  // Side-by-side translation of one rich text, rendered like the original; null when none.
  const hasTranslation = hasQuizTranslation(quizTranslation);
  const translationOn = hasTranslation && translationVisible;
  const translatedHtml = (richTextId: string | null | undefined): string | null => {
    if (!translationOn) return null;
    const html = translationFor(quizTranslation, richTextId);
    return html ? renderHtmlWithMath(html) || null : null;
  };
  const questionTextId =
    currentQuestion.text && typeof currentQuestion.text === "object"
      ? currentQuestion.text.id
      : currentQuestion.text_data?.id;
  const translationToggle = hasTranslation ? (
    <QuizTranslationToggle
      label={quizTranslation.label ?? quizTranslation.locale ?? ""}
      visible={translationVisible}
      onToggle={toggleTranslation}
    />
  ) : null;
  // While the translation shows, the original side is the ORIGINAL text: the slide list may
  // already show a learner whose app language is the translation language that translation.
  const originalOr = (richTextId: string | null | undefined, fallback: string): string =>
    (translationOn ? originalFor(quizTranslation, richTextId) : null) ?? fallback;
  // An option's text, with its translation under it when there is one.
  const renderOptionText = (option: Option) => {
    const translated = translatedHtml(option.text.id);
    if (!translated) {
      return <div className="rich-text-content min-w-0 flex-1" dangerouslySetInnerHTML={{ __html: renderHtmlWithMath(option.text.content) }} />;
    }
    return (
      <div className="min-w-0 flex-1">
        <div className="rich-text-content" dangerouslySetInnerHTML={{ __html: renderHtmlWithMath(originalOr(option.text.id, option.text.content)) }} />
        <QuizOptionTranslation html={translated} locale={quizTranslation.locale} />
      </div>
    );
  };

  // Helper function to safely get passage content
  const getPassageText = () => {
    if (currentQuestion.parent_rich_text?.content) {
      return currentQuestion.parent_rich_text.content;
    }
    return "";
  };

  // Helper to get plain text from HTML
  const getPlainText = (html: string) => {
    const div = new DOMParser().parseFromString(html, "text/html").body;
    return div.textContent || div.innerText || "";
  };

  // Passage logic (the original while the side-by-side translation shows)
  const passageHtml = originalOr(currentQuestion.parent_rich_text?.id, getPassageText());
  const questionHtml = originalOr(questionTextId, getQuestionText());
  const passagePlain = getPlainText(passageHtml);
  const PASSAGE_LIMIT = 200;
  const isPassageLong = passagePlain.length > PASSAGE_LIMIT;
  const passageToShow = showFullPassage || !isPassageLong
    ? passageHtml
    : getPlainText(passageHtml).slice(0, PASSAGE_LIMIT) + "...";

  // Study mode: once checked, the keyed options turn green and a wrong pick red.
  const optionTone = (optionId: string, selected: boolean): string | null => {
    if (!currentLocked) return null;
    const state = optionFeedbackState(currentFeedback, optionId, selected);
    if (state === "correct") return "border-success-500 bg-success-50 text-success-700";
    if (state === "wrong") return "border-danger-500 bg-danger-50 text-danger-700";
    return selected ? "border-primary-500 text-primary-500" : "border-primary-100 text-neutral-700";
  };

  // Render input based on question type
  const renderInput = () => {
    const currentAnswer = answers[currentQuestion.id];

    switch (questionType) {
      case "CNUMERIC":
      case "NUMERIC":
        return (
          <div className="space-y-3 sm:space-y-4 mt-4">
            <MyInput
              inputType="text"
              input={numericInputText(numericDrafts[currentQuestion.id], currentAnswer)}
              onChangeFunction={(e) => handleNumericInput(e.target.value)}
              inputPlaceholder={t("quizViewer.placeholders.numeric")}
              inputMode="decimal"
              disabled={currentLocked}
              className={`text-sm py-3 font-normal w-full border-primary-100 focus:border-primary-500 focus:ring-primary-500 ${
                numericErrors[currentQuestion.id] ? "border-danger-600 focus:border-danger-600 focus:ring-danger-600" : ""
              }`}
              onCopy={(e) => e.preventDefault()}
              onCut={(e) => e.preventDefault()}
              onPaste={(e) => e.preventDefault()}
            />
            {numericErrors[currentQuestion.id] && (
              <p className="text-danger-600 text-sm mt-1">{numericErrors[currentQuestion.id]}</p>
            )}
          </div>
        );

      case "ONE_WORD":
      case "TEXT":
        return (
          <div className="w-full mt-2 sm:mt-4">
            <MyInput
              inputType="text"
              input={String(currentAnswer || "")}
              onChangeFunction={(e) => handleTextInput(e.target.value)}
              inputPlaceholder={t("quizViewer.placeholders.text")}
              disabled={currentLocked}
              className="text-sm py-3 font-normal w-full border-primary-100 focus:border-primary-500 focus:ring-primary-500"
              onCopy={(e) => e.preventDefault()}
              onCut={(e) => e.preventDefault()}
              onPaste={(e) => e.preventDefault()}
            />
          </div>
        );

      case "LONG_ANSWER":
        return (
          <div className="w-full mt-2 sm:mt-4">
            <Textarea
              value={currentAnswer || ""}
              onChange={(e) => handleTextInput(e.target.value)}
              placeholder={t("quizViewer.placeholders.longAnswer")}
              disabled={currentLocked}
              className="min-h-reg-150 sm:min-h-reg-200 text-sm w-full border-primary-100 focus:border-primary-500 focus:ring-primary-500"
              onCopy={(e) => e.preventDefault()}
              onCut={(e) => e.preventDefault()}
              onPaste={(e) => e.preventDefault()}
            />
          </div>
        );

      case "CMCQM":
      case "MCQM":
        return (
          <>
          {/* Single- and multiple-correct options used to look identical, so learners
              ticked one box on a multi-answer question. Say it where they are looking. */}
          <div className="mt-4 flex items-center gap-2 rounded-md border border-primary-200 bg-primary-50 px-3 py-2 text-sm font-medium text-primary-500">
            <ListChecks size={18} weight="bold" className="shrink-0" />
            <span>{t("quizViewer.selectAllThatApply")}</span>
          </div>
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-stack sm:gap-4 mt-4">
            {currentQuestion.options.map((option, index) => {
              const selected = Array.isArray(currentAnswer) && currentAnswer.includes(option.id);
              return (
                <div
                  key={option.id}
                  onClick={() => handleMultiOptionSelect(option.id)}
                  className={`flex items-center space-x-3 rounded-md border p-3 w-full cursor-pointer transition-all duration-200 select-none
                    ${optionTone(option.id, selected) ?? (selected
                      ? "border-primary-500 text-primary-700"
                      : "border-primary-100 hover:border-primary-500 text-neutral-700")}
                  `}
                  style={{ userSelect: "none" }}
                >
                  <div className="relative flex items-center">
                    <div
                      className={`w-5 h-5 border rounded-md flex items-center justify-center transition-colors
                        ${selected ? "bg-primary-500 border-primary-500" : "border-primary-200 bg-white"}
                      `}
                    >
                      {selected && <span className="text-white text-sm">✓</span>}
                    </div>
                  </div>
                  <label
                    className={`flex items-center text-sm ${selected ? "font-medium text-primary-700" : "text-neutral-700"}`}
                  >
                    <span className="font-medium me-2">{String.fromCharCode(97 + index)}.</span>
                    {renderOptionText(option)}
                  </label>
                </div>
              );
            })}
          </div>
          </>
        );
      case "CMCQS":
      case "MCQS":
      case "TRUE_FALSE":
      default:
        return (
          <div className="grid grid-cols-1 sm:grid-cols-2 gap-stack sm:gap-4 mt-4">
            {currentQuestion.options.map((option, index) => {
              const selected = currentAnswer === option.id;
              return (
                <div
                  key={option.id}
                  onClick={() => handleOptionSelect(option.id)}
                  className={`flex items-center space-x-3 rounded-md border p-3 w-full cursor-pointer transition-all duration-200 select-none
                    ${optionTone(option.id, selected) ?? (selected
                      ? "border-primary-500 text-primary-700"
                      : "border-primary-100 hover:border-primary-500 text-neutral-700")}
                  `}
                  style={{ userSelect: "none" }}
                >
                  {/* Round radio = pick one; the multi-answer case keeps square checkboxes. */}
                  <div className="relative flex items-center">
                    <div
                      className={`w-5 h-5 border-2 rounded-full flex items-center justify-center transition-colors
                        ${selected ? "border-primary-500" : "border-primary-200 bg-white"}
                      `}
                    >
                      {selected && <span className="w-2.5 h-2.5 rounded-full bg-primary-500" />}
                    </div>
                  </div>
                  <label
                    className={`flex items-center text-sm ${selected ? "font-medium text-primary-700" : "text-neutral-700"}`}
                  >
                    {questionType === "TRUE_FALSE" ? (
                      renderOptionText(option)
                    ) : (
                      <>
                        <span className="font-medium me-2">{String.fromCharCode(97 + index)}.</span>
                        {renderOptionText(option)}
                      </>
                    )}
                  </label>
                </div>
              );
            })}
          </div>
        );
    }
  };

  // Check if current question is answered
  const isAnswered = () => {
    const currentAnswer = answers[currentQuestion.id];
    // 0 is a real numeric answer (a bonus of $0); "-" or "." alone is stored as "".
    if (questionType === "NUMERIC" || questionType === "CNUMERIC") {
      return typeof currentAnswer === "number" && Number.isFinite(currentAnswer);
    }
    if (!currentAnswer) return false;

    switch (questionType) {
      case "CMCQM":
      case "MCQM":
      case "MULTIPLE_CHOICE":
        return Array.isArray(currentAnswer) && currentAnswer.length > 0;
      default:
        return typeof currentAnswer === "string" && currentAnswer.trim() !== "";
    }
  };

  // Study mode: the primary button checks the answer first, then moves on. A spreadsheet
  // answer has no key to check against: it is marked by AI after the submit.
  const isCbeCurrent = isCbeQuizQuestion(currentQuestion);
  const needsCheck = showAnswerAfterEachQuestion && !currentLocked && !isCbeCurrent;
  const primaryAction = needsCheck ? handleCheckAnswer : handleNext;
  const checkLabel = checking
    ? t("quizViewer.instantFeedback.checking")
    : t("quizViewer.instantFeedback.checkAnswer");
  const escapeText = (text: string) => {
    const div = document.createElement("div");
    div.textContent = text;
    return div.innerHTML;
  };
  const renderFeedbackPanel = (feedback: InstantFeedback) => {
    const answerHtml =
      feedback.correctOptionIds.length > 0
        ? feedback.correctOptionIds.flatMap((id) => {
            const option = currentQuestion.options.find((o) => o.id === id);
            return option ? [renderHtmlWithMath(option.text.content)] : [];
          })
        : feedback.correctAnswerText
          ? [
              questionType === "LONG_ANSWER"
                ? renderHtmlWithMath(feedback.correctAnswerText)
                : escapeText(feedback.correctAnswerText),
            ]
          : [];
    return (
      <QuizInstantFeedbackPanel
        verdict={feedback.verdict}
        answerHtml={answerHtml}
        answerKind={feedback.verdict === "compare" && !isNumericQuestion(questionType) ? "model" : "key"}
        explanationHtml={feedback.explanationHtml ? renderHtmlWithMath(feedback.explanationHtml) : null}
      />
    );
  };
  const feedbackPanel = currentFeedback ? renderFeedbackPanel(currentFeedback) : null;

  if (isFun) {
    return (
      <>
        <QuizAttemptScreenGuard settleMs={QUESTION_SETTLE_MS} />
        {showWarning && <FunQuizTimeWarning onDismiss={() => setShowWarning(false)} />}
        <FunQuizQuestion
          title={title}
          current={current}
          total={total}
          questionId={currentQuestion.id}
          questionType={questionType}
          questionHtml={renderHtmlWithMath(questionHtml)}
          passageHtml={hasPassage ? renderHtmlWithMath(passageHtml) : undefined}
          translation={
            translationOn
              ? {
                  locale: quizTranslation.locale,
                  label: quizTranslation.label,
                  questionHtml: translatedHtml(questionTextId),
                  passageHtml: hasPassage ? translatedHtml(currentQuestion.parent_rich_text?.id) : null,
                }
              : undefined
          }
          translationToggle={translationToggle ?? undefined}
          marks={currentQuestion.marks != null ? currentQuestion.marks : marksPerQuestion}
          options={currentQuestion.options.map((option) => ({
            id: option.id,
            html: renderHtmlWithMath(translatedHtml(option.text.id) ? originalOr(option.text.id, option.text.content) : option.text.content),
            translationHtml: translatedHtml(option.text.id),
          }))}
          answer={
            isNumericQuestion(questionType)
              ? numericInputText(numericDrafts[currentQuestion.id], answers[currentQuestion.id])
              : answers[currentQuestion.id]
          }
          numericError={numericErrors[currentQuestion.id] || undefined}
          incorrectNotice={showIncorrectNotice}
          answered={isAnswered()}
          submitting={isSubmitting || checking}
          onSelect={handleOptionSelect}
          onToggle={handleMultiOptionSelect}
          onText={handleTextInput}
          onNumeric={handleNumericInput}
          onPrev={handlePrev}
          onNext={primaryAction}
          nextLabel={needsCheck ? checkLabel : undefined}
          feedback={feedbackPanel ?? undefined}
          timer={
            session && timeLimitSeconds > 0 ? (
              <QuizTimer
                startedAt={session.startedAt}
                totalSeconds={timeLimitSeconds}
                onWarn={() => setShowWarning(true)}
                onExpire={handleTimerExpire}
                render={(secondsLeft, warning) => <FunQuizTimer secondsLeft={secondsLeft} warning={warning} />}
              />
            ) : undefined
          }
        />
      </>
    );
  }

  return (
    <div className="w-full min-h-screen-80 bg-white rounded-xl shadow-lg p-4 sm:p-8">
      <QuizAttemptScreenGuard settleMs={QUESTION_SETTLE_MS} />
      {/* Timer warning overlay */}
      {showWarning && <QuizTimeWarning onDismiss={() => setShowWarning(false)} />}

      {/* Question X of Y and Progress bar */}
      <div className="mb-8 space-y-2">
        <div className="flex items-center justify-between">
          {translationToggle && !isCbeCurrent ? (
            <div className="flex flex-wrap items-center gap-2">
              <span className="text-sm text-gray-700 font-medium">{t("quizViewer.questionOf", { current: current + 1, total })}</span>
              {translationToggle}
            </div>
          ) : (
            <span className="text-sm text-gray-700 font-medium">{t("quizViewer.questionOf", { current: current + 1, total })}</span>
          )}
          <div className="ms-auto flex items-center gap-3">
            {session && timeLimitSeconds > 0 && (
              <QuizTimer
                startedAt={session.startedAt}
                totalSeconds={timeLimitSeconds}
                onWarn={() => setShowWarning(true)}
                onExpire={handleTimerExpire}
              />
            )}
            <span className="text-xs text-primary-600 font-medium" style={{ minWidth: 80, textAlign: 'right' }}>
              {questionTypeDescription}
            </span>
          </div>
        </div>
        <div className="w-full h-3 rounded-full overflow-hidden bg-gray-200 relative">
          <div
            className="h-3 rounded-full transition-all duration-500 ease-out bg-gradient-to-r from-primary-400 to-primary-600 absolute start-0 top-0"
            style={{ width: `${progress}%` }}
          />
          {/* The gray background is already present as bg-gray-200 */}
        </div>
      </div>

      {/* Question Content */}
      {isCbeCurrent ? (
        <div className="mb-8">
          <QuizCbeQuestion
            key={currentQuestion.id}
            ref={cbeQuestionRef}
            scenarioHtml={passageHtml}
            requirementHtml={questionHtml}
            autoEvaluationJson={currentQuestion.auto_evaluation_json}
            value={answers[currentQuestion.id]}
            onChange={(value) => {
              const id = currentQuestion.id;
              setAnswers((prev) => {
                if (prev[id] === value) return prev;
                const next = { ...prev };
                if (value === undefined) delete next[id];
                else next[id] = value;
                return next;
              });
              setShowIncorrectNotice(false);
            }}
            renderHtml={renderHtmlWithMath}
          />
        </div>
      ) : (
      <div className="mb-8">
        {/* Render passage and question together if passage exists */}
        {hasPassage ? (
          <div className="mb-6 p-4 bg-gray-50 rounded-lg border border-gray-200">
            <h3 className="text-sm font-semibold text-gray-700 mb-2">{t("quizViewer.passageLabel")}</h3>
            <QuizSideBySide
              originalHtml={showFullPassage || !isPassageLong ? renderHtmlWithMath(passageHtml) : renderHtmlWithMath(passageToShow)}
              // A shortened passage is shown alone; its translation comes with "Show more".
              translationHtml={showFullPassage || !isPassageLong ? translatedHtml(currentQuestion.parent_rich_text?.id) : null}
              locale={quizTranslation.locale}
              label={quizTranslation.label}
              originalClassName="text-sm text-gray-800 leading-relaxed"
            />
            {isPassageLong && (
              <button
                className="mt-2 text-primary-600 hover:underline text-xs font-medium focus:outline-none"
                onClick={() => setShowFullPassage((prev) => !prev)}
                type="button"
              >
                {showFullPassage ? t("quizViewer.showLess") : t("quizViewer.showMore")}
              </button>
            )}
            {/* Question text inside the same box */}
            <div className="mt-4 space-y-2">
              <h3 className="text-sm font-semibold text-gray-700">{t("quizViewer.questionLabel")}</h3>
              <QuizSideBySide
                originalHtml={renderHtmlWithMath(questionHtml || t("quizViewer.questionTextUnavailable"))}
                translationHtml={translatedHtml(questionTextId)}
                locale={quizTranslation.locale}
                label={quizTranslation.label}
                originalClassName="text-sm font-medium text-gray-900 leading-relaxed"
              />
            </div>
          </div>
        ) : (
          // No passage, just show question text as before
          <div className="mb-6 space-y-2">
            <h3 className="text-sm font-semibold text-gray-700">{t("quizViewer.questionLabel")}</h3>
            <QuizSideBySide
              originalHtml={renderHtmlWithMath(questionHtml || t("quizViewer.questionTextUnavailable"))}
              translationHtml={translatedHtml(questionTextId)}
              locale={quizTranslation.locale}
              label={quizTranslation.label}
              originalClassName="text-sm font-medium text-gray-900 leading-relaxed"
            />
          </div>
        )}

        {renderInput()}
        {feedbackPanel}
      </div>
      )}

      {/* Navigation */}
      <div className="flex justify-between items-center pt-6 border-t border-gray-200">
        <MyButton
          buttonType="secondary"
          scale="medium"
          disable={current === 0}
          onClick={handlePrev}
          className="flex items-center justify-center min-w-reg-120 space-x-2"
        >
          <span>←</span>
          <span>{t("quizViewer.buttons.previous")}</span>
        </MyButton>

        <div className="flex items-center space-x-2">
          {isAnswered() && (
            <CheckCircle className="w-5 h-5 text-green-500" />
          )}
          <span className="text-sm text-gray-500">
            {isAnswered() ? t("quizViewer.answered") : t("quizViewer.notAnswered")}
          </span>
          {showIncorrectNotice && (
            <span className="text-sm text-danger-600 ms-2">{t("quizViewer.incorrectTryAgain")}</span>
          )}
        </div>

        <MyButton
          buttonType="primary"
          scale="medium"
          disable={!isAnswered() || isSubmitting || checking}
          onClick={primaryAction}
          className="flex items-center justify-center min-w-reg-120 space-x-2"
        >
          <span>{needsCheck ? checkLabel : isSubmitting ? t("quizViewer.buttons.submitting") : current === total - 1 ? t("quizViewer.buttons.finish") : t("quizViewer.buttons.next")}</span>
          {!needsCheck && current !== total - 1 && !isSubmitting && <span>→</span>}
        </MyButton>
      </div>
    </div>
  );
};

export default QuizViewer;
