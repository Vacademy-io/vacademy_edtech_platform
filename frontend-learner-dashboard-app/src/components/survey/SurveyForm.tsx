import { useCallback, useEffect, useMemo, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { isAxiosError } from "axios";
import {
  ArrowLeft,
  ArrowRight,
  CheckCircle,
  ClipboardText,
  Clock,
  ListNumbers,
  ShieldCheck,
  UserCircle,
} from "@phosphor-icons/react";
import { Button } from "@/components/ui/button";
import { ErrorState } from "@/components/design-system/states";
import { cn } from "@/lib/utils";
import { getBackendErrorMessage } from "@/utils/error-message";
import { registerBackGuard } from "@/lib/back-guard";
import type {
  RespondentSurvey,
  SurveyAnswerIn,
  SurveySubmitResponse,
} from "@/services/survey";
import { BlockView } from "./survey-questions";
import {
  buildSurveyBlocks,
  countAnswered,
  countQuestions,
  estimateMinutes,
  firstSectionWithIssue,
  sectionIssues,
  toAnswerPayload,
  type SurveyAnswers,
  type SurveyAnswerValue,
  type SurveyIssue,
} from "./survey-form-logic";

export interface SurveyFormProps {
  survey: RespondentSurvey;
  /** Sends the answers. `website` is the hidden bot trap (always "" for a person). */
  onSubmit: (answers: SurveyAnswerIn[], website: string) => Promise<SurveySubmitResponse>;
  /** Draw the hidden bot trap; set for the public link. */
  honeypot?: boolean;
  /** Shown under the thank-you message, for example a link back to the list. */
  afterSubmit?: React.ReactNode;
}

/**
 * A guided questionnaire: a welcome screen that says what it is and who sees the
 * answers, then one card per section with numbered questions, a progress bar and a
 * sticky Back / Next bar, and a thank-you screen. It holds its own answers and
 * knows nothing about the assessment engine, so the signed-in page and the public
 * link share it.
 */
export function SurveyForm({ survey, onSubmit, honeypot, afterSubmit }: SurveyFormProps) {
  const { t } = useTranslation("survey");
  const topRef = useRef<HTMLDivElement>(null);
  const [started, setStarted] = useState(false);
  const [answers, setAnswers] = useState<SurveyAnswers>({});
  const [step, setStep] = useState(0);
  const [issues, setIssues] = useState<Record<string, SurveyIssue>>({});
  const [trap, setTrap] = useState("");
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [thanks, setThanks] = useState<SurveySubmitResponse | null>(null);

  const sections = useMemo(
    () => survey.sections.filter((s) => s.questions.length > 0),
    [survey],
  );
  const section = sections[step];
  const blocks = useMemo(
    () => (section ? buildSurveyBlocks(section.questions) : []),
    [section],
  );
  // 1, 2, 3 … across the whole survey, so a section does not restart the count.
  const numbers = useMemo(() => {
    const out: Record<string, number> = {};
    let n = 0;
    for (const s of sections) for (const q of s.questions) out[q.id] = ++n;
    return out;
  }, [sections]);
  const total = countQuestions({ ...survey, sections });
  const answered = countAnswered({ ...survey, sections }, answers);
  const isFirst = step === 0;
  const isLast = step === sections.length - 1;
  const minutes = estimateMinutes({ ...survey, sections });

  const scrollTop = useCallback(() => {
    topRef.current?.scrollIntoView({ block: "start", behavior: "auto" });
  }, []);

  const setAnswer = useCallback((questionId: string, value: SurveyAnswerValue) => {
    setAnswers((prev) => ({ ...prev, [questionId]: value }));
    setIssues((prev) => {
      if (!(questionId in prev)) return prev;
      const { [questionId]: _removed, ...rest } = prev;
      return rest;
    });
  }, []);

  // After a blocked Next or Submit, bring the first problem into view: on a phone it is often
  // well below the screen, and a faint tint is no explanation.
  const revealFirstIssue = useCallback(() => {
    window.setTimeout(() => {
      topRef.current
        ?.querySelector("[data-issue]")
        ?.scrollIntoView({ block: "center", behavior: "smooth" });
    }, 60);
  }, []);

  const goNext = () => {
    if (!section) return;
    const found = sectionIssues(section, answers);
    if (Object.keys(found).length > 0) {
      setIssues(found);
      revealFirstIssue();
      return;
    }
    setIssues({});
    setStep((s) => Math.min(sections.length - 1, s + 1));
    scrollTop();
  };

  const goBack = () => {
    setIssues({});
    setStep((s) => Math.max(0, s - 1));
    scrollTop();
  };

  // Android's hardware back: on a later page it steps to the previous page, so a
  // stray press does not leave the form and drop the answers. On the welcome screen,
  // the first page, or once submitted, it leaves as usual.
  const stepRef = useRef(step);
  stepRef.current = step;
  const liveRef = useRef(false);
  liveRef.current = started && thanks === null;
  useEffect(
    () =>
      registerBackGuard(() => {
        if (!liveRef.current || stepRef.current === 0) return false;
        setIssues({});
        setStep((s) => Math.max(0, s - 1));
        scrollTop();
        return true;
      }),
    [scrollTop],
  );

  const submit = async () => {
    const bad = firstSectionWithIssue({ ...survey, sections }, answers);
    if (bad >= 0) {
      setStep(bad);
      setIssues(sectionIssues(sections[bad], answers));
      revealFirstIssue();
      return;
    }
    setSubmitting(true);
    setError(null);
    try {
      const res = await onSubmit(toAnswerPayload({ ...survey, sections }, answers), trap);
      setThanks(res);
      scrollTop();
    } catch (e) {
      if (isAxiosError(e) && e.response?.status === 429) {
        setError(t("page.tooMany"));
      } else {
        setError(getBackendErrorMessage(e, t("page.submitError")));
      }
    } finally {
      setSubmitting(false);
    }
  };

  const shell = "mx-auto w-full max-w-3xl";

  if (thanks) {
    return (
      <div ref={topRef} className={shell}>
        <div
          data-dflt-card=""
          className="overflow-hidden rounded-2xl border border-neutral-200 bg-white px-6 py-10 text-center shadow-sm md:px-10"
        >
          <span className="mx-auto grid size-16 place-items-center rounded-full bg-success-50">
            <CheckCircle size={40} weight="fill" className="text-success-600" />
          </span>
          <h1 className="mt-5 text-h2 font-semibold text-neutral-900">{t("thanks.heading")}</h1>
          <p className="mx-auto mt-2 max-w-md whitespace-pre-line text-body text-neutral-700">
            {thanks.thank_you_message?.trim() || t("thanks.recorded")}
          </p>
          <p className="mt-1 text-caption text-neutral-500">{survey.title}</p>
          {afterSubmit ? <div className="mt-6 flex justify-center">{afterSubmit}</div> : null}
        </div>
      </div>
    );
  }

  if (!section) {
    return (
      <div ref={topRef} className={shell}>
        <div data-dflt-card="" className="rounded-2xl border border-neutral-200 bg-white p-6 shadow-sm">
          <h1 className="text-h2 font-semibold text-neutral-900">{survey.title}</h1>
          <p className="mt-3 text-body text-neutral-500">{t("form.empty")}</p>
        </div>
      </div>
    );
  }

  if (!started) {
    return (
      <div ref={topRef} className={shell}>
        <div
          data-dflt-card=""
          className="overflow-hidden rounded-2xl border border-neutral-200 bg-white shadow-sm"
        >
          <div className="bg-primary-50 px-6 py-8 md:px-10 md:py-10">
            <span className="grid size-12 place-items-center rounded-2xl bg-white text-primary-500 shadow-sm">
              <ClipboardText size={26} weight="duotone" />
            </span>
            <h1 className="mt-4 text-h2 font-semibold text-neutral-900">
              {survey.title || t("form.untitled")}
            </h1>
            {survey.description?.trim() ? (
              <p className="mt-2 whitespace-pre-line text-body text-neutral-600">
                {survey.description}
              </p>
            ) : null}
          </div>
          <div className="flex flex-col gap-5 px-6 py-6 md:px-10">
            <ul className="flex flex-wrap gap-2 text-caption text-neutral-700">
              <li className="inline-flex items-center gap-1.5 rounded-full bg-neutral-100 px-3 py-1.5">
                <ListNumbers size={16} />
                {t("list.questions", { count: total })}
              </li>
              <li className="inline-flex items-center gap-1.5 rounded-full bg-neutral-100 px-3 py-1.5">
                <Clock size={16} />
                {t("form.minutes", { count: minutes })}
              </li>
            </ul>
            <div className="flex gap-3 rounded-xl border border-neutral-200 bg-neutral-50 p-4">
              {survey.anonymous ? (
                <ShieldCheck size={24} weight="duotone" className="mt-0.5 flex-none text-success-600" />
              ) : (
                <UserCircle size={24} weight="duotone" className="mt-0.5 flex-none text-primary-500" />
              )}
              <div className="min-w-0">
                <p className="text-subtitle text-neutral-900">
                  {survey.anonymous ? t("form.privacyAnonymousTitle") : t("form.privacyNamedTitle")}
                </p>
                <p className="text-caption text-neutral-600">
                  {survey.anonymous ? t("form.anonymousNote") : t("form.namedNote")}
                </p>
              </div>
            </div>
            <Button
              type="button"
              className="h-12 px-8 md:self-start"
              onClick={() => {
                setStarted(true);
                scrollTop();
              }}
            >
              {t("form.start")}
              <ArrowRight />
            </Button>
          </div>
        </div>
      </div>
    );
  }

  const pageHasIssues = Object.keys(issues).length > 0;

  return (
    <div ref={topRef} className={cn(shell, "flex flex-col gap-4")}>
      <div className="flex flex-col gap-2">
        <div className="flex items-baseline justify-between gap-3 text-caption text-neutral-600">
          <span className="min-w-0 truncate font-semibold text-neutral-800">{survey.title}</span>
          <span className="flex-none">{t("form.progress", { answered, total })}</span>
        </div>
        <div
          role="progressbar"
          aria-valuemin={0}
          aria-valuemax={sections.length}
          aria-valuenow={step + 1}
          aria-label={t("form.progressAria")}
          className="flex gap-1"
        >
          {sections.map((s, i) => (
            <span
              key={s.id}
              className={cn(
                "h-1.5 flex-1 rounded-full transition-colors",
                i < step ? "bg-primary-500" : i === step ? "bg-primary-300" : "bg-primary-100",
              )}
            />
          ))}
        </div>
      </div>

      <section
        data-dflt-card=""
        className="overflow-hidden rounded-2xl border border-neutral-200 bg-white shadow-sm"
      >
        {sections.length > 1 || section.title.trim() ? (
          <div className="border-b border-primary-100 bg-primary-50 px-5 py-4 md:px-6">
            {sections.length > 1 ? (
              <p className="text-caption font-semibold uppercase tracking-wide text-primary-500">
                {t("form.sectionOf", { current: step + 1, total: sections.length })}
              </p>
            ) : null}
            {section.title.trim() ? (
              <h2 className="mt-1 text-h3 font-semibold text-neutral-900">{section.title}</h2>
            ) : null}
            {section.description?.trim() ? (
              <p className="mt-1 whitespace-pre-line text-body text-neutral-600">
                {section.description}
              </p>
            ) : null}
          </div>
        ) : null}
        <div className="divide-y divide-neutral-100">
          {blocks.map((block) => (
            <BlockView
              key={block.key}
              block={block}
              answers={answers}
              issues={issues}
              numbers={numbers}
              onChange={setAnswer}
            />
          ))}
        </div>
      </section>

      {honeypot ? (
        <input
          type="text"
          name="website"
          value={trap}
          onChange={(e) => setTrap(e.target.value)}
          tabIndex={-1}
          autoComplete="off"
          aria-hidden="true"
          className="sr-only"
        />
      ) : null}

      {pageHasIssues ? (
        <p role="alert" className="text-caption font-semibold text-danger-600">
          {t("issue.pageHasIssues")}
        </p>
      ) : null}
      {error ? <ErrorState variant="inline" message={error} /> : null}

      {/* On the public link this bar runs edge to edge on a phone and stays in
          view. Inside the signed-in app, in the default look, it is one more
          card of the page (the card rules only reach the app shell). */}
      <div
        data-dflt-card=""
        className="sticky bottom-0 z-10 -mx-4 flex items-center gap-3 border-t border-neutral-200 bg-white px-4 py-3 dflt:[[data-app-shell]_&]:mx-0 md:mx-0 md:rounded-2xl md:border md:px-5 md:shadow-sm"
      >
        {!isFirst && (
          <Button
            type="button"
            variant="outline"
            className="h-11"
            onClick={goBack}
            disabled={submitting}
          >
            <ArrowLeft />
            {t("form.back")}
          </Button>
        )}
        <span className="ms-auto hidden text-caption text-neutral-500 sm:block">
          {t("form.sectionOf", { current: step + 1, total: sections.length })}
        </span>
        {isLast ? (
          <Button
            type="button"
            className="h-11 flex-1 px-8 sm:flex-none"
            onClick={submit}
            disabled={submitting}
          >
            {submitting ? t("form.submitting") : t("form.submit")}
          </Button>
        ) : (
          <Button type="button" className="h-11 flex-1 px-8 sm:flex-none" onClick={goNext}>
            {t("form.next")}
            <ArrowRight />
          </Button>
        )}
      </div>
    </div>
  );
}
