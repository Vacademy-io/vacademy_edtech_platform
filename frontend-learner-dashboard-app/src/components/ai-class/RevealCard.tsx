import { Check, Fire, Lightbulb, Lightning, X } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import type { ClassReveal } from "@/lib/ai-class/class-state";
import { cn } from "@/lib/utils";

import { optionLetter, percentOf } from "./format";
import { useNumbers } from "./use-numbers";

interface RevealCardProps {
  reveal: ClassReveal;
  /** There is little height (a phone held sideways, in a meeting): the result and the answers are in view together. */
  flat?: boolean;
}

/** This learner's own outcome: the first thing they look for. */
const OwnResult: React.FC<RevealCardProps> = ({ reveal, flat }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const { result } = reveal;
  if (!result) return null;
  const right = result.correct === true;
  const wrong = result.answered && result.correct === false;
  const title = !result.answered ? t("reveal.none") : right ? t("reveal.right") : wrong ? t("reveal.wrong") : t("reveal.noted");
  const streak = result.you?.streak ?? 0;
  const sign = flat ? 16 : 22;
  const large = flat ? "text-body" : "text-subtitle xs:text-h3";
  return (
    <div
      className={cn(
        "flex flex-col rounded-2xl border-2 motion-safe:animate-in motion-safe:fade-in-0 motion-safe:zoom-in-95 motion-safe:duration-300",
        flat ? "gap-1 px-2 py-1" : "gap-3 p-4",
        right ? "border-success-500 bg-success-50" : "border-border bg-card",
      )}
    >
      <div className="flex items-center gap-3">
        <span
          aria-hidden="true"
          className={cn(
            "grid shrink-0 place-items-center rounded-full",
            flat ? "size-7" : "size-10",
            right ? "bg-success-600 text-white" : "bg-muted text-muted-foreground",
          )}
        >
          {right ? <Check size={sign} weight="bold" /> : wrong ? <X size={sign} weight="bold" /> : <Lightning size={sign} weight="fill" />}
        </span>
        {/* Side by side only where they fit as they are: in a narrow panel the words had one on each line, and ran into the points. */}
        <div className="flex min-w-0 flex-1 flex-col items-start xs:flex-row xs:flex-wrap xs:items-center xs:gap-x-3 xs:gap-y-1">
          <p className={cn("max-w-full break-words font-semibold text-foreground xs:flex-auto", large)}>{title}</p>
          {result.gained > 0 && (
            <p className={cn("font-bold tabular-nums text-success-700 motion-safe:animate-in motion-safe:slide-in-from-bottom-4 motion-safe:duration-500", large)}>
              {t("reveal.gained", { points: number(result.gained) })}
            </p>
          )}
          {right && streak > 1 && (
            <p className={cn("inline-flex items-center gap-1 rounded-full bg-warning-100 font-semibold text-foreground", flat ? "px-2 text-caption" : "px-3 py-1 text-body")}>
              <Fire size={flat ? 14 : 18} weight="fill" className="text-warning-600" />
              {t("header.streak", { count: streak })}
            </p>
          )}
        </div>
      </div>
      {result.hint ? (
        <p className={cn("flex items-start gap-2 text-foreground", flat ? "text-body" : "text-subtitle")}>
          <Lightbulb size={sign} weight="fill" className="mt-0.5 shrink-0 text-warning-600" />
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
const OptionResult: React.FC<{ index: number; text: string; count: number; people: number; right: boolean; mine: boolean; flat?: boolean }> = ({
  index, text, count, people, right, mine, flat,
}) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const share = percentOf(count, people);
  const marks = [right && t("reveal.correct"), mine && t("reveal.yours")].filter(Boolean).join(" · ");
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
      <div className={cn("relative flex items-center", flat ? "min-h-8 gap-2 px-2 py-0.5" : "min-h-14 gap-3 px-4 py-2")}>
        <span
          aria-hidden="true"
          className={cn(
            "grid shrink-0 place-items-center rounded-lg font-bold",
            flat ? "size-6 text-caption" : "size-8 text-body",
            right ? "bg-success-600 text-white" : "border border-border bg-card text-foreground",
          )}
        >
          {right ? <Check size={flat ? 14 : 18} weight="bold" /> : optionLetter(index)}
        </span>
        <div className="min-w-0 flex-1">
          <p className={cn("break-words text-foreground", flat ? "text-body" : "text-body xs:text-subtitle", right && "font-semibold")}>
            {text}
            {/* The tick says which is right already: in few words what is not seen, in full for whoever has it read aloud. */}
            {flat && marks && (
              <span className={mine && !right ? "ms-2 inline-block text-caption text-muted-foreground" : "sr-only"}>{marks}</span>
            )}
          </p>
          {!flat && marks && <p className="text-caption text-muted-foreground">{marks}</p>}
        </div>
        <p className={cn("shrink-0 font-bold tabular-nums text-foreground", flat ? "text-body" : "text-title")}>
          <span aria-hidden="true">{number(count)}</span>
          <span className="sr-only">{t("reveal.chose", { count })}</span>
        </p>
      </div>
    </li>
  );
};

/** The answer to the last question: this learner's result, then the room's. */
export const RevealCard: React.FC<RevealCardProps> = ({ reveal, flat }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const { body, round, answer } = reveal;
  const marked = body.percent_correct !== null;
  const written = flat ? "px-3 py-1" : "p-4";
  return (
    <section
      aria-label={t(body.kind === "poll" ? "reveal.pollTitle" : "reveal.title")}
      className={cn("mx-auto flex w-full max-w-3xl flex-col motion-safe:animate-in motion-safe:fade-in-0", flat ? "gap-1.5" : "gap-4 sm:gap-5")}
    >
      <div className="flex flex-col gap-1">
        {!flat && (
          <p className="text-body font-semibold text-muted-foreground">
            {t(body.kind === "poll" ? "reveal.pollTitle" : "reveal.title")}
          </p>
        )}
        {round && (
          <h2
            className={cn(
              "break-words font-semibold text-foreground",
              flat ? "line-clamp-1 text-body" : "line-clamp-3 text-balance text-subtitle sm:line-clamp-none sm:text-h2",
            )}
          >
            {round.prompt}
          </h2>
        )}
      </div>

      <OwnResult reveal={reveal} flat={flat} />

      {body.counts.length > 0 ? (
        <ul className={cn(flat ? "grid grid-cols-2 gap-1.5" : "flex flex-col gap-2")}>
          {body.counts.map((count, i) => (
            <OptionResult
              key={i}
              index={i}
              text={round?.options[i] ?? (i === body.correct_index && body.correct_text ? body.correct_text : t("reveal.option", { letter: optionLetter(i) }))}
              count={count}
              people={body.answered}
              right={i === body.correct_index}
              mine={answer?.status === "locked" && answer.choice === i}
              flat={flat}
            />
          ))}
        </ul>
      ) : (
        <div className={cn("grid", flat ? "grid-cols-2 gap-1.5" : "gap-3 sm:grid-cols-2")}>
          {body.correct_text && (
            <div className={cn("rounded-2xl border-2 border-success-500 bg-card", written)}>
              <p className="text-caption text-muted-foreground">{t(body.kind === "open" ? "reveal.goodAnswer" : "reveal.correct")}</p>
              <p className={cn("break-words font-semibold text-foreground", flat || body.kind === "open" ? "text-subtitle" : "text-h2")}>
                {body.correct_text}
              </p>
            </div>
          )}
          {answer?.text && (
            <div className={cn("rounded-2xl border-2 border-border bg-card", written)}>
              <p className="text-caption text-muted-foreground">{t("reveal.yours")}</p>
              <p className={cn("break-words font-semibold text-foreground", flat || body.kind === "open" ? "text-subtitle" : "text-h2")}>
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
