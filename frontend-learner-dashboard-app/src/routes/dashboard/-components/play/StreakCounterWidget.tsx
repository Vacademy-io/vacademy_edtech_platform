import React from "react";
import { useTranslation } from "react-i18next";
import { Check, Timer } from "@phosphor-icons/react";
import { cn } from "@/lib/utils";
import iconStreak from "@/assets/cleaner-play/icon-streak.webp";
import { streakCountdown, streakPrompt, useStreakState } from "./useDashboardHeroData";

/**
 * Play skin's streak card. Reads the one streak value every surface shares
 * (useStreakState: the server's, falling back to the browser estimate), so it
 * always agrees with the hero chip and the achievements dialog.
 *
 * States (D42): kept (warm card, number), at risk (number plus "Do 1 task to
 * keep your N-day streak", with a countdown in the last four hours) and zero
 * ("Start a streak today"). The dots are the last seven days, today last.
 */
export const StreakCounterWidget: React.FC = () => {
  const { t } = useTranslation("dashboard");
  const { t: tE } = useTranslation("dashboardEngagement");
  const streak = useStreakState();
  const hasStreak = streak.current > 0;
  const prompt = streakPrompt(streak, tE);
  const countdown = streakCountdown(streak, tE);

  if (streak.isLoading) {
    return (
      <div className="min-h-36 animate-pulse rounded-play-card border border-play-line bg-white shadow-play-card" />
    );
  }

  return (
    <div className="flex flex-col gap-4 rounded-play-card border border-play-line bg-white p-4 shadow-play-card sm:p-5">
      <div className="flex items-center gap-3">
        <span className="flex size-11 shrink-0 items-center justify-center rounded-play-card-sm bg-play-warn-soft">
          <img src={iconStreak} alt="" aria-hidden="true" className="size-8 object-contain" />
        </span>
        {hasStreak ? (
          <div className="min-w-0 flex-1">
            <p className="text-h2 font-black leading-none tabular-nums text-play-ink">
              {streak.current}
            </p>
            <p className="mt-1 text-caption font-bold uppercase tracking-wide text-play-ink/60">
              {t("streak.dayStreakLabel")}
            </p>
          </div>
        ) : (
          <p className="min-w-0 flex-1 text-body font-black leading-tight text-play-ink">{prompt}</p>
        )}
        {streak.longest > 0 && (
          <span className="shrink-0 rounded-full bg-play-warn-soft px-2.5 py-1 text-3xs font-black uppercase tracking-wide text-play-warn-soft-ink">
            {t("streak.best", { count: streak.longest })}
          </span>
        )}
      </div>

      {/* The week sits in one warm panel that takes whatever height the row
          gives the card, so the card never ends in an empty gap beside a
          taller neighbour. Seven equal cells: round dots up to 44 px that
          shrink (never squash) when the card is narrow. */}
      <div className="flex flex-1 flex-col justify-between gap-3 rounded-play-card-sm bg-play-warn-soft p-3 sm:p-4">
        <p aria-hidden="true" className="text-3xs font-bold uppercase tracking-wide text-play-ink/60">
          {tE("streakStatus.lastSevenDays")}
        </p>
        <ol className="grid grid-cols-7 gap-1.5" aria-label={tE("streakStatus.lastSevenDays")}>
          {streak.days.map((day) => (
            <li
              key={day.key}
              className={cn(
                "relative flex aspect-square w-full max-w-11 items-center justify-center justify-self-center overflow-hidden rounded-full text-3xs font-black leading-none sm:text-caption",
                day.active ? "bg-play-warn text-white" : "bg-white text-play-ink/60",
                // Today is ringed with a gap in the panel's own colour, so the
                // ring still reads around a filled (active) dot.
                day.isToday && "ring-2 ring-play-warn ring-offset-2 ring-offset-play-warn-soft"
              )}
            >
              <span aria-hidden>
                {day.active ? <Check weight="bold" className="size-3 sm:size-4" /> : day.label}
              </span>
              <span className="sr-only">
                {tE(day.active ? "streakStatus.dayActive" : "streakStatus.dayInactive", {
                  day: day.fullLabel || day.label,
                })}
              </span>
            </li>
          ))}
        </ol>
        {hasStreak && prompt && (
          <p className="flex items-start gap-1.5 text-caption font-bold text-play-warn-soft-ink">
            <Timer weight="fill" aria-hidden="true" className="mt-0.5 size-3.5 shrink-0" />
            <span>
              {prompt}
              {countdown && <span className="font-black"> · {countdown}</span>}
            </span>
          </p>
        )}
      </div>
    </div>
  );
};
