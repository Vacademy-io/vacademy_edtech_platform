import React from "react";
import { useTranslation } from "react-i18next";
import { Check } from "@phosphor-icons/react";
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
      <div className="h-full min-h-36 animate-pulse rounded-play-card border border-play-line bg-white shadow-play-card" />
    );
  }

  return (
    <div className="flex h-full flex-col gap-4 rounded-play-card border border-play-line bg-white p-4 shadow-play-card sm:p-5">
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

      {/* Seven equal cells: round dots up to 36 px that shrink (never squash)
          when the card is narrow. */}
      <ol className="grid grid-cols-7 gap-1.5" aria-label={tE("streakStatus.lastSevenDays")}>
        {streak.days.map((day) => (
          <li
            key={day.key}
            className={cn(
              "relative flex aspect-square w-full max-w-9 items-center justify-center justify-self-center overflow-hidden rounded-full text-3xs font-black leading-none sm:text-caption",
              day.active ? "bg-play-warn text-white" : "bg-play-ink/5 text-play-ink/50",
              // Today is ringed with a gap in the card's own colour, so the
              // ring still reads around a filled (active) dot.
              day.isToday && "ring-2 ring-play-warn ring-offset-2 ring-offset-white"
            )}
          >
            <span aria-hidden>
              {day.active ? <Check weight="bold" className="size-3 sm:size-3.5" /> : day.label}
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
        <p className="mt-auto rounded-play-card-sm bg-play-warn-soft px-3 py-2 text-caption font-bold text-play-warn-soft-ink">
          {prompt}
          {countdown && <span className="font-black"> · {countdown}</span>}
        </p>
      )}
    </div>
  );
};
