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
}

/** The top five, and always this learner's own place. */
export const Scores: React.FC<ScoresProps> = ({ state, myName, large = false }) => {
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
    <ol className={cn("flex flex-col", large ? "gap-2" : "gap-0.5")}>
      {rows.map((row, i) => (
        <Row key={`${row.rank}-${row.name}-${i}`} row={row} large={large} />
      ))}
      {own && (
        <>
          <li aria-hidden="true" className="mx-2 my-1 border-t border-dashed border-border" />
          <Row row={own} large={large} />
        </>
      )}
    </ol>
  );
};

/** End of a topic: the scores have the stage for a few seconds. */
export const ScoresOnStage: React.FC<ScoresProps> = ({ state, myName }) => {
  const { t } = useTranslation("aiClass");
  const { number } = useNumbers();
  const { you } = state;
  return (
    <section
      aria-label={t("scores.show")}
      className="mx-auto flex w-full max-w-xl flex-col gap-5 motion-safe:animate-in motion-safe:fade-in-0 motion-safe:zoom-in-95 motion-safe:duration-300"
    >
      <header className="flex flex-col items-center gap-1 text-center">
        <h2 className="text-h2 text-foreground sm:text-h1">{t("scores.show")}</h2>
        {you && you.rank !== null && (
          <p className="text-subtitle text-muted-foreground">
            {t("scores.yourRank", { rank: number(you.rank), of: number(you.of) })}
          </p>
        )}
      </header>
      <Scores state={state} myName={myName} large />
    </section>
  );
};
