import {
  ArrowsClockwise, CalendarBlank, CalendarX, ChatCircleDots, CheckCircle, Clock, Crown, Fire, Info, PlayCircle, Star, Warning,
} from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { MyButton } from "@/components/design-system/button";
import { ErrorState } from "@/components/design-system/states";
import { Skeleton } from "@/components/ui/skeleton";
import { sameWords, type ClassEnding, type ClassState } from "@/lib/ai-class/class-state";
import type { AiClassController } from "@/lib/ai-class/controller";
import type { AskedQuestion, ClassReport } from "@/lib/ai-class/protocol";
import { cn } from "@/lib/utils";

import { ClassSummaryCard } from "./ClassSummaryCard";
import { endingView, wholeMinutes, type EndingView } from "./format";
import { AnswerText, PrivateReplies } from "./OwnQuestions";
import { useKeepPlace } from "./use-keep-place";
import { useNumbers } from "./use-numbers";

const firstName = (name: string | null): string => (name ?? "").trim().split(/\s+/)[0] ?? "";

/** The top three on their steps: second, first, third. */
const Podium: React.FC<{ podium: ClassEnding["podium"]; me: ClassReport | null; myName: string | null }> = ({ podium, me, myName }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const steps = [
    { row: podium[1], step: "h-20", order: "order-1" },
    { row: podium[0], step: "h-28", order: "order-2" },
    { row: podium[2], step: "h-14", order: "order-3" },
  ];
  return (
    <section aria-label={t("end.podium")} className="flex flex-col gap-4">
      <h2 className="text-center text-subtitle font-semibold text-muted-foreground">{t("end.podium")}</h2>
      <ol className="mx-auto flex w-full max-w-md items-end justify-center gap-2 sm:gap-3">
        {[steps[1], steps[0], steps[2]].map((place) => {
          if (!place?.row) return null;
          const { row, step, order } = place;
          const mine = me !== null && me.rank === row.rank && me.points === row.points && (me.label ?? firstName(myName)) === row.name;
          const first = row.rank === 1;
          return (
            <li
              key={order}
              className={cn(
                "flex min-w-0 flex-1 flex-col items-center gap-2 motion-safe:animate-in motion-safe:fade-in-0 motion-safe:slide-in-from-bottom-8 motion-safe:duration-700",
                order,
              )}
            >
              {first && <Crown size={32} weight="fill" className="text-warning-600" aria-hidden="true" />}
              <p className={cn("w-full truncate text-center text-foreground", first ? "text-title font-bold" : "text-subtitle font-semibold")}>
                {row.name}
              </p>
              <p className="text-caption tabular-nums text-muted-foreground">
                {t("header.points", { count: row.points, points: number(row.points) })}
              </p>
              <div
                className={cn(
                  "grid w-full place-items-start justify-center rounded-t-2xl pt-2 text-h2 font-bold tabular-nums",
                  step,
                  first ? "bg-primary-500 text-primary-foreground" : "bg-primary-100 text-foreground",
                  mine && "ring-2 ring-primary-500 ring-offset-2 ring-offset-canvas",
                )}
              >
                <span className="sr-only">{t("scores.rank", { rank: number(row.rank) })}</span>
                <span aria-hidden="true">{number(row.rank)}</span>
              </div>
            </li>
          );
        })}
      </ol>
    </section>
  );
};

const Fact: React.FC<{ icon: React.ReactNode; label: string; value: string }> = ({ icon, label, value }) => (
  <div className="flex flex-col gap-1 rounded-xl bg-muted p-4">
    <dt className="flex items-center gap-1.5 text-caption text-muted-foreground">
      {icon}
      {label}
    </dt>
    <dd className="text-title font-semibold tabular-nums text-foreground">{value}</dd>
  </div>
);

/** What this learner asked, with the answers: here they can be read again in peace. */
const Asked: React.FC<{ asked: AskedQuestion[]; teacherName: string }> = ({ asked, teacherName }) => {
  const { t } = useTranslation("aiClass");
  return (
    <div className="flex flex-col gap-3">
      <h3 className="flex items-center gap-2 text-subtitle font-semibold text-foreground">
        <ChatCircleDots size={18} className="text-primary-500" aria-hidden="true" />
        {t("end.asked")}
      </h3>
      <ul className="flex flex-col gap-3">
        {asked.map((question, place) => (
          <li key={place} className="flex flex-col gap-1">
            <p className="break-words text-body font-semibold text-foreground">{question.text}</p>
            {question.answer && <AnswerText said={question} teacherName={teacherName} />}
            {!(question.answered && question.answer) && (
              <p className="text-body text-muted-foreground">
                {t(question.answered ? "doubts.own.aloud" : question.answer ? "end.askedAgain" : "end.askedOpen")}
              </p>
            )}
          </li>
        ))}
      </ul>
    </div>
  );
};

const OwnReport: React.FC<{ report: ClassReport; name: string | null; teacherName: string }> = ({ report, name, teacherName }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const first = firstName(name);
  // The class stopped before its first question: there is no result to show.
  const asked = report.questions > 0;
  // Praise only where it is true; everyone else is thanked.
  const good = report.questions > 0 && report.correct * 2 >= report.questions;
  return (
    <section className="flex flex-col gap-5 rounded-2xl border border-border bg-card p-5 shadow-sm sm:p-6">
      <header className="flex flex-wrap items-end justify-between gap-x-6 gap-y-3">
        <div>
          <h2 className="text-h3 font-semibold text-foreground">{first ? t(good ? "end.wellDone" : "end.thanks", { name: first }) : t("end.yours")}</h2>
          <p className="text-subtitle text-muted-foreground">
            {asked ? t("scores.rankOf", { rank: number(report.rank), of: number(report.of) }) : t("end.noQuestions")}
          </p>
        </div>
        {asked && (
          <p className="flex items-baseline gap-2">
            <span className="text-display font-bold tabular-nums text-foreground">{number(report.points)}</span>
            <span className="flex items-center gap-1 text-body text-muted-foreground">
              <Star size={16} weight="fill" className="text-primary-500" aria-hidden="true" />
              {t("end.points")}
            </span>
          </p>
        )}
      </header>
      <dl className="grid grid-cols-1 gap-3 xs:grid-cols-2 sm:grid-cols-3">
        {asked && (
          <>
            <Fact
              icon={<CheckCircle size={16} weight="fill" className="text-success-600" aria-hidden="true" />}
              label={t("end.right")}
              value={t("end.rightValue", { correct: number(report.correct), questions: number(report.questions) })}
            />
            <Fact
              icon={<Fire size={16} weight="fill" className="text-warning-600" aria-hidden="true" />}
              label={t("end.streak")}
              value={number(report.best_streak)}
            />
          </>
        )}
        <Fact
          icon={<Clock size={16} weight="fill" className="text-info-500" aria-hidden="true" />}
          label={t("end.time")}
          value={t("end.minutes", { count: wholeMinutes(report.present_ms) })}
        />
      </dl>
      {asked &&
        (report.weak.length > 0 ? (
          <div className="flex flex-col gap-2">
            <h3 className="flex items-center gap-2 text-subtitle font-semibold text-foreground">
              <ArrowsClockwise size={18} className="text-primary-500" aria-hidden="true" />
              {t("end.weak")}
            </h3>
            <ul className="flex flex-wrap gap-2">
              {report.weak.map((topic) => (
                <li key={topic.concept_id} className="rounded-full border border-border bg-card px-3 py-1.5 text-body text-foreground">
                  {topic.title}
                </li>
              ))}
            </ul>
          </div>
        ) : (
          // Someone who came late has no weak topics either, but did not have every topic.
          report.answered >= report.questions && <p className="text-body text-muted-foreground">{t("end.weakNone")}</p>
        ))}
      {report.asked && report.asked.length > 0 && <Asked asked={report.asked} teacherName={teacherName} />}
    </section>
  );
};

const NOT_GIVEN = {
  cancelled: { icon: CalendarX, body: "end.cancelledBody" },
  moved: { icon: CalendarBlank, body: "end.movedBody" },
  notGiven: { icon: Info, body: "end.notGivenBody" },
} as const;

/** The class did not take place: one calm card that says so. Never why: that is for staff. */
const NotGiven: React.FC<{ kind: NonNullable<EndingView["plain"]> }> = ({ kind }) => {
  const { t } = useTranslation("aiClass");
  const { icon: IconCmp, body } = NOT_GIVEN[kind];
  return (
    <section className="flex flex-col items-center gap-4 rounded-2xl border border-border bg-card p-6 text-center">
      <span className="grid size-16 place-items-center rounded-full bg-muted text-foreground">
        <IconCmp size={30} aria-hidden="true" />
      </span>
      <p className="text-subtitle text-foreground">{t(body)}</p>
    </section>
  );
};

/** Their last question did not arrive, and they were not told so in the class. (It did when it is in their report, so that has to be there first: only the word of that was lost.) */
function lastWasLost({ doubts: { outgoing }, report }: ClassState): boolean {
  return outgoing?.status === "not_taken" && !outgoing.seen && !report?.asked?.some(({ text }) => sameWords(text, outgoing.text));
}

/** The class is over: the podium, then this learner's own report. The same page for someone who opens it later. */
export const EndReport: React.FC<{ controller: AiClassController; onExit?(): void; exitLabel?: string; onReplay?: () => void; title?: string }> = ({
  controller, onExit, exitLabel, onReplay, title: said,
}) => {
  const { t } = useTranslation("aiClass");
  const page = useKeepPlace<HTMLElement>();
  const { state, reportStatus, details, door, role, myName } = controller;
  const { ended, report } = state;
  const podium = ended?.podium ?? [];
  const hasResults = podium.length > 0 || (report !== null && report.questions > 0);
  const { title, plain, nobody, early } = endingView(ended?.reason ?? null, door?.state ?? null, ended?.given ?? null, hasResults);
  const staff = role === "staff" || role === "assistant" || state.staff;
  return (
    <div className="h-full overflow-y-auto bg-canvas pt-safe pb-safe">
      <main ref={page} tabIndex={-1} className="mx-auto flex w-full max-w-2xl flex-col gap-8 px-4 py-8 focus:outline-none sm:py-12">
        <header className="flex flex-col items-center gap-1 text-center">
          <h1 className="text-balance text-h2 text-foreground sm:text-h1">
            {said ?? t(title)}
          </h1>
          {details?.title && <p className="text-subtitle text-muted-foreground">{details.title}</p>}
          {early && <p className="text-body text-muted-foreground">{t("end.early")}</p>}
        </header>
        {/* What was said to them in private, until they put it away: the class may have ended before they read it. */}
        {!staff && <PrivateReplies controller={controller} />}
        {/* Not what they wrote: it may have been private, and somebody else may be looking. */}
        {!staff && reportStatus !== "loading" && lastWasLost(state) && (
          <p role="status" className="flex items-start gap-2 rounded-2xl border border-warning-200 bg-warning-50 p-4 text-body text-foreground">
            <Warning size={18} weight="fill" className="mt-0.5 shrink-0 text-warning-600" aria-hidden="true" />
            {t("end.notSent")}
          </p>
        )}
        {podium.length > 0 && <Podium podium={podium} me={report} myName={myName} />}
        {staff && <ClassSummaryCard controller={controller} />}
        {plain ? (
          // Staff have the title, and the reason in their own report.
          !staff && <NotGiven kind={plain} />
        ) : report ? (
          <OwnReport report={report} name={myName} teacherName={details?.teacherName ?? state.info?.teacher_name ?? t("teacher")} />
        ) : nobody || reportStatus === "missing" ? (
          !staff && (
            <p className="rounded-2xl border border-border bg-card p-6 text-center text-subtitle text-foreground">
              {t(nobody ? "end.nobody" : "end.notThere")}
            </p>
          )
        ) : reportStatus === "error" ? (
          <ErrorState title={t("end.error")} onRetry={controller.retry} className="rounded-2xl border border-border bg-card p-6" />
        ) : (
          <div role="status" className="flex flex-col gap-4 rounded-2xl border border-border bg-card p-6">
            <span className="text-body text-muted-foreground">{t("end.loading")}</span>
            <Skeleton className="h-10 w-1/2" />
            <Skeleton className="h-20 w-full rounded-xl" />
          </div>
        )}
        {onReplay && !plain && !nobody && (
          <MyButton type="button" buttonType="secondary" scale="large" onClick={onReplay} className="h-12 w-full gap-2 rounded-xl sm:mx-auto sm:w-auto sm:px-10">
            <PlayCircle size={22} weight="fill" />
            {t("replay.open")}
          </MyButton>
        )}
        {onExit && (
          <MyButton type="button" scale="large" onClick={onExit} className="h-12 w-full rounded-xl sm:mx-auto sm:w-auto sm:px-10">
            {exitLabel ?? t("back")}
          </MyButton>
        )}
      </main>
    </div>
  );
};
