import { useEffect, useMemo, useRef, useState } from "react";
import { useTranslation } from "react-i18next";
import { Button } from "@/components/ui/button";
import { FormCard, Mark } from "@/components/survey/survey-parts";
import {
  displayedAnswerFor,
  useAssessmentStore,
} from "@/stores/assessment-store";
import { QUESTION_TYPES, type QuestionDto } from "@/types/assessment";
import { cn, parseHtmlToString } from "@/lib/utils";
import { useLiveTestStore } from "@/stores/live-test-store";
import { topSafeAreaInset } from "@/utils/safe-area";
import NetworkStatus from "../network-status";
import { useLiveTestEngine } from "../engine/live-test-engine-context";
import { useLiveTestUi } from "../live-test-ui-context";
import { QuestionHtmlContent } from "../question-html-content";
import {
  buildSurveyBlocks,
  isNumberScale,
  optionLabel,
  sortedOptions,
  type SurveyBlock,
} from "./survey-blocks";

/**
 * The learner's screen for a SURVEY. It is drawn like a Google Form: a title
 * card, then one card per question on a tinted page, sections as pages with
 * Back / Next, and one Submit on the last page. No question palette, no timer,
 * no marks, no question-by-question stepping. The engine above (autosave,
 * submit, resume) is the same one every attempt uses.
 */
export function SurveyLayout() {
  const { t } = useTranslation("questionTest");
  const { isCompact } = useLiveTestUi();
  const { assessmentName, retrySave, openSubmitModal } = useLiveTestEngine();
  const immersiveActive = useLiveTestStore((s) => s.immersiveActive);
  const assessment = useAssessmentStore((s) => s.assessment);
  const answers = useAssessmentStore((s) => s.answers);

  const sections = useMemo(
    () =>
      [...(assessment?.section_dtos ?? [])]
        .filter((s) => (s.question_preview_dto_list?.length ?? 0) > 0)
        .sort((a, b) => a.section_order - b.section_order),
    [assessment],
  );

  const [step, setStep] = useState(0);
  const scrollRef = useRef<HTMLElement>(null);
  useEffect(() => {
    scrollRef.current?.scrollTo({ top: 0, behavior: "auto" });
  }, [step]);

  const total = useMemo(
    () => sections.reduce((n, s) => n + s.question_preview_dto_list.length, 0),
    [sections],
  );
  const answered = useMemo(
    () =>
      sections.reduce(
        (n, s) =>
          n +
          s.question_preview_dto_list.filter((q) =>
            (answers[q.question_id] ?? []).some((a) => a.trim().length > 0),
          ).length,
        0,
      ),
    [sections, answers],
  );

  const section = sections[step];
  const blocks = useMemo(
    () => (section ? buildSurveyBlocks(section.question_preview_dto_list) : []),
    [section],
  );
  const isFirst = step === 0;
  const isLast = step === sections.length - 1;
  const pagePercent = sections.length
    ? Math.round(((step + 1) / sections.length) * 100)
    : 0;

  if (!section) {
    return (
      <div className="fixed inset-0 grid place-items-center bg-primary-50">
        <p className="text-body text-neutral-500">{t("survey.empty")}</p>
      </div>
    );
  }

  const sectionDescription =
    section.description?.content &&
    parseHtmlToString(section.description.content).trim()
      ? section.description.content
      : "";

  return (
    <div
      data-survey-form
      className="fixed inset-0 flex w-full flex-col overflow-hidden bg-primary-50"
      style={{ // design-lint-ignore: dynamic safe-area inset padding
        paddingTop: topSafeAreaInset(immersiveActive),
      }}
    >
      <NetworkStatus onRetrySave={retrySave} />

      <main
        ref={scrollRef}
        className="min-h-0 flex-1 overflow-auto overscroll-contain px-3 py-4 md:px-6 md:py-6"
      >
        <div className="mx-auto flex w-full max-w-4xl flex-col gap-3">
          {/* Title card on the first page, a section header on the others. */}
          {isFirst ? (
            <FormCard accent>
              <h1 className="text-h2 font-semibold text-neutral-900">
                {assessmentName || t("survey.defaultTitle")}
              </h1>
              <p className="mt-3 text-caption text-neutral-500">
                {t("survey.progressText", { answered, total })}
              </p>
            </FormCard>
          ) : null}

          <FormCard header={section.name}>
            {sectionDescription ? (
              <QuestionHtmlContent
                html={sectionDescription}
                className="text-body text-neutral-600"
              />
            ) : (
              <p className="text-caption text-neutral-500">
                {t("survey.sectionOf", { current: step + 1, total: sections.length })}
              </p>
            )}
          </FormCard>

          {blocks.map((block) => (
            <SurveyBlockView key={block.key} block={block} compact={isCompact} />
          ))}

          {/* Back / Next / Submit and the page progress sit at the end of the
              form, as in Google Forms, not in a bar pinned to the screen. */}
          <div className="flex flex-wrap items-center gap-3 py-2">
            {!isFirst && (
              <Button
                type="button"
                variant="outline"
                onClick={() => setStep((s) => Math.max(0, s - 1))}
              >
                {t("survey.back")}
              </Button>
            )}
            {isLast ? (
              <Button type="button" onClick={openSubmitModal}>
                {t("survey.submit")}
              </Button>
            ) : (
              <Button
                type="button"
                onClick={() => setStep((s) => Math.min(sections.length - 1, s + 1))}
              >
                {t("survey.next")}
              </Button>
            )}
            <span className="flex-1" />
            <div className="flex min-w-0 flex-col items-end gap-1">
              <span className="text-caption text-neutral-600">
                {t("survey.pageOf", { current: step + 1, total: sections.length })}
              </span>
              <div
                role="progressbar"
                aria-valuemin={0}
                aria-valuemax={100}
                aria-valuenow={pagePercent}
                aria-label={t("survey.progressAria")}
                className="h-2 w-40 overflow-hidden rounded-full bg-primary-100"
              >
                <div
                  className="h-full rounded-full bg-primary-500 transition-all"
                  style={{ width: `${pagePercent}%` }} // design-lint-ignore: dynamic progress width
                />
              </div>
            </div>
          </div>
        </div>
      </main>
    </div>
  );
}

/** Reads and writes one question's answer in the shared attempt store. */
function useQuestionAnswer(q: QuestionDto) {
  const answers = useAssessmentStore((s) => s.answers);
  const draftAnswers = useAssessmentStore((s) => s.draftAnswers);
  const setAnswer = useAssessmentStore((s) => s.setAnswer);
  const commitDraft = useAssessmentStore((s) => s.commitDraft);
  const setQuestionState = useAssessmentStore((s) => s.setQuestionState);

  const value = displayedAnswerFor({ answers, draftAnswers }, q.question_id) ?? [];
  const write = (next: string[]) => {
    setAnswer(q.question_id, next);
    // Themes that save on a button keep a draft; a survey has no such button.
    commitDraft(q.question_id);
    setQuestionState(q.question_id, { isVisited: true });
  };
  return { value, write };
}

function SurveyBlockView({
  block,
  compact,
}: {
  block: SurveyBlock;
  compact: boolean;
}) {
  if (block.kind === "grid") {
    return compact ? (
      <>
        {block.questions.map((q) => (
          <StatementCard key={q.question_id} q={q} />
        ))}
      </>
    ) : (
      <RatingGrid questions={block.questions} />
    );
  }
  return <QuestionCard q={block.question} />;
}

/** Desktop: statements down the side, the shared scale across the top. */
function RatingGrid({ questions }: { questions: QuestionDto[] }) {
  const { t } = useTranslation("questionTest");
  const columns = sortedOptions(questions[0]);
  return (
    <section className="overflow-hidden rounded-lg border border-neutral-200 bg-white">
      <p className="px-6 pt-5 text-subtitle text-neutral-900">{t("survey.rateEach")}</p>
      <div className="overflow-x-auto p-2 pt-3">
        <table className="w-full border-collapse text-start">
          <thead>
            <tr>
              <th scope="col" className="px-4 py-3 text-start">
                <span className="sr-only">{t("survey.statement")}</span>
              </th>
              {columns.map((o) => (
                <th
                  key={o.id}
                  scope="col"
                  className="w-24 px-2 py-3 text-center text-caption font-normal text-neutral-600"
                >
                  <QuestionHtmlContent html={o.text.content} inline />
                </th>
              ))}
            </tr>
          </thead>
          <tbody>
            {questions.map((q, i) => (
              <GridRow key={q.question_id} q={q} index={i} />
            ))}
          </tbody>
        </table>
      </div>
    </section>
  );
}

function GridRow({ q, index }: { q: QuestionDto; index: number }) {
  const { value, write } = useQuestionAnswer(q);
  const options = sortedOptions(q);
  return (
    <tr className={cn(index % 2 === 0 && "bg-neutral-50")}>
      <th scope="row" className="px-4 py-3 text-start align-middle text-body font-normal text-neutral-900">
        <QuestionHtmlContent html={q.question.content} inline />
      </th>
      {options.map((o) => {
        const selected = value.includes(o.id);
        return (
          <td key={o.id} className="px-2 py-3 text-center align-middle">
            <button
              type="button"
              role="radio"
              aria-checked={selected}
              aria-label={optionLabel(o.text.content)}
              onClick={() => write([o.id])}
              className="inline-grid size-8 place-items-center rounded-full hover:bg-primary-50"
            >
              <Mark selected={selected} />
            </button>
          </td>
        );
      })}
    </tr>
  );
}

/** Phone: each statement is its own card with the scale as a radio list. */
function StatementCard({ q }: { q: QuestionDto }) {
  const { value, write } = useQuestionAnswer(q);
  return (
    <FormCard>
      <QuestionHtmlContent
        html={q.question.content}
        className="mb-3 text-subtitle text-neutral-900 [&_p:last-child]:mb-0"
      />
      <OptionList q={q} value={value} write={write} />
    </FormCard>
  );
}

/** Vertical radio / checkbox list, the way a form draws choices. */
function OptionList({
  q,
  value,
  write,
}: {
  q: QuestionDto;
  value: string[];
  write: (next: string[]) => void;
}) {
  const multi = q.question_type === QUESTION_TYPES.MCQM;
  return (
    <div role={multi ? "group" : "radiogroup"} className="flex flex-col">
      {sortedOptions(q).map((o) => {
        const selected = value.includes(o.id);
        return (
          <button
            key={o.id}
            type="button"
            role={multi ? "checkbox" : "radio"}
            aria-checked={selected}
            onClick={() =>
              write(
                multi
                  ? selected
                    ? value.filter((v) => v !== o.id)
                    : [...value, o.id]
                  : [o.id],
              )
            }
            className="flex items-center gap-3 rounded-md px-1 py-2 text-start hover:bg-neutral-50"
          >
            <Mark selected={selected} square={multi} />
            <span className="min-w-0 flex-1 text-body text-neutral-800">
              <QuestionHtmlContent html={o.text.content} inline />
            </span>
          </button>
        );
      })}
    </div>
  );
}

/** Any other question: its own card, drawn as a form control. */
function QuestionCard({ q }: { q: QuestionDto }) {
  const { t } = useTranslation("questionTest");
  const { value, write } = useQuestionAnswer(q);
  const multi = q.question_type === QUESTION_TYPES.MCQM;
  const underline =
    "w-full border-0 border-b border-neutral-300 bg-transparent px-0 py-2 text-body text-neutral-900 outline-none transition-colors placeholder:text-neutral-400 focus:border-b-2 focus:border-primary-500";

  let control: React.ReactNode;
  switch (q.question_type) {
    case QUESTION_TYPES.LONG_ANSWER:
      control = (
        <textarea
          value={value[0] ?? ""}
          onChange={(e) => write([e.target.value])}
          rows={2}
          aria-label={t("common.yourAnswer")}
          placeholder={t("common.yourAnswer")}
          className={cn(underline, "resize-y")}
        />
      );
      break;
    case QUESTION_TYPES.ONE_WORD:
    case QUESTION_TYPES.NUMERIC:
      control = (
        <input
          type={q.question_type === QUESTION_TYPES.NUMERIC ? "number" : "text"}
          value={value[0] ?? ""}
          onChange={(e) => write([e.target.value])}
          aria-label={t("common.yourAnswer")}
          placeholder={t("common.yourAnswer")}
          className={cn(underline, "md:w-1/2")}
        />
      );
      break;
    case QUESTION_TYPES.MCQS:
    case QUESTION_TYPES.MCQM:
    case QUESTION_TYPES.TRUE_FALSE:
      control = isNumberScale(q) ? (
        // A 0-10 scale: the numbers over one row of radios, like a linear scale.
        <div role="radiogroup" className="flex flex-wrap justify-between gap-y-3 md:max-w-xl">
          {sortedOptions(q).map((o) => {
            const selected = value.includes(o.id);
            return (
              <button
                key={o.id}
                type="button"
                role="radio"
                aria-checked={selected}
                onClick={() => write([o.id])}
                className="flex w-9 flex-col items-center gap-2 rounded-md py-1 hover:bg-neutral-50"
              >
                <span className="text-body text-neutral-700">
                  {optionLabel(o.text.content)}
                </span>
                <Mark selected={selected} />
              </button>
            );
          })}
        </div>
      ) : (
        <OptionList q={q} value={value} write={write} />
      );
      break;
    default:
      control = (
        <p className="text-body text-neutral-500">
          {t("questionDisplay.unsupportedType")}
        </p>
      );
  }

  return (
    <FormCard>
      <QuestionHtmlContent
        html={q.question.content}
        className="mb-3 text-subtitle text-neutral-900 [&_p:last-child]:mb-0"
      />
      {multi && (
        <p className="mb-2 text-caption text-neutral-500">{t("survey.selectAll")}</p>
      )}
      {control}
      {!multi &&
        value.length > 0 &&
        (q.question_type === QUESTION_TYPES.MCQS ||
          q.question_type === QUESTION_TYPES.TRUE_FALSE) && (
          <div className="mt-2 flex justify-end">
            <button
              type="button"
              onClick={() => write([])}
              className="text-caption font-semibold text-primary-500 hover:underline"
            >
              {t("survey.clear")}
            </button>
          </div>
        )}
    </FormCard>
  );
}
