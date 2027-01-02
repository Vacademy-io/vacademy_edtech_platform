import React from "react";
import { Lightning } from "@phosphor-icons/react";
import { useTranslation } from "react-i18next";
import { usePlayGamificationStore } from "@/stores/play-gamification-store";
import iconPoints from "@/assets/cleaner-play/icon-points.webp";
import { getTerminology } from "@/components/common/layout-container/sidebar/utils";
import { ContentTerms, SystemTerms } from "@/types/naming-settings";
import { cn } from "@/lib/utils";
import { VIVID_CARD } from "@/components/design-system/play/tones";

/** The picture square: tinted in the shared look, white on a lip in Play proper. */
const ICON_SQUARE =
  "flex size-11 shrink-0 items-center justify-center rounded-play-card-sm bg-play-gold-soft vivid:bg-white vivid:shadow-play-lip-tone-sm";

export const XpDisplayWidget: React.FC = () => {
  const { t } = useTranslation("dashboard");
  const data = usePlayGamificationStore((s) => s.data);
  const isLoading = usePlayGamificationStore((s) => s.isLoading);
  const totalXp = data?.totalXp ?? 0;
  const level = data?.level ?? 1;
  const xpToNext = data?.xpToNextLevel ?? 500;
  const todayXp = data?.todayXp ?? 0;
  const breakdown = data?.xpBreakdown ?? [];

  const xpPerLevel = 500;
  const xpInLevel = xpPerLevel - xpToNext;
  // Clamp like DashboardGamificationPanel: xpToNext > 500 would otherwise
  // yield a negative width, which the browser drops → full-width gold bar.
  const progress = Math.min(100, Math.max(0, Math.round((xpInLevel / xpPerLevel) * 100)));
  const hasXp = totalXp > 0;

  if (isLoading) {
    return (
      <div
        data-tone="sun"
        className={cn(
          "min-h-36 animate-pulse rounded-play-card border border-play-line bg-white shadow-play-card",
          VIVID_CARD
        )}
      />
    );
  }

  return (
    <div
      data-tone="sun"
      className={cn(
        "flex flex-col gap-4 rounded-play-card border border-play-line bg-white p-4 shadow-play-card sm:p-5",
        VIVID_CARD
      )}
    >
      {hasXp ? (
        <>
          <div className="flex items-center gap-3">
            <span className={ICON_SQUARE}>
              <img src={iconPoints} alt="" aria-hidden="true" className="size-8 object-contain" />
            </span>
            <div>
              <div className="flex items-baseline gap-1.5">
                <p className="text-h2 font-black leading-none tabular-nums text-play-ink">{totalXp.toLocaleString()}</p>
                <span className="text-caption font-black text-play-ink/60 vivid:text-play-tone-ink">{t("xp.xpUnit")}</span>
              </div>
              <p className="mt-1 text-caption font-bold uppercase tracking-wide text-play-ink/60 vivid:text-play-tone-ink">
                {t("xp.levelLong", { level })}
              </p>
            </div>
          </div>

          {breakdown.length > 0 && (
            <div className="space-y-1 rounded-play-card-sm bg-play-gold-soft p-3 vivid:bg-white vivid:shadow-play-lip-tone-sm">
              <p className="text-3xs font-bold uppercase tracking-wide text-play-ink/60 vivid:text-play-tone-ink">
                {t("xp.howYouEarnPoints")}
              </p>
              {breakdown.map((b) => (
                <div key={b.key} className="flex items-center justify-between text-caption">
                  <span className="text-play-ink/60 vivid:text-play-ink/70">{b.label}</span>
                  <span className="font-bold text-play-ink">{b.points}</span>
                </div>
              ))}
            </div>
          )}

          <div>
            <div className="mb-1 flex justify-between text-3xs font-bold uppercase tracking-wide text-play-ink/60 vivid:text-play-tone-ink">
              <span>{t("xp.levelShort", { level })}</span>
              <span>{t("xp.levelShort", { level: level + 1 })}</span>
            </div>
            <div className="h-3 overflow-hidden rounded-full bg-play-line vivid:bg-white vivid:ring-1 vivid:ring-play-tone-line">
              <div className="h-full rounded-full bg-play-gold transition-all duration-700" style={{ width: `${progress}%` }} /* design-lint-ignore: dynamic progress percentage */ />
            </div>
            <p className="mt-1 text-end text-3xs font-bold uppercase text-play-ink/60 vivid:text-play-tone-ink">
              {t("xp.xpToGo", { amount: xpToNext })}
            </p>
          </div>

          {todayXp > 0 && (
            <div className="inline-flex w-fit items-center gap-1 rounded-full bg-play-gold-soft px-2.5 py-1 vivid:bg-white">
              <Lightning weight="fill" size={14} className="text-play-gold-soft-ink" />
              <span className="text-3xs font-black text-play-ink">
                {t("xp.xpToday", { amount: todayXp })}
              </span>
            </div>
          )}
        </>
      ) : (
        <div className="flex items-center gap-3">
          <span className={ICON_SQUARE}>
            <img src={iconPoints} alt="" aria-hidden="true" className="size-8 object-contain" />
          </span>
          <p className="text-body font-black leading-tight text-play-ink">
            {t("xp.emptyPrompt", {
              slide: getTerminology(ContentTerms.Slides, SystemTerms.Slides).toLocaleLowerCase(),
            })}
          </p>
        </div>
      )}
    </div>
  );
};
