import { useRef, useState } from "react";
import { ArrowsClockwise, Check, ChatCircleDots, ChatCircleText, Copy, ListNumbers, Lock, Question, UsersThree } from "@phosphor-icons/react";
import type { TFunction } from "i18next";
import { useTranslation } from "react-i18next";

import { MyButton } from "@/components/design-system/button";
import { ErrorState } from "@/components/design-system/states";
import { Skeleton } from "@/components/ui/skeleton";
import type { AiClassController } from "@/lib/ai-class/controller";
import type { ClassReport, ClassSummary } from "@/lib/ai-class/protocol";
import { cn } from "@/lib/utils";

import { wholeMinutes } from "./format";
import { AnswerText } from "./OwnQuestions";
import { othersMaySee } from "./ScreenStage";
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
  ...(view.written.length > 0 ? [{ label: t("summary.written"), value: number(view.written.length) }] : []),
];

/** The same summary as plain text, to paste into a message or a note. What was kept from the class is not in it. */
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

/** One message: how it stands, and the words once asked for. This page may be on a projector, or the learner's friends near it. */
const PrivateMessage: React.FC<{ message: NonNullable<SummaryView["private"]["items"]>[number] }> = ({ message }) => {
  const { t } = useTranslation("aiClass");
  const [read, setRead] = useState(false);
  const card = useRef<HTMLLIElement>(null);
  const { answer, care_by, open } = message;
  const answeredBy = message.answer_name || t("speaker.fallbackName");
  return (
    <li
      ref={card}
      tabIndex={-1}
      className="flex flex-col gap-2 rounded-xl border border-border bg-card p-3 focus:outline-none focus-visible:ring-2 focus-visible:ring-primary-500"
    >
      <p className="text-body font-semibold text-foreground">
        {open ? t("summary.private.open") : answer ? t("summary.private.replied", { name: answeredBy }) : t("summary.private.care", { name: care_by })}
      </p>
      <div aria-live="polite">
        {read && (
          <div className="flex flex-col gap-1">
            <p className="break-words text-body text-foreground">{message.text}</p>
            <p className="text-caption text-muted-foreground">{t("summary.private.by", { name: message.by_name })}</p>
            {answer && <p className="break-words text-body text-foreground">{t("summary.private.answer", { name: answeredBy, text: answer })}</p>}
          </div>
        )}
      </div>
      {!read && (
        <MyButton
          type="button" buttonType="secondary"
          onClick={() => {
            setRead(true);
            card.current?.focus(); // the button they pressed goes
          }}
          className="min-h-11 min-w-24 self-start"
        >
          {t("notice.read")}
        </MyButton>
      )}
    </li>
  );
};

/** What came from learners who may need help: first of all, and only for those who may read it. */
const PrivateMessages: React.FC<{ messages: SummaryView["private"] }> = ({ messages }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const { n, items } = messages;
  if (n === 0) return null;
  return (
    <section className="flex flex-col gap-3 rounded-xl border border-warning-200 bg-warning-50 p-4">
      <h3 className="flex items-center gap-2 text-subtitle font-semibold text-foreground">
        <Lock size={18} weight="fill" className="shrink-0 text-warning-600" aria-hidden="true" />
        {t("summary.private.title", { count: n, n: number(n) })}
      </h3>
      {items === null ? (
        <p className="text-body text-foreground">{t("summary.private.hidden")}</p>
      ) : (
        <ul className="flex flex-col gap-2">
          {items.map((message) => (
            <PrivateMessage key={message.id} message={message} />
          ))}
        </ul>
      )}
    </section>
  );
};

const Ready: React.FC<{ summary: ClassSummary; classTitle: string; teacherName: string }> = ({ summary, classTitle, teacherName }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const view = summaryView(summary);
  const say: Say = { t, number, time: (ms) => t("end.minutes", { count: wholeMinutes(ms) }) };
  const toAnswer = [...view.open.map((doubt) => ({ doubt, kept: false })), ...view.kept.map((doubt) => ({ doubt, kept: true }))];
  return (
    <section className="flex flex-col gap-5 rounded-2xl border border-border bg-card p-5 shadow-sm sm:p-6">
      <header className="flex flex-wrap items-center justify-between gap-3">
        <h2 className="text-h3 font-semibold text-foreground">{t("summary.title")}</h2>
        <CopyButton text={() => asText(say, classTitle || t("summary.title"), view)} />
      </header>
      <PrivateMessages messages={view.private} />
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
          {toAnswer.length === 0 ? (
            <p className="text-body text-muted-foreground">{t("summary.openNone")}</p>
          ) : (
            <ul className="flex flex-col gap-2">
              {toAnswer.map(({ doubt, kept }) => (
                <li key={doubt.id} className="flex flex-col gap-1 rounded-xl border border-border p-3">
                  <p className="break-words text-body text-foreground">{doubt.text}</p>
                  <p className="text-caption text-muted-foreground">
                    {t("summary.asked", { name: doubt.by_name })}
                    {doubt.votes > 0 && ` · ${t("summary.votes", { count: doubt.votes, votes: number(doubt.votes) })}`}
                    {kept && !doubt.again && ` · ${t("summary.kept")}`}
                  </p>
                  {!!doubt.again && (
                    <p className="break-words text-caption text-foreground">{t("summary.stillNotClear", { answer: doubt.answer ?? "" })}</p>
                  )}
                </li>
              ))}
            </ul>
          )}
        </Part>
      )}

      {view.written.length > 0 && (
        <Part icon={<ChatCircleText size={18} aria-hidden="true" />} title={t("summary.writtenTitle")}>
          <ul
            // Focusable, so the list can be scrolled from the keyboard.
            tabIndex={0}
            aria-label={t("summary.writtenTitle")}
            className="flex max-h-96 flex-col gap-3 overflow-y-auto rounded-xl border border-border p-3"
          >
            {view.written.map((doubt) => (
              <li key={doubt.id} className="flex flex-col gap-1">
                <p className="break-words text-body font-semibold text-foreground">{doubt.text}</p>
                <p className="text-caption text-muted-foreground">{t("summary.asked", { name: doubt.by_name })}</p>
                <AnswerText
                  said={{ answer: doubt.answer, by: doubt.answer_by || null, name: doubt.answer_name, corrected: doubt.corrected }}
                  teacherName={teacherName}
                  toStaff
                />
              </li>
            ))}
          </ul>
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
  if (summaryStatus === "ready" && summary) {
    // A meeting goes on when her class is over: names and results are not for everyone who sees a shared screen.
    if (othersMaySee(controller)) {
      return (
        <section className="flex flex-col gap-1 rounded-2xl border border-border bg-card p-5 shadow-sm sm:p-6">
          <h2 className="text-h3 font-semibold text-foreground">{t("summary.title")}</h2>
          <p role="status" className="text-body text-foreground">{t("meet.sharingNames")}</p>
        </section>
      );
    }
    return <Ready summary={summary} classTitle={details?.title ?? ""} teacherName={details?.teacherName ?? t("assist.lead.title")} />;
  }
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
