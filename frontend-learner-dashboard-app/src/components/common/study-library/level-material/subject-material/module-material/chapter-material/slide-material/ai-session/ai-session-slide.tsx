import { useState } from "react";
import { useTranslation } from "react-i18next";
import { useQuery } from "@tanstack/react-query";
import { useNavigate, useRouterState } from "@tanstack/react-router";
import {
  ArrowsClockwise,
  ChalkboardTeacher,
  CheckCircle,
  Clock,
  HourglassMedium,
  Keyboard,
  Microphone,
  Target,
  WarningCircle,
} from "@phosphor-icons/react";
import { cn } from "@/lib/utils";
import { MyButton } from "@/components/design-system/button";
import { LoadErrorState } from "@/components/design-system/states";
import { Badge } from "@/components/ui/badge";
import { Skeleton } from "@/components/ui/skeleton";
import type { Slide } from "@/hooks/study-library/use-slides";
import { preloadAvatarKit } from "@/hooks/useSpatiusAvatar";
import { getAiSessionSlide, type AiSessionMode } from "@/services/tutor-api";
import { useDiscussionContext } from "../discussion/use-discussion";

const asId = (value: unknown): string | undefined =>
  typeof value === "string" && value.trim() !== "" ? value : undefined;

/** Asked inside the tap, so the browser's prompt belongs to it; the lesson page opens its own stream. */
async function micAllowed(): Promise<boolean> {
  try {
    if (!navigator.mediaDevices?.getUserMedia) return false;
    const stream = await navigator.mediaDevices.getUserMedia({ audio: true });
    stream.getTracks().forEach((track) => track.stop());
    return true;
  } catch {
    return false;
  }
}

const MODE_DESCRIPTION_KEY: Record<AiSessionMode, string> = {
  teach: "aiSession.description.teach",
  quiz: "aiSession.description.quiz",
  interview: "aiSession.description.interview",
  roleplay: "aiSession.description.roleplay",
  explain: "aiSession.description.explain",
};

/** How long a session that is still being prepared waits before asking again. */
const PREPARING_REFETCH_MS = 20_000;

function Fact({ icon: Icon, children }: { icon: typeof Clock; children: React.ReactNode }) {
  return (
    <li className="inline-flex items-center gap-1.5 text-body text-muted-foreground">
      <Icon className="size-4 shrink-0" aria-hidden />
      <span>{children}</span>
    </li>
  );
}

/**
 * An AI session the teacher authored (lesson, oral quiz, mock interview, role-play,
 * explain-it-back): what it is, how long, how many attempts, and the learner's best
 * result. The session itself runs in the tutor page, which starts it; this card only
 * opens that page. The teacher's brief is never read here.
 */
export function AiSessionSlide({ slide }: { slide: Slide }) {
  const { t } = useTranslation("studyContent");
  const navigate = useNavigate();
  const { ids, ready } = useDiscussionContext(slide.id);
  const route = useRouterState({
    select: (state) => state.location.search as Record<string, unknown>,
  });
  const packageSessionId = ids.packageSessionId;
  const [busy, setBusy] = useState(false);
  const [micBlocked, setMicBlocked] = useState(false);

  const info = useQuery({
    queryKey: ["ai-session-slide", slide.id, packageSessionId ?? ""],
    queryFn: () => getAiSessionSlide(slide.id, packageSessionId as string),
    enabled: ready && !!packageSessionId,
    // Attempts and scores change in the tutor page: always fresh on return.
    staleTime: 0,
    retry: 1,
    refetchInterval: (query) => (query.state.data?.ready === false ? PREPARING_REFETCH_MS : false),
  });

  const open = (mode: "voice" | "text") =>
    navigate({
      to: "/study-library/courses/course-details/tutor",
      search: {
        courseId: asId(route.courseId) ?? "",
        packageSessionId,
        slideId: slide.id,
        chapterId: ids.chapterId,
        moduleId: ids.moduleId,
        subjectId: ids.subjectId,
        levelId: asId(route.levelId),
        mode,
      } as never,
    });

  const start = async (mode: "voice" | "text") => {
    setMicBlocked(false);
    if (mode === "voice") {
      setBusy(true);
      const ok = await micAllowed();
      if (!ok) {
        setMicBlocked(true);
        setBusy(false);
        return;
      }
      // The animated teacher's SDK downloads while the session is being created.
      if (info.data?.experience === "avatar") void preloadAvatarKit().catch(() => undefined);
    }
    await open(mode);
  };

  if (ready && !packageSessionId) {
    return (
      <div className="flex h-full w-full items-center justify-center p-6">
        <p className="text-body text-muted-foreground">{t("aiSession.unavailable")}</p>
      </div>
    );
  }

  if (info.isError) {
    return (
      <div className="mx-auto w-full max-w-xl p-4 sm:p-6">
        <LoadErrorState title={t("aiSession.loadFailed")} onRetry={info.refetch} compact />
      </div>
    );
  }

  const data = info.data;
  if (!data) {
    return (
      <div className="mx-auto w-full max-w-xl p-4 sm:p-6" aria-busy="true">
        <div className="flex flex-col gap-4 rounded-xl border border-border bg-card p-card-lg">
          <div className="flex items-start gap-3">
            <Skeleton className="size-10 shrink-0 rounded-full" />
            <div className="flex-1 space-y-2">
              <Skeleton className="h-3 w-24" />
              <Skeleton className="h-6 w-3/4" />
              <Skeleton className="h-4 w-full" />
            </div>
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

  const spoken = data.experience === "voice" || data.experience === "avatar";
  const noAttempts = data.attempts_left !== null && data.attempts_left <= 0;
  const hasResult = data.best_score !== null;

  return (
    <div className="mx-auto w-full max-w-xl p-4 sm:p-6">
      <div className="flex flex-col gap-5 rounded-xl border border-border bg-card p-card-lg">
        <div className="flex items-start gap-3">
          <span className="flex size-10 shrink-0 items-center justify-center rounded-full bg-primary-50 text-primary-500">
            <ChalkboardTeacher size={20} weight="duotone" aria-hidden />
          </span>
          <div className="min-w-0 space-y-1">
            <p className="text-caption font-medium uppercase tracking-wide text-muted-foreground">
              {data.mode_label}
            </p>
            <h2 dir="auto" className="break-words text-h3 font-semibold text-foreground">
              {slide.title}
            </h2>
            <p className="text-body text-muted-foreground">
              {t(MODE_DESCRIPTION_KEY[data.mode] ?? MODE_DESCRIPTION_KEY.teach)}
            </p>
          </div>
        </div>

        <ul className="flex flex-wrap gap-x-5 gap-y-2">
          <Fact icon={Clock}>{t("aiSession.minutes", { count: data.max_minutes })}</Fact>
          <Fact icon={ArrowsClockwise}>
            {data.attempts_left === null || data.max_attempts <= 0
              ? t("aiSession.attemptsUnlimited")
              : t("aiSession.attemptsLeft", { left: Math.max(0, data.attempts_left), max: data.max_attempts })}
          </Fact>
          {data.scored && data.pass_mark !== null && (
            <Fact icon={Target}>{t("aiSession.passMark", { mark: data.pass_mark })}</Fact>
          )}
        </ul>

        {hasResult && (
          <div className="flex flex-wrap items-center gap-3 rounded-lg bg-muted p-3">
            <span className="text-body text-foreground">
              {t("aiSession.bestScore")}{" "}
              <span className="font-semibold tabular-nums">{Math.round(data.best_score as number)}%</span>
            </span>
            {data.passed && (
              <Badge variant="outline" className="border-success-200 bg-success-50 text-success-700">
                <CheckCircle className="size-3.5" weight="fill" aria-hidden />
                {t("aiSession.passed")}
              </Badge>
            )}
          </div>
        )}

        {!data.ready ? (
          <p className="flex items-start gap-2 rounded-lg bg-muted p-3 text-body text-muted-foreground" role="status">
            <HourglassMedium className="mt-0.5 size-4 shrink-0" aria-hidden />
            {t("aiSession.preparing")}
          </p>
        ) : (
          <div className="flex flex-col gap-3">
            {micBlocked && (
              <p className="flex items-start gap-2 rounded-lg border border-danger-200 bg-danger-50 p-3 text-body text-danger-700" role="alert">
                <WarningCircle className="mt-0.5 size-4 shrink-0" aria-hidden />
                {t("aiSession.micBlocked")}
              </p>
            )}
            <div className="flex flex-wrap gap-2">
              <MyButton
                type="button"
                buttonType="primary"
                scale="medium"
                disable={noAttempts || busy}
                onClick={() => void start(spoken ? "voice" : "text")}
              >
                {noAttempts ? (
                  t("aiSession.noAttempts")
                ) : (
                  <span className="inline-flex items-center gap-1.5">
                    {spoken && <Microphone className="size-4" aria-hidden />}
                    {t("aiSession.start")}
                  </span>
                )}
              </MyButton>
              {spoken && !noAttempts && (
                <MyButton
                  type="button"
                  buttonType="secondary"
                  scale="medium"
                  disable={busy}
                  className={cn(micBlocked && "border-primary-300")}
                  onClick={() => void start("text")}
                >
                  <span className="inline-flex items-center gap-1.5">
                    <Keyboard className="size-4" aria-hidden />
                    {t("aiSession.typeInstead")}
                  </span>
                </MyButton>
              )}
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
