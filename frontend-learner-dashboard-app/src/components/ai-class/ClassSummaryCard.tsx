import { useState } from "react";
import { ArrowsClockwise, Check, ChatCircleDots, Copy, ListNumbers, Question, UsersThree } from "@phosphor-icons/react";
import type { TFunction } from "i18next";
import { useTranslation } from "react-i18next";

import { MyButton } from "@/components/design-system/button";
import { ErrorState } from "@/components/design-system/states";
import { Skeleton } from "@/components/ui/skeleton";
import type { AiClassController } from "@/lib/ai-class/controller";
import type { ClassReport, ClassSummary } from "@/lib/ai-class/protocol";
import { cn } from "@/lib/utils";

import { wholeMinutes } from "./format";
import { summaryView, type SummaryView } from "./summary";
import { useNumbers } from "./use-numbers";

const TAUGHT = { all: "summary.taught.all", part: "summary.taught.part", none: "summary.taught.none" } as const;

type T = TFunction<"aiClass">;
type Say = { t: T; number(n: number): string; time(ms: number): string };

const learnerLine = ({ t, number, time }: Say, result: ClassReport | null): string => {
  if (!result) return t("summary.noResult");
  const spent = time(result.present_ms);
  return result.questions > 0
    ? t("summary.learner", { time: spent, correct: number(result.correct), questions: number(result.questions) })
    : t("summary.learnerTime", { time: spent });
};

const roundLine = ({ t, number }: Say, round: { answered: number; correct: number }): string =>
  round.answered > 0 ? t("summary.result", { correct: number(round.correct), answered: number(round.answered) }) : t("summary.nobody");

const factsOf = ({ t, number, time }: Say, view: SummaryView): { label: string; value: string }[] => [
  { label: t("summary.came"), value: number(view.came) },
  ...(view.came > 0
    ? [{ label: t("summary.stayed"), value: t("summary.stayedValue", { stayed: number(view.stayed), came: number(view.came) }) }]
    : []),
  { label: t("summary.length"), value: time(view.lengthMs) },
  ...(view.liveMs ? [{ label: t("summary.live"), value: time(view.liveMs) }] : []),
  ...(view.right === null ? [] : [{ label: t("summary.right"), value: t("summary.percent", { percent: number(view.right) }) }]),
];

/** The same summary as plain text, to paste into a message or a note. */
function asText(say: Say, title: string, view: SummaryView): string {
  const { t } = say;
  const part = (heading: string, lines: string[]) => (lines.length > 0 ? ["", heading, ...lines.map((line) => `- ${line}`)] : []);
  return [
    title,
    ...factsOf(say, view).map(({ label, value }) => `${label}: ${value}`),
    ...part(t("summary.open"), view.open.map((d) => `${d.text} (${t("summary.asked", { name: d.by_name })})`)),
    ...part(t("summary.topics"), view.topics.map((topic) => `${topic.title}: ${t(TAUGHT[topic.taught])}`)),
    ...part(t("summary.questions"), view.rounds.map((round) => `${round.prompt} ${roundLine(say, round)}`)),
    ...part(t("summary.learners"), view.learners.map((l) => `${l.name}: ${learnerLine(say, l.result)}`)),
  ].join("\n");
}

const Part: React.FC<{ icon: React.ReactNode; title: string; children: React.ReactNode }> = ({ icon, title, children }) => (
  <section className="flex flex-col gap-3 border-t border-border pt-5">
    <h3 className="flex items-center gap-2 text-subtitle font-semibold text-foreground">
      {icon}
      {title}
    </h3>
    {children}
  </section>
);

const CopyButton: React.FC<{ text(): string }> = ({ text }) => {
  const { t } = useTranslation("aiClass");
  const [done, setDone] = useState<"copied" | "failed" | null>(null);
  const copy = async () => {
    try {
      await navigator.clipboard.writeText(text());
      setDone("copied");
    } catch {
      setDone("failed");
    }
  };
  return (
    <div className="flex flex-col items-end gap-1">
      <MyButton type="button" buttonType="secondary" onClick={() => void copy()} className="min-h-11 gap-2">
        {done === "copied" ? <Check size={18} /> : <Copy size={18} />}
        {t(done === "copied" ? "summary.copied" : "summary.copy")}
      </MyButton>
      {done === "failed" && <p role="status" className="text-caption text-danger-600">{t("summary.copyFailed")}</p>}
    </div>
  );
};

const Ready: React.FC<{ summary: ClassSummary; classTitle: string }> = ({ summary, classTitle }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const view = summaryView(summary);
  const say: Say = { t, number, time: (ms) => t("end.minutes", { count: wholeMinutes(ms) }) };
  return (
    <section className="flex flex-col gap-5 rounded-2xl border border-border bg-card p-5 shadow-sm sm:p-6">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <h2 className="text-h3 font-semibold text-foreground">{t("summary.title")}</h2>
        <CopyButton text={() => asText(say, classTitle || t("summary.title"), view)} />
      </header>
      <dl className="grid grid-cols-2 gap-3 sm:grid-cols-3">
        {factsOf(say, view).map(({ label, value }) => (
          <div key={label} className="flex flex-col gap-1 rounded-xl bg-muted p-4">
            <dt className="text-caption text-muted-foreground">{label}</dt>
            <dd className="text-title font-semibold tabular-nums text-foreground">{value}</dd>
          </div>
        ))}
      </dl>

      {view.asked > 0 && (
        <Part icon={<ChatCircleDots size={18} aria-hidden="true" />} title={t("summary.open")}>
          {view.open.length === 0 ? (
            <p className="text-body text-muted-foreground">{t("summary.openNone")}</p>
          ) : (
            <ul className="flex flex-col gap-2">
              {view.open.map((doubt) => (
                <li key={doubt.id} className="rounded-xl border border-border p-3">
                  <p className="break-words text-body text-foreground">{doubt.text}</p>
                  <p className="text-caption text-muted-foreground">
                    {t("summary.asked", { name: doubt.by_name })}
                    {doubt.votes > 0 && ` · ${t("summary.votes", { count: doubt.votes, votes: number(doubt.votes) })}`}
                  </p>
                </li>
              ))}
            </ul>
          )}
        </Part>
      )}

      {(view.topics.length > 0 || view.stoppedAt) && (
        <Part icon={<ListNumbers size={18} aria-hidden="true" />} title={t("summary.topics")}>
          {view.stoppedAt && (
            <p className="text-body text-foreground">
              {t("summary.upTo", { topic: number(view.stoppedAt.topic), total: number(view.stoppedAt.count), title: view.stoppedAt.title })}
            </p>
          )}
          <ul className="flex flex-col divide-y divide-border">
            {view.topics.map((topic, index) => (
              <li key={index} className="flex items-baseline justify-between gap-3 py-2 text-body">
                <span className="min-w-0 break-words text-foreground">{topic.title}</span>
                <span className={cn("shrink-0 text-caption font-semibold", topic.taught === "all" ? "text-success-600" : "text-muted-foreground")}>
                  {t(TAUGHT[topic.taught])}
                </span>
              </li>
            ))}
          </ul>
        </Part>
      )}

      {view.rounds.length > 0 && (
        <Part icon={<Question size={18} aria-hidden="true" />} title={t("summary.questions")}>
          <ul className="flex flex-col divide-y divide-border">
            {view.rounds.map((round) => (
              <li key={round.id} className="flex flex-col gap-1 py-2">
                <p className="break-words text-body text-foreground">{round.prompt}</p>
                <p className="flex flex-wrap items-center gap-x-3 text-caption text-muted-foreground">
                  {roundLine(say, round)}
                  {round.weak && (
                    <span className="flex items-center gap-1 font-semibold text-foreground">
                      <ArrowsClockwise size={14} className="text-warning-600" aria-hidden="true" />
                      {t("summary.again")}
                    </span>
                  )}
                </p>
              </li>
            ))}
          </ul>
        </Part>
      )}

      {view.learners.length > 0 && (
        <Part icon={<UsersThree size={18} aria-hidden="true" />} title={t("summary.learners")}>
          <ul className="max-h-96 divide-y divide-border overflow-y-auto rounded-xl border border-border">
            {view.learners.map((learner) => (
              <li key={learner.user_id} className="flex flex-col px-3 py-2">
                <span className="break-words text-body text-foreground">{learner.name}</span>
                <span className="text-caption text-muted-foreground">{learnerLine(say, learner.result)}</span>
              </li>
            ))}
          </ul>
        </Part>
      )}
      <p className="text-caption text-muted-foreground">{t("summary.more")}</p>
    </section>
  );
};

/** For the staff who ran the class, on the page it ends on: what needs doing first, then how it went. */
export const ClassSummaryCard: React.FC<{ controller: AiClassController }> = ({ controller }) => {
  const { t } = useTranslation("aiClass");
  const { summary, summaryStatus, details, retry } = controller;
  if (summaryStatus === "ready" && summary) return <Ready summary={summary} classTitle={details?.title ?? ""} />;
  if (summaryStatus === "error") {
    return <ErrorState title={t("summary.error")} onRetry={retry} className="rounded-2xl border border-border bg-card p-6" />;
  }
  if (summaryStatus !== "loading") return null;
  return (
    <div role="status" className="flex flex-col gap-4 rounded-2xl border border-border bg-card p-6">
      <span className="text-body text-muted-foreground">{t("summary.loading")}</span>
      <Skeleton className="h-10 w-1/2" />
      <Skeleton className="h-20 w-full rounded-xl" />
    </div>
  );
};
