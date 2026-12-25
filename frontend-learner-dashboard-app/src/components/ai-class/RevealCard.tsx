import { Check, Fire, Lightbulb, Lightning, X } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import type { ClassReveal } from "@/lib/ai-class/class-state";
import { cn } from "@/lib/utils";

import { optionLetter, percentOf } from "./format";
import { useNumbers } from "./use-numbers";

/** This learner's own outcome: the first thing they look for. */
const OwnResult: React.FC<{ reveal: ClassReveal }> = ({ reveal }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const { result } = reveal;
  if (!result) return null;
  const right = result.correct === true;
  const wrong = result.answered && result.correct === false;
  const title = !result.answered ? t("reveal.none") : right ? t("reveal.right") : wrong ? t("reveal.wrong") : t("reveal.noted");
  const streak = result.you?.streak ?? 0;
  return (
    <div
      className={cn(
        "flex flex-col gap-3 rounded-2xl border-2 p-4 motion-safe:animate-in motion-safe:fade-in-0 motion-safe:zoom-in-95 motion-safe:duration-300",
        right ? "border-success-500 bg-success-50" : "border-border bg-card",
      )}
    >
      <div className="flex flex-wrap items-center gap-x-3 gap-y-2">
        <span
          aria-hidden="true"
          className={cn(
            "grid size-10 shrink-0 place-items-center rounded-full",
            right ? "bg-success-600 text-white" : "bg-muted text-muted-foreground",
          )}
        >
          {right ? <Check size={22} weight="bold" /> : wrong ? <X size={22} weight="bold" /> : <Lightning size={22} weight="fill" />}
        </span>
        <p className="min-w-0 flex-1 text-h3 font-semibold text-foreground">{title}</p>
        {result.gained > 0 && (
          <p className="text-h3 font-bold tabular-nums text-success-700 motion-safe:animate-in motion-safe:slide-in-from-bottom-4 motion-safe:duration-500">
            {t("reveal.gained", { points: number(result.gained) })}
          </p>
        )}
        {right && streak > 1 && (
          <p className="inline-flex items-center gap-1 rounded-full bg-warning-100 px-3 py-1 text-body font-semibold text-foreground">
            <Fire size={18} weight="fill" className="text-warning-600" />
            {t("header.streak", { count: streak })}
          </p>
        )}
      </div>
      {result.hint ? (
        <p className="flex items-start gap-2 text-subtitle text-foreground">
          <Lightbulb size={22} weight="fill" className="mt-0.5 shrink-0 text-warning-600" />
          <span>
            <span className="font-semibold">{t("reveal.hint")}: </span>
            {result.hint}
          </span>
        </p>
      ) : (
        wrong && <p className="text-body text-muted-foreground">{t("reveal.streakLost")}</p>
      )}
    </div>
  );
};

/** One option with how many chose it. The bar fills once, when it appears. */
const OptionResult: React.FC<{ index: number; text: string; count: number; people: number; right: boolean; mine: boolean }> = ({
  index, text, count, people, right, mine,
}) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const share = percentOf(count, people);
  return (
    <li
      className={cn(
        "relative overflow-hidden rounded-2xl border-2 bg-card",
        right ? "border-success-500" : mine ? "border-neutral-400" : "border-border",
      )}
    >
      <span
        aria-hidden="true"
        className={cn(
          "absolute inset-y-0 start-0 origin-left motion-safe:animate-in motion-safe:slide-in-from-left motion-safe:duration-700",
          right ? "bg-success-100" : "bg-muted",
        )}
        // Dynamic: the share of the class that chose this option.
        style={{ width: `${share}%` }}
      />
      <div className="relative flex min-h-14 items-center gap-3 px-4 py-2">
        <span
          aria-hidden="true"
          className={cn(
            "grid size-8 shrink-0 place-items-center rounded-lg text-body font-bold",
            right ? "bg-success-600 text-white" : "border border-border bg-card text-foreground",
          )}
        >
          {right ? <Check size={18} weight="bold" /> : optionLetter(index)}
        </span>
        <div className="min-w-0 flex-1">
          <p className={cn("break-words text-subtitle text-foreground", right && "font-semibold")}>{text}</p>
          {(right || mine) && (
            <p className="text-caption text-muted-foreground">
              {[right && t("reveal.correct"), mine && t("reveal.yours")].filter(Boolean).join(" · ")}
            </p>
          )}
        </div>
        <p className="shrink-0 text-title font-bold tabular-nums text-foreground">
          <span aria-hidden="true">{number(count)}</span>
          <span className="sr-only">{t("reveal.chose", { count })}</span>
        </p>
      </div>
    </li>
  );
};

/** The answer to the last question: this learner's result, then the room's. */
export const RevealCard: React.FC<{ reveal: ClassReveal }> = ({ reveal }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const { body, round, answer } = reveal;
  const marked = body.percent_correct !== null;
  return (
    <section
      aria-label={t(body.kind === "poll" ? "reveal.pollTitle" : "reveal.title")}
      className="mx-auto flex w-full max-w-3xl flex-col gap-4 motion-safe:animate-in motion-safe:fade-in-0 sm:gap-5"
    >
      <div className="flex flex-col gap-1">
        <p className="text-body font-semibold text-muted-foreground">
          {t(body.kind === "poll" ? "reveal.pollTitle" : "reveal.title")}
        </p>
        {round && <h2 className="line-clamp-2 text-balance break-words text-subtitle font-semibold text-foreground sm:line-clamp-none sm:text-h2">{round.prompt}</h2>}
      </div>

      <OwnResult reveal={reveal} />

      {body.counts.length > 0 ? (
        <ul className="flex flex-col gap-2">
          {body.counts.map((count, i) => (
            <OptionResult
              key={i}
              index={i}
              text={round?.options[i] ?? (i === body.correct_index && body.correct_text ? body.correct_text : t("reveal.option", { letter: optionLetter(i) }))}
              count={count}
              people={body.answered}
              right={i === body.correct_index}
              mine={answer?.status === "locked" && answer.choice === i}
            />
          ))}
        </ul>
      ) : (
        <div className="grid gap-3 sm:grid-cols-2">
          {body.correct_text && (
            <div className="rounded-2xl border-2 border-success-500 bg-card p-4">
              <p className="text-caption text-muted-foreground">{t(body.kind === "open" ? "reveal.goodAnswer" : "reveal.correct")}</p>
              <p className={cn("break-words font-semibold text-foreground", body.kind === "open" ? "text-subtitle" : "text-h2")}>
                {body.correct_text}
              </p>
            </div>
          )}
          {answer?.text && (
            <div className="rounded-2xl border-2 border-border bg-card p-4">
              <p className="text-caption text-muted-foreground">{t("reveal.yours")}</p>
              <p className={cn("break-words font-semibold text-foreground", body.kind === "open" ? "text-subtitle" : "text-h2")}>
                {answer.text}
              </p>
            </div>
          )}
        </div>
      )}

      {(marked || body.fastest) && (
        <p className="flex flex-wrap items-center gap-x-4 gap-y-1 text-body text-muted-foreground">
          {marked && <span>{t("reveal.room", { percent: number(Math.round(body.percent_correct ?? 0)) })}</span>}
          {body.fastest && (
            <span className="inline-flex items-center gap-1">
              <Lightning size={16} weight="fill" className="text-warning-600" />
              {t("reveal.fastest", { name: body.fastest.name })}
            </span>
          )}
        </p>
      )}
    </section>
  );
};
