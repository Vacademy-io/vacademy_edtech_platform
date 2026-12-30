import { Crown, Fire, Ranking } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";

import type { ClassState } from "@/lib/ai-class/class-state";
import { cn } from "@/lib/utils";

import { scoreRows, type ScoreRow } from "./moment";
import { useNumbers } from "./use-numbers";

const Row: React.FC<{ row: ScoreRow; large: boolean }> = ({ row, large }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const first = row.rank === 1;
  return (
    <li
      className={cn(
        "flex items-center gap-3 rounded-xl",
        large ? "min-h-14 border-2 bg-card px-4 py-2" : "min-h-8 px-2 py-0.5",
        row.me ? "border-primary-500 bg-primary-100" : large ? "border-border" : "",
      )}
    >
      <span
        aria-label={t("scores.rank", { rank: number(row.rank) })}
        className={cn(
          "grid shrink-0 place-items-center rounded-full font-bold tabular-nums",
          large ? "size-9 text-subtitle" : "size-6 text-caption",
          first ? "bg-warning-100 text-foreground" : "bg-muted text-foreground",
        )}
      >
        {first ? <Crown size={large ? 20 : 14} weight="fill" className="text-warning-600" aria-hidden="true" /> : number(row.rank)}
      </span>
      <span className={cn("min-w-0 flex-1 truncate text-foreground", large ? "text-title" : "text-body", row.me && "font-semibold")}>
        {row.name || t("scores.you")}
        {row.me && row.name && <span className="ms-2 text-caption font-normal text-muted-foreground">{t("scores.you")}</span>}
      </span>
      {row.streak > 1 && (
        <span className="inline-flex shrink-0 items-center gap-0.5 text-caption font-semibold text-foreground" title={t("header.streak", { count: row.streak })}>
          <Fire size={large ? 18 : 14} weight="fill" className="text-warning-600" aria-hidden="true" />
          <span aria-hidden="true">{number(row.streak)}</span>
          <span className="sr-only">{t("header.streak", { count: row.streak })}</span>
        </span>
      )}
      <span className={cn("shrink-0 font-semibold tabular-nums text-foreground", large ? "text-title" : "text-body")}>
        {number(row.points)}
      </span>
    </li>
  );
};

interface ScoresProps {
  state: Pick<ClassState, "leaderboard" | "you">;
  myName: string | null;
  /** The moment to show it large, on the stage. */
  large?: boolean;
  /** There is little height (a phone held sideways, in a meeting): two columns, small. */
  flat?: boolean;
}

/** The top five, and always this learner's own place. */
export const Scores: React.FC<ScoresProps> = ({ state, myName, large = false, flat = false }) => {
  const { t } = useTranslation("aiClass");
  const { rows, own } = scoreRows(state.leaderboard.top, state.you, myName);
  if (rows.length === 0) {
    return (
      <div className="flex items-center gap-3 px-2 py-1">
        <Ranking size={28} weight="duotone" className="shrink-0 text-muted-foreground" />
        <div>
          <p className="text-body font-semibold text-foreground">{t("scores.empty")}</p>
          <p className="text-caption text-muted-foreground">{t("scores.emptyBody")}</p>
        </div>
      </div>
    );
  }
  return (
    <ol className={cn(flat ? "grid auto-cols-fr grid-flow-col grid-rows-3 gap-x-6 gap-y-1" : "flex flex-col", !flat && (large ? "gap-2" : "gap-0.5"))}>
      {rows.map((row, i) => (
        <Row key={`${row.rank}-${row.name}-${i}`} row={row} large={large} />
      ))}
      {own && (
        <>
          {!flat && <li aria-hidden="true" className="mx-2 my-1 border-t border-dashed border-border" />}
          <Row row={own} large={large} />
        </>
      )}
    </ol>
  );
};

/** End of a topic: the scores have the stage for a few seconds. */
export const ScoresOnStage: React.FC<ScoresProps> = ({ state, myName, flat }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const { you } = state;
  return (
    <section
      aria-label={t("scores.show")}
      className={cn(
        "mx-auto flex w-full flex-col motion-safe:animate-in motion-safe:fade-in-0 motion-safe:zoom-in-95 motion-safe:duration-300",
        flat ? "max-w-3xl gap-2" : "max-w-xl gap-5",
      )}
    >
      <header className={cn("flex", flat ? "flex-wrap items-baseline justify-between gap-x-4 px-2" : "flex-col items-center gap-1 text-center")}>
        <h2 className={cn("text-foreground", flat ? "text-subtitle font-semibold" : "text-h2 sm:text-h1")}>{t("scores.show")}</h2>
        {you && you.rank !== null && (
          <p className={cn("text-muted-foreground", flat ? "text-body" : "text-subtitle")}>
            {t("scores.yourRank", { rank: number(you.rank), of: number(you.of) })}
          </p>
        )}
      </header>
      <Scores state={state} myName={myName} large={!flat} flat={flat} />
    </section>
  );
};
