import { useEffect, useMemo, useRef } from "react";
import { useHideSlideTypeLabels } from "@/hooks/use-hide-slide-type-labels";
import { useTranslation } from "react-i18next";
import { useQuery } from "@tanstack/react-query";
import {
  ArrowsClockwise,
  CheckCircle,
  Circle,
  Clock,
  Eye,
  Info,
  ListChecks,
  Play,
  SealCheck,
  Strategy,
  WarningCircle,
} from "@phosphor-icons/react";
import { MyButton } from "@/components/design-system/button";
import { LoadErrorState } from "@/components/design-system/states";
import { Badge } from "@/components/ui/badge";
import { Skeleton } from "@/components/ui/skeleton";
import type { Slide } from "@/hooks/study-library/use-slides";
import { useDiscussionContext } from "../discussion/use-discussion";
import { fetchSimStatus, simStatusKey } from "./activity-api";
import { parseSimulationManifest, simulationSignOff } from "./simulation-manifest";
import type { SimStatus, SimStatusAttempt, SimStatusPart } from "./simulation-player-state";
import { useSimulationPlayerStore } from "./simulation-player-store";

/** How many of the learner's own attempts the card lists. */
const ATTEMPTS_SHOWN = 5;

function Stat({ icon: Icon, label, value }: { icon: typeof Clock; label: string; value: string }) {
  return (
    <li className="rounded-xl border border-border bg-background p-3">
      <span className="flex items-center gap-1.5 text-caption text-muted-foreground">
        <Icon className="size-4 shrink-0" aria-hidden />
        {label}
      </span>
      <span className="mt-1 block text-subtitle font-semibold text-foreground">{value}</span>
    </li>
  );
}

function when(iso: string | null, locale: string): string {
  if (!iso) return "";
  const date = new Date(iso);
  if (Number.isNaN(date.getTime())) return "";
  try {
    return date.toLocaleString(locale, { dateStyle: "medium", timeStyle: "short" });
  } catch {
    return date.toLocaleString();
  }
}

/**
 * A simulation: what it is, how it is used (practice or assessment), who reviewed it, the
 * learner's own attempts, and Start. The simulation itself opens full screen in the player.
 *
 * The words come from the published manifest. The mode, the limit, the attempts left and
 * which page to open come from the server each time, because they change with every attempt.
 */
export function SimulationSlide({ slide }: { slide: Slide }) {
  const { t, i18n } = useTranslation("studyContent");
  const hideTypeLabel = useHideSlideTypeLabels();
  const { ids, ready } = useDiscussionContext(slide.id);
  const manifest = useMemo(
    () => parseSimulationManifest(slide.document_slide?.published_data),
    [slide.document_slide?.published_data]
  );
  const status = useQuery({
    queryKey: simStatusKey(ids),
    queryFn: () => fetchSimStatus(ids),
    enabled: ready,
    staleTime: 0,
    retry: 1,
  });
  const openPlayer = useSimulationPlayerStore((s) => s.open);
  const lastClose = useSimulationPlayerStore((s) => s.lastClose);
  const clearLastClose = useSimulationPlayerStore((s) => s.clearLastClose);
  const playing = useSimulationPlayerStore((s) => s.session?.slideId === slide.id);

  // A note about why the player closed belongs to that visit of this slide only.
  useEffect(() => () => clearLastClose(), [clearLastClose, slide.id]);

  // The player takes the keyboard while it is open. When it closes, the keyboard comes back
  // to the card it was opened from: to Start, or to the card itself when no attempt is left.
  const cardRef = useRef<HTMLDivElement | null>(null);
  const wasPlaying = useRef(false);
  useEffect(() => {
    if (wasPlaying.current && !playing) {
      const card = cardRef.current;
      (card?.querySelector<HTMLElement>("button:not([disabled])") ?? card)?.focus();
    }
    wasPlaying.current = playing;
  }, [playing]);

  if (status.isError) {
    return (
      <div className="mx-auto w-full max-w-xl p-4 sm:p-6">
        <LoadErrorState title={t("simulation.loadFailed")} onRetry={status.refetch} compact />
      </div>
    );
  }

  const data: SimStatus | undefined = status.data;
  if (!data) {
    return (
      <div className="mx-auto w-full max-w-5xl p-4 sm:p-6" aria-busy="true">
        <div className="flex flex-col gap-4 rounded-2xl border border-border bg-card p-card-lg">
          <div className="space-y-2">
            <Skeleton className="h-3 w-24" />
            <Skeleton className="h-6 w-3/4" />
            <Skeleton className="h-4 w-full" />
          </div>
          <div className="flex gap-4">
            <Skeleton className="h-4 w-28" />
            <Skeleton className="h-4 w-32" />
          </div>
          <Skeleton className="h-9 w-36" />
        </div>
      </div>
    );
  }

  const fileId = data.packageFileId;
  if (!fileId) {
    return (
      <div className="flex h-full w-full items-center justify-center p-6">
        <p className="text-body text-muted-foreground">{t("simulation.notReady")}</p>
      </div>
    );
  }

  const name = manifest?.name || slide.title || t("slideType.simulation");
  const summary = manifest?.summary ?? "";
  const minutes = manifest?.minutes ?? null;
  const assessment = data.mode === "ASSESSMENT";
  const limited = assessment && !data.preview && data.maxAttempts > 0;
  const signOff = simulationSignOff(manifest, fileId);
  const attempts = data.attempts.slice(0, ATTEMPTS_SHOWN);
  const closedWhy = lastClose && lastClose.slideId === slide.id && lastClose.reason !== "EXIT" ? lastClose.reason : null;
  const usedAll = !data.canStart;

  const start = () =>
    openPlayer({
      slideId: slide.id,
      name,
      fileId,
      ids: {
        slideId: slide.id,
        packageSessionId: ids.packageSessionId,
        chapterId: ids.chapterId,
        moduleId: ids.moduleId,
        subjectId: ids.subjectId,
      },
    });

  const attemptsValue = !limited
    ? t("simulation.stat.unlimited")
    : data.parts.length > 0
      ? t("simulation.stat.perPart", { max: data.maxAttempts })
      : t("simulation.stat.left", { left: Math.max(0, data.left ?? 0), max: data.maxAttempts });

  const partState = (part: SimStatusPart): string => {
    if (limited && part.left !== null) {
      return part.left > 0 ? t("simulation.parts.left", { count: part.left }) : t("simulation.parts.noneLeft");
    }
    return part.finished ? t("simulation.parts.done") : t("simulation.parts.notDone");
  };

  const attemptLine = (attempt: SimStatusAttempt): string =>
    [
      attempt.finished ? attempt.outcomeLabel || t("simulation.attempts.finished") : t("simulation.attempts.unfinished"),
      t("simulation.attempts.steps", { count: attempt.steps }),
      when(attempt.finishedAt ?? attempt.startedAt, i18n.language),
    ]
      .filter(Boolean)
      .join(" · ");

  return (
    <div ref={cardRef} tabIndex={-1} className="mx-auto w-full max-w-5xl p-4 outline-none sm:p-6">
      <div className="grid overflow-hidden rounded-2xl border border-border bg-card lg:grid-cols-5">
        {/* What it is and how to begin */}
        <div className="flex flex-col gap-6 p-card-lg lg:col-span-3 lg:p-8">
          <div className="space-y-3">
            <div className="flex flex-wrap items-center gap-2">
              {!hideTypeLabel && (
                <Badge variant="outline" className="border-primary-200 bg-primary-50 text-primary-500">
                  <Strategy className="size-3.5" weight="fill" aria-hidden />
                  {t("simulation.label")}
                </Badge>
              )}
              <Badge variant="outline" className="border-border bg-background text-muted-foreground">
                {t(assessment ? "simulation.mode.assessment" : "simulation.mode.practice")}
              </Badge>
            </div>
            <h2 dir="auto" className="break-words text-h2 font-semibold text-foreground sm:text-h1">
              {name}
            </h2>
            {summary && (
              <p dir="auto" className="break-words text-subtitle text-muted-foreground">
                {summary}
              </p>
            )}
          </div>

          <ul className="grid grid-cols-2 gap-3 sm:grid-cols-3">
            {minutes !== null && (
              <Stat icon={Clock} label={t("simulation.stat.time")} value={t("simulation.stat.minutes", { count: minutes })} />
            )}
            <Stat icon={ArrowsClockwise} label={t("simulation.stat.attempts")} value={attemptsValue} />
            {!data.preview && (
              <Stat
                icon={ListChecks}
                label={t("simulation.stat.progress")}
                value={t("simulation.stat.partsDone", { done: data.finishedParts, total: data.totalParts })}
              />
            )}
          </ul>

          {data.parts.length > 0 && (
            <div>
              <p className="text-caption font-semibold uppercase tracking-wide text-muted-foreground">
                {t("simulation.parts.heading")}
              </p>
              <ul className="mt-3 space-y-2">
                {data.parts.map((part) => (
                  <li key={part.id} className="flex items-start gap-3 text-body text-foreground">
                    {part.finished ? (
                      <CheckCircle className="mt-0.5 size-5 shrink-0 text-success-600" weight="fill" aria-hidden />
                    ) : (
                      <Circle className="mt-0.5 size-5 shrink-0 text-muted-foreground" aria-hidden />
                    )}
                    <span className="min-w-0 flex-1">
                      <span dir="auto" className="block break-words">
                        {part.label}
                      </span>
                      <span className="block text-caption text-muted-foreground">
                        {limited && part.finished ? `${t("simulation.parts.done")} · ${partState(part)}` : partState(part)}
                      </span>
                    </span>
                  </li>
                ))}
              </ul>
            </div>
          )}

          <div className="mt-auto flex flex-col gap-3">
            {data.preview ? (
              <p className="flex items-start gap-2 rounded-lg bg-muted p-3 text-body text-muted-foreground" role="note">
                <Eye className="mt-0.5 size-4 shrink-0" aria-hidden />
                {t("simulation.previewNote")}
              </p>
            ) : assessment ? (
              <p className="flex items-start gap-2 rounded-lg bg-muted p-3 text-body text-muted-foreground" role="note">
                <Info className="mt-0.5 size-4 shrink-0" aria-hidden />
                {t(limited ? "simulation.assessmentNotice" : "simulation.assessmentNoticeNoLimit")}
              </p>
            ) : (
              <p className="text-body text-muted-foreground">{t("simulation.practiceNote")}</p>
            )}

            {closedWhy && (
              <p
                className="flex items-start gap-2 rounded-lg border border-danger-200 bg-danger-50 p-3 text-body text-danger-700"
                role="alert"
              >
                <WarningCircle className="mt-0.5 size-4 shrink-0" aria-hidden />
                {t(
                  closedWhy === "ATTEMPTS_USED"
                    ? "simulation.closed.attemptsUsed"
                    : closedWhy === "UNKNOWN_PART"
                      ? "simulation.closed.unknownPart"
                      : "simulation.closed.notStarted"
                )}
              </p>
            )}

            {usedAll ? (
              <p className="text-body font-semibold text-foreground" role="status">
                {t("simulation.usedAll")}
              </p>
            ) : (
              <div className="flex flex-wrap items-center gap-3">
                <MyButton type="button" buttonType="primary" scale="large" disable={playing} onClick={start}>
                  <span className="inline-flex items-center gap-2">
                    <Play className="size-5" weight="fill" aria-hidden />
                    {t(data.attempts.length > 0 ? "simulation.startAgain" : "simulation.start")}
                  </span>
                </MyButton>
              </div>
            )}
          </div>
        </div>

        {/* Who reviewed it, and how the learner has done so far */}
        <div className="flex flex-col gap-5 border-t border-border bg-primary-50 p-card-lg lg:col-span-2 lg:border-s lg:border-t-0 lg:p-8">
          <div className="flex items-start gap-3">
            <SealCheck
              className={signOff.kind === "none" ? "mt-0.5 size-6 shrink-0 text-muted-foreground" : "mt-0.5 size-6 shrink-0 text-success-600"}
              weight={signOff.kind === "none" ? "regular" : "fill"}
              aria-hidden
            />
            <div className="min-w-0">
              <p dir="auto" className="break-words text-body font-semibold text-foreground">
                {signOff.kind === "named"
                  ? t("simulation.review.named", { name: signOff.name })
                  : signOff.kind === "anonymous"
                    ? t("simulation.review.anonymous")
                    : t("simulation.review.none")}
              </p>
              {signOff.kind === "named" && signOff.role && (
                <p dir="auto" className="break-words text-caption text-muted-foreground">
                  {signOff.role}
                </p>
              )}
            </div>
          </div>

          <div className="mt-auto rounded-xl bg-card p-4">
            <p className="text-caption font-semibold uppercase tracking-wide text-muted-foreground">
              {t("simulation.attempts.heading")}
            </p>
            {attempts.length === 0 ? (
              <p className="mt-2 text-body text-muted-foreground">{t("simulation.attempts.none")}</p>
            ) : (
              <ul className="mt-2 divide-y divide-border">
                {attempts.map((attempt) => (
                  <li key={attempt.attemptId} className="py-2 first:pt-0 last:pb-0">
                    <p dir="auto" className="break-words text-body font-semibold text-foreground">
                      {attempt.partLabel || attempt.part || name}
                    </p>
                    <p dir="auto" className="break-words text-caption text-muted-foreground">
                      {attemptLine(attempt)}
                    </p>
                    {!attempt.counted && (
                      <p className="mt-0.5 text-caption text-muted-foreground">{t("simulation.attempts.notCounted")}</p>
                    )}
                  </li>
                ))}
              </ul>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}
