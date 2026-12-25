import { CheckCircle, CircleNotch, Lock, Timer, WarningCircle } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import { canAnswer, type OpenQuestion } from "@/lib/ai-class/class-state";
import { canSpeak, type AiClassController } from "@/lib/ai-class/controller";
import { cn } from "@/lib/utils";

import { AnswerField } from "./AnswerField";
import { CountdownRing } from "./CountdownRing";
import { optionLetter } from "./format";
import { useNumbers } from "./use-numbers";
import { useServerClock } from "./use-server-clock";

/** What became of this learner's answer, in one line under the question. */
const AnswerStatus: React.FC<{ question: OpenQuestion; timeIsUp: boolean; staff: boolean }> = ({ question, timeIsUp, staff }) => {
  const { t } = useTranslation("aiClass");
  const { answer, round } = question;
  const choosing = round.options.length > 0;
  if (staff) return <p className="text-body text-muted-foreground">{t("question.staff")}</p>;
  if (answer.status === "locked") {
    return (
      <p className="inline-flex items-center gap-2 rounded-full bg-success-50 px-3 py-1.5 text-body font-semibold text-success-700 motion-safe:animate-in motion-safe:zoom-in-90">
        <Lock size={16} weight="fill" />
        {t("question.locked")}
      </p>
    );
  }
  if (answer.status === "sending") {
    return (
      <p className="inline-flex items-center gap-2 text-body text-muted-foreground">
        <CircleNotch size={16} className="animate-spin" />
        {t("question.sending")}
      </p>
    );
  }
  if (answer.status === "refused") {
    return (
      <p role="alert" className="inline-flex items-center gap-2 text-body font-semibold text-foreground">
        <WarningCircle size={18} weight="fill" className="shrink-0 text-warning-600" />
        {t(answer.refusal === "invalid" && !timeIsUp ? "question.invalid" : "question.late")}
      </p>
    );
  }
  if (timeIsUp) {
    return (
      <p className="inline-flex items-center gap-2 text-body text-muted-foreground">
        <Timer size={16} />
        {t("question.timeUp")}
      </p>
    );
  }
  return choosing ? <p className="text-body text-muted-foreground">{t("question.tapOne")}</p> : null;
};

interface QuestionCardProps {
  controller: AiClassController;
  question: OpenQuestion;
}

/** An open question: it has the stage to itself until the teacher shows the answer. */
export const QuestionCard: React.FC<QuestionCardProps> = ({ controller, question }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const { state, serverNow } = controller;
  const { round, answer } = question;
  const now = useServerClock(serverNow, 200, !question.closed);
  const msLeft = question.closed ? 0 : Math.max(0, round.closes_at_ms - now);
  // `canAnswer` counts from the device's clock; the class clock is that plus the offset.
  const ready = canAnswer(state, now - state.clockOffset);
  const guess = round.number === 0;
  const taken = answer.status === "locked" || answer.status === "sending";

  return (
    <section
      aria-label={round.prompt}
      className="mx-auto flex w-full max-w-3xl flex-col gap-4 motion-safe:animate-in motion-safe:fade-in-0 motion-safe:slide-in-from-bottom-4 motion-safe:duration-300 sm:gap-7"
    >
      <header className="flex items-start justify-between gap-4">
        <div className="flex min-w-0 flex-col items-start gap-2 sm:gap-3">
          <span
            className={cn(
              "rounded-full px-3 py-1 text-caption font-semibold",
              guess || round.kind === "poll" ? "border border-border bg-card text-foreground" : "bg-primary-500 text-primary-foreground",
            )}
          >
            {guess ? t("question.guess") : round.kind === "poll" ? t("question.poll") : t("question.number", { number: number(round.number) })}
          </span>
          <h2 className={cn("text-balance break-words text-h3 font-semibold text-foreground sm:text-h2", !guess && "lg:text-h1")}>{round.prompt}</h2>
        </div>
        <CountdownRing msLeft={msLeft} totalMs={round.seconds * 1000} />
      </header>

      {round.options.length > 0 ? (
        <div className={cn("grid gap-2 sm:gap-3", round.options.length % 2 === 0 && "sm:grid-cols-2")}>
          {round.options.map((option, i) => {
            const mine = taken && answer.choice === i;
            const canTap = ready && !taken;
            return (
              <button
                key={`${i}-${option}`}
                type="button"
                aria-pressed={mine}
                aria-disabled={!canTap}
                onClick={() => {
                  if (canTap) controller.answer({ choice: i });
                }}
                className={cn(
                  "flex min-h-14 w-full items-center gap-3 rounded-2xl border-2 px-3 py-2 sm:min-h-16 sm:gap-4 sm:px-4 sm:py-3 text-start shadow-sm transition duration-fast ease-out-soft",
                  "focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-primary-500 focus-visible:ring-offset-2",
                  mine ? "border-primary-500 bg-primary-100" : "border-border bg-card",
                  canTap ? "hover:border-primary-500 active:scale-95" : "cursor-default",
                  !canTap && !mine && "opacity-60",
                )}
              >
                <span
                  aria-hidden="true"
                  className={cn(
                    "grid size-10 shrink-0 place-items-center rounded-xl text-subtitle font-bold",
                    mine ? "bg-primary-500 text-primary-foreground" : "bg-muted text-foreground",
                  )}
                >
                  {optionLetter(i)}
                </span>
                <span className="min-w-0 flex-1 break-words text-subtitle font-semibold text-foreground sm:text-title sm:font-semibold">{option}</span>
                {mine && (
                  <CheckCircle
                    size={26}
                    weight="fill"
                    className="shrink-0 text-primary-500 motion-safe:animate-in motion-safe:zoom-in-50"
                  />
                )}
              </button>
            );
          })}
        </div>
      ) : taken ? (
        <div className="rounded-2xl border-2 border-primary-500 bg-primary-100 px-4 py-3 motion-safe:animate-in motion-safe:zoom-in-95">
          <p className="text-caption text-muted-foreground">{t("question.yours")}</p>
          <p className="break-words text-title font-semibold text-foreground">{answer.text}</p>
        </div>
      ) : state.staff ? null : (
        <AnswerField
          kind={round.kind === "numeric" ? "numeric" : "open"}
          ready={ready}
          transcribe={controller.transcribe}
          voice={canSpeak(controller)}
          onSend={(text, spoken) => controller.answer({ text, spoken })}
        />
      )}

      <footer className="flex min-h-9 flex-wrap items-center justify-between gap-x-4 gap-y-2">
        <AnswerStatus question={question} timeIsUp={msLeft <= 0} staff={state.staff} />
        {question.answered !== null && question.people !== null && (
          <p className="ms-auto text-body tabular-nums text-muted-foreground">
            {t("question.answered", { answered: number(question.answered), people: number(question.people) })}
          </p>
        )}
      </footer>
    </section>
  );
};
