import { useTranslation } from "react-i18next";
import {
  Select,
  SelectContent,
  SelectItem,
  SelectTrigger,
  SelectValue,
} from "@/components/ui/select";
import { cn } from "@/lib/utils";
import type { SurveyOption, SurveyQuestion } from "@/services/survey";
import { Mark } from "./survey-parts";
import {
  scaleValues,
  SURVEY_MAX_TEXT,
  type SurveyAnswers,
  type SurveyAnswerValue,
  type SurveyBlock,
  type SurveyIssue,
} from "./survey-form-logic";

export interface QuestionViewProps {
  answers: SurveyAnswers;
  issues: Record<string, SurveyIssue>;
  /** Position of each question in the whole survey, for the number badge. */
  numbers: Record<string, number>;
  onChange: (questionId: string, value: SurveyAnswerValue) => void;
}

// Static class names so Tailwind can see them.
const COLS: Record<number, string> = {
  1: "grid-cols-1",
  2: "grid-cols-2",
  3: "grid-cols-3",
  4: "grid-cols-4",
  5: "grid-cols-5",
  6: "grid-cols-6",
  7: "grid-cols-7",
};

/** A rating with more options than this is drawn as option cards, not pills. */
const MAX_PILLS = 7;

const FIELD =
  "w-full rounded-xl border border-neutral-300 bg-white px-4 py-3 text-body text-neutral-900 outline-none transition-colors placeholder:text-neutral-400 focus:border-primary-500 focus:ring-2 focus:ring-primary-100";

const PILL =
  "flex min-h-11 items-center justify-center rounded-xl border px-2 text-body font-semibold transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-300";
const PILL_ON = "border-primary-500 bg-primary-500 text-white shadow-sm";
const PILL_OFF =
  "border-neutral-200 bg-white text-neutral-700 hover:border-primary-300 hover:bg-primary-50";

function RequiredMark() {
  const { t } = useTranslation("survey");
  return (
    <span className="ms-1 text-danger-600" aria-label={t("form.requiredMark")}>
      *
    </span>
  );
}

function IssueText({ issue }: { issue?: SurveyIssue }) {
  const { t } = useTranslation("survey");
  if (!issue) return null;
  const text =
    issue.kind === "minSelect"
      ? t("issue.minSelect", { min: issue.min })
      : issue.kind === "maxSelect"
        ? t("issue.maxSelect", { max: issue.max })
        : issue.kind === "tooLong"
          ? t("issue.tooLong")
          : issue.kind === "invalid"
            ? t(`issue.invalid${issue.field.charAt(0)}${issue.field.slice(1).toLowerCase()}`)
            : t("issue.required");
  return (
    <p role="alert" data-issue="true" className="mt-3 text-caption font-semibold text-danger-600">
      {text}
    </p>
  );
}

function NumberBadge({ n }: { n: number | undefined }) {
  if (!n) return null;
  return (
    <span
      aria-hidden="true"
      className="mt-0.5 grid size-7 flex-none place-items-center rounded-full bg-primary-50 text-caption font-semibold text-primary-500"
    >
      {n}
    </span>
  );
}

const NOT_APPLICABLE = /^(not applicable|n\/?a)$/i;

/** "1", "2", … for the scale points, and "NA" for a "Not applicable" choice, which is no scale point. */
export function pillMarks(options: SurveyOption[]): string[] {
  let n = 0;
  return options.map((o) => (NOT_APPLICABLE.test(o.label.trim()) ? "NA" : String(++n)));
}

/** "1 Strongly disagree · 2 Disagree …": what each pill number means. */
function Legend({ options }: { options: SurveyOption[] }) {
  const marks = pillMarks(options);
  return (
    <ul aria-hidden="true" className="flex flex-wrap gap-x-4 gap-y-1 text-caption text-neutral-500">
      {options.map((o, i) => (
        <li key={o.id}>
          <span className="font-semibold text-neutral-700">{marks[i]}</span> {o.label}
        </li>
      ))}
    </ul>
  );
}

/** A row of tap targets for a rating: numbers (with a legend), or the words when there are few. */
function OptionPills({
  q,
  pickedId,
  onPick,
  legend,
}: {
  q: SurveyQuestion;
  pickedId: string | undefined;
  onPick: (optionId: string) => void;
  legend: boolean;
}) {
  const options = q.options ?? [];
  const words = options.length <= 3;
  const marks = pillMarks(options);
  return (
    <div className="flex flex-col gap-2">
      <div role="radiogroup" aria-label={q.title} className={cn("grid gap-1.5", COLS[options.length])}>
        {options.map((o, i) => {
          const selected = pickedId === o.id;
          return (
            <button
              key={o.id}
              type="button"
              role="radio"
              aria-checked={selected}
              aria-label={`${q.title}: ${o.label}`}
              title={o.label}
              onClick={() => onPick(o.id)}
              className={cn(PILL, selected ? PILL_ON : PILL_OFF)}
            >
              {words ? o.label : marks[i]}
            </button>
          );
        })}
      </div>
      {legend && !words ? <Legend options={options} /> : null}
    </div>
  );
}

function ChoiceCards({
  q,
  picked,
  multi,
  onChange,
}: {
  q: SurveyQuestion;
  picked: string[];
  multi: boolean;
  onChange: (value: SurveyAnswerValue) => void;
}) {
  const options = q.options ?? [];
  return (
    <div role={multi ? "group" : "radiogroup"} aria-label={q.title} className="flex flex-col gap-2">
      {options.map((o) => {
        const selected = picked.includes(o.id);
        return (
          <button
            key={o.id}
            type="button"
            role={multi ? "checkbox" : "radio"}
            aria-checked={selected}
            onClick={() =>
              onChange({
                optionIds: multi
                  ? selected
                    ? picked.filter((p) => p !== o.id)
                    : [...picked, o.id]
                  : [o.id],
              })
            }
            className={cn(
              "flex w-full items-center gap-3 rounded-xl border px-4 py-3 text-start transition-colors focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-300",
              selected
                ? "border-primary-500 bg-primary-50"
                : "border-neutral-200 bg-white hover:border-primary-300 hover:bg-primary-50",
            )}
          >
            <Mark selected={selected} square={multi} />
            <span className="min-w-0 flex-1 text-body text-neutral-800">{o.label}</span>
          </button>
        );
      })}
    </div>
  );
}

function ScalePills({
  q,
  value,
  onPick,
}: {
  q: SurveyQuestion;
  value: number | undefined;
  onPick: (n: number) => void;
}) {
  const values = scaleValues(q);
  return (
    <div className="flex flex-col gap-2">
      <div role="radiogroup" aria-label={q.title} className="flex flex-wrap gap-1.5">
        {values.map((n) => {
          const selected = value === n;
          return (
            <button
              key={n}
              type="button"
              role="radio"
              aria-checked={selected}
              onClick={() => onPick(n)}
              className={cn(PILL, "min-w-11", selected ? PILL_ON : PILL_OFF)}
            >
              {n}
            </button>
          );
        })}
      </div>
      {q.scale_min_label || q.scale_max_label ? (
        <div className="flex justify-between gap-4 text-caption text-neutral-500">
          <span>{q.scale_min_label}</span>
          <span className="text-end">{q.scale_max_label}</span>
        </div>
      ) : null}
    </div>
  );
}

function QuestionBody({
  q,
  value,
  onChange,
}: {
  q: SurveyQuestion;
  value: SurveyAnswerValue | undefined;
  onChange: (value: SurveyAnswerValue) => void;
}) {
  const { t } = useTranslation("survey");
  const picked = value?.optionIds ?? [];
  const options = q.options ?? [];

  switch (q.type) {
    case "SHORT_TEXT":
      return (
        <input
          type="text"
          value={value?.text ?? ""}
          maxLength={SURVEY_MAX_TEXT}
          onChange={(e) => onChange({ text: e.target.value })}
          aria-label={q.title}
          placeholder={t("form.yourAnswer")}
          className={cn(FIELD, "md:max-w-md")}
        />
      );
    case "EMAIL":
    case "PHONE":
    case "NUMBER":
    case "URL": {
      // The right keyboard on a phone and the browser's own autofill, as on the registration forms.
      const kind = {
        EMAIL: { type: "email", mode: "email", auto: "email", hint: t("form.placeholderEmail") },
        PHONE: { type: "tel", mode: "tel", auto: "tel", hint: t("form.placeholderPhone") },
        NUMBER: { type: "text", mode: "decimal", auto: "off", hint: t("form.placeholderNumber") },
        URL: { type: "url", mode: "url", auto: "url", hint: t("form.placeholderUrl") },
      }[q.type];
      return (
        <input
          type={kind.type}
          inputMode={kind.mode as React.HTMLAttributes<HTMLInputElement>["inputMode"]}
          autoComplete={kind.auto}
          value={value?.text ?? ""}
          maxLength={q.type === "NUMBER" ? 40 : q.type === "PHONE" ? 32 : SURVEY_MAX_TEXT}
          onChange={(e) => onChange({ text: e.target.value })}
          aria-label={q.title}
          placeholder={kind.hint}
          className={cn(FIELD, "md:max-w-md")}
        />
      );
    }
    case "LONG_TEXT":
      return (
        <textarea
          value={value?.text ?? ""}
          maxLength={SURVEY_MAX_TEXT}
          onChange={(e) => onChange({ text: e.target.value })}
          rows={4}
          aria-label={q.title}
          placeholder={t("form.yourAnswer")}
          className={cn(FIELD, "resize-y")}
        />
      );
    case "DATE":
      return (
        <input
          type="date"
          value={value?.text ?? ""}
          onChange={(e) => onChange({ text: e.target.value })}
          aria-label={q.title}
          className={cn(FIELD, "md:max-w-xs")}
        />
      );
    case "DROPDOWN":
      return (
        <Select value={picked[0] ?? ""} onValueChange={(v) => onChange({ optionIds: [v] })}>
          <SelectTrigger className="h-12 rounded-xl md:max-w-md" aria-label={q.title}>
            <SelectValue placeholder={t("form.choose")} />
          </SelectTrigger>
          <SelectContent>
            {options.map((o) => (
              <SelectItem key={o.id} value={o.id}>
                {o.label}
              </SelectItem>
            ))}
          </SelectContent>
        </Select>
      );
    case "SCALE":
      return <ScalePills q={q} value={value?.number} onPick={(n) => onChange({ number: n })} />;
    case "RATING":
      if (options.length >= 2 && options.length <= MAX_PILLS) {
        return (
          <OptionPills
            q={q}
            pickedId={picked[0]}
            onPick={(id) => onChange({ optionIds: [id] })}
            legend
          />
        );
      }
      return <ChoiceCards q={q} picked={picked} multi={false} onChange={onChange} />;
    default:
      return (
        <ChoiceCards q={q} picked={picked} multi={q.type === "MULTI_CHOICE"} onChange={onChange} />
      );
  }
}

/** One question: number, wording, the control, and what is wrong with it. */
function QuestionShell({
  q,
  answers,
  issues,
  numbers,
  onChange,
}: QuestionViewProps & { q: SurveyQuestion }) {
  const { t } = useTranslation("survey");
  const value = answers[q.id];
  const multi = q.type === "MULTI_CHOICE";

  let hint: string | null = null;
  if (multi) {
    if (q.min_select && q.max_select)
      hint = t("form.selectBetween", { min: q.min_select, max: q.max_select });
    else if (q.min_select) hint = t("form.selectAtLeast", { min: q.min_select });
    else if (q.max_select) hint = t("form.selectAtMost", { max: q.max_select });
    else hint = t("form.selectAll");
  }

  const canClear =
    !multi &&
    (q.type === "SINGLE_CHOICE" || q.type === "RATING" || q.type === "SCALE") &&
    ((value?.optionIds?.length ?? 0) > 0 || value?.number !== undefined);

  return (
    <div className={cn("px-5 py-5 md:px-6", issues[q.id] && "bg-danger-50")}>
      <div className="flex gap-3">
        <NumberBadge n={numbers[q.id]} />
        <div className="min-w-0 flex-1">
          <h3 className="whitespace-pre-line text-subtitle text-neutral-900">
            {q.title}
            {q.required ? <RequiredMark /> : null}
          </h3>
          {q.help_text?.trim() ? (
            <p className="mt-1 whitespace-pre-line text-caption text-neutral-500">{q.help_text}</p>
          ) : null}
          {hint ? <p className="mt-1 text-caption text-neutral-500">{hint}</p> : null}
        </div>
      </div>
      {/* Full width, under the wording, so a phone keeps its whole width for the answers. */}
      <div className="mt-3">
        <QuestionBody q={q} value={value} onChange={(v) => onChange(q.id, v)} />
      </div>
      {canClear ? (
        <button
          type="button"
          onClick={() => onChange(q.id, {})}
          className="mt-2 text-caption font-semibold text-primary-500 hover:underline"
        >
          {t("form.clear")}
        </button>
      ) : null}
      <IssueText issue={issues[q.id]} />
    </div>
  );
}

/** Adjacent ratings on one scale: the scale is explained once, then one line per statement. */
function LikertBlock({
  questions,
  answers,
  issues,
  numbers,
  onChange,
}: QuestionViewProps & { questions: SurveyQuestion[] }) {
  const { t } = useTranslation("survey");
  const columns = questions[0].options ?? [];

  if (columns.length < 2 || columns.length > MAX_PILLS) {
    return (
      <>
        {questions.map((q) => (
          <QuestionShell
            key={q.id}
            q={q}
            answers={answers}
            issues={issues}
            numbers={numbers}
            onChange={onChange}
          />
        ))}
      </>
    );
  }

  return (
    <div>
      <div className="bg-neutral-50 px-5 py-4 md:px-6">
        <p className="mb-1 text-caption font-semibold text-neutral-700">{t("form.rateEach")}</p>
        {columns.length > 3 ? <Legend options={columns} /> : null}
      </div>
      <div className="divide-y divide-neutral-100">
        {questions.map((q) => (
          <div key={q.id} className={cn("px-5 py-4 md:px-6", issues[q.id] && "bg-danger-50")}>
            <div className="flex flex-col gap-3 md:flex-row md:items-center md:gap-6">
              <p className="flex gap-3 text-body text-neutral-900 md:w-1/2 md:flex-none">
                <NumberBadge n={numbers[q.id]} />
                <span className="min-w-0 flex-1">
                  {q.title}
                  {q.required ? <RequiredMark /> : null}
                </span>
              </p>
              <div className="md:flex-1">
                <OptionPills
                  q={q}
                  pickedId={answers[q.id]?.optionIds?.[0]}
                  onPick={(id) => onChange(q.id, { optionIds: [id] })}
                  legend={false}
                />
              </div>
            </div>
            <IssueText issue={issues[q.id]} />
          </div>
        ))}
      </div>
    </div>
  );
}

export function BlockView({ block, ...rest }: QuestionViewProps & { block: SurveyBlock }) {
  if (block.kind === "grid") return <LikertBlock questions={block.questions} {...rest} />;
  return <QuestionShell q={block.question} {...rest} />;
}
