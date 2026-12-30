import { useTranslation } from "react-i18next";

import type { AiClassController } from "@/lib/ai-class/controller";
import { cn } from "@/lib/utils";

import { countdown } from "./format";
import { SoundTest } from "./SoundTest";
import { useServerClock } from "./use-server-clock";

/**
 * Before the class, for learners in a meeting: what it is about and how long
 * still, on the sheet that is written on later, like any teacher's first slide.
 */
export const TitleSlide: React.FC<{ controller: AiClassController; flat?: boolean }> = ({ controller, flat }) => {
  const { t } = useTranslation("aiClass");
  const { stage, state, details, door, serverNow } = controller;
  const now = useServerClock(serverNow);
  const inside = stage === "in";
  const startsAtMs = inside ? state.startsAtMs : (door?.startsAtMs ?? null);
  const msLeft = startsAtMs === null ? 0 : startsAtMs - now;
  return (
    <section className={cn("m-auto flex w-full max-w-3xl items-center justify-center text-center", flat ? "gap-8" : "flex-col gap-6")}>
      <div className={cn("flex min-w-0 flex-col gap-2", flat && "flex-1 text-start")}>
        <h2 className={cn("text-balance break-words font-semibold text-foreground", flat ? "text-h3" : "text-h2 sm:text-h1")}>
          {details?.title ?? state.info?.title}
        </h2>
        {details?.recorded && <p className="text-caption text-muted-foreground">{t("replay.notice")}</p>}
      </div>
      <div className={cn("flex flex-col items-center", flat ? "shrink-0 gap-2" : "gap-6")}>
        {inside && state.waiting ? (
          // The bell has rung: it begins when a teacher says so, not by the clock.
          <p role="status" className={cn("text-balance text-muted-foreground", flat ? "max-w-36 text-body" : "max-w-xs text-subtitle")}>
            {t("lobby.waitingTeacher")}
          </p>
        ) : (
          (inside || startsAtMs !== null) && (
            <div role="timer" className="flex flex-col">
              <p className="text-subtitle text-muted-foreground">{t(msLeft > 0 ? "lobby.startsIn" : "lobby.soon")}</p>
              <p className={cn("font-bold tabular-nums text-foreground", flat ? "text-h1" : "text-display")}>{countdown(msLeft)}</p>
            </div>
          )
        )}
        {inside && <SoundTest controller={controller} />}
      </div>
    </section>
  );
};
