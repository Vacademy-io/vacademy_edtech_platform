import { useState } from "react";
import { useTranslation } from "react-i18next";
import { useQuery } from "@tanstack/react-query";
import { useNavigate, useRouterState } from "@tanstack/react-router";
import {
  ArrowsClockwise,
  ChalkboardTeacher,
  ChatText,
  CheckCircle,
  Clock,
  Ear,
  Eye,
  HourglassMedium,
  Keyboard,
  ListNumbers,
  Microphone,
  Play,
  SpeakerHigh,
  Target,
  Translate,
  Trophy,
  VideoCamera,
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

const LANGUAGE_NAMES: Record<string, string> = { en: "English", hi: "हिंदी", bn: "বাংলা", kn: "ಕನ್ನಡ", de: "Deutsch" };
const languageName = (code: string): string => LANGUAGE_NAMES[code] ?? code.toUpperCase();

/** How long a session that is still being prepared waits before asking again. */
const PREPARING_REFETCH_MS = 20_000;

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
      <div className="mx-auto w-full max-w-5xl p-4 sm:p-6" aria-busy="true">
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
  const teacher = (data.teacher_name || "").trim();
  const presence = data.animated_teacher ? "animated" : spoken ? "voice" : "text";
  const PresenceIcon = data.animated_teacher ? VideoCamera : spoken ? SpeakerHigh : ChatText;
  const steps = [
    { icon: Ear, text: t(`aiSession.how.listen.${data.mode}`, { defaultValue: t("aiSession.how.listen.teach") }) },
    { icon: spoken ? Microphone : Keyboard, text: t(spoken ? "aiSession.how.speak" : "aiSession.how.type") },
    { icon: Trophy, text: t(data.scored ? "aiSession.how.resultScored" : "aiSession.how.resultPractice") },
  ];

  return (
    <div className="mx-auto w-full max-w-5xl p-4 sm:p-6">
      <div className="grid overflow-hidden rounded-2xl border border-border bg-card lg:grid-cols-5">
        {/* What the session is and how to begin */}
        <div className="flex flex-col gap-6 p-card-lg lg:col-span-3 lg:p-8">
          <div className="space-y-3">
            <Badge variant="outline" className="border-primary-200 bg-primary-50 text-primary-500">
              <ChalkboardTeacher className="size-3.5" weight="fill" aria-hidden />
              {data.mode_label}
            </Badge>
            <h2 dir="auto" className="break-words text-h2 font-semibold text-foreground sm:text-h1">
              {slide.title}
            </h2>
            <p className="text-subtitle text-muted-foreground">
              {t(MODE_DESCRIPTION_KEY[data.mode] ?? MODE_DESCRIPTION_KEY.teach)}
            </p>
          </div>

          <ul className="grid grid-cols-2 gap-3 sm:grid-cols-3">
            <Stat icon={Clock} label={t("aiSession.stat.time")} value={t("aiSession.stat.minutes", { count: data.max_minutes })} />
            <Stat
              icon={ArrowsClockwise}
              label={t("aiSession.stat.attempts")}
              value={
                data.attempts_left === null || data.max_attempts <= 0
                  ? t("aiSession.stat.unlimited")
                  : t("aiSession.stat.left", { left: Math.max(0, data.attempts_left), max: data.max_attempts })
              }
            />
            {data.scored && data.pass_mark !== null ? (
              <Stat icon={Target} label={t("aiSession.stat.passMark")} value={`${data.pass_mark}%`} />
            ) : data.steps ? (
              <Stat icon={ListNumbers} label={t("aiSession.stat.steps")} value={String(data.steps)} />
            ) : null}
          </ul>

          <div>
            <p className="text-caption font-semibold uppercase tracking-wide text-muted-foreground">{t("aiSession.how.heading")}</p>
            <ol className="mt-3 space-y-3">
              {steps.map((step, i) => {
                const Icon = step.icon;
                return (
                  <li key={i} className="flex items-start gap-3 text-body text-foreground">
                    <span className="flex size-8 shrink-0 items-center justify-center rounded-full bg-muted text-muted-foreground">
                      <Icon className="size-4" aria-hidden />
                    </span>
                    <span className="pt-1">{step.text}</span>
                  </li>
                );
              })}
            </ol>
          </div>

          {!data.ready ? (
            <p className="flex items-start gap-2 rounded-lg bg-muted p-3 text-body text-muted-foreground" role="status">
              <HourglassMedium className="mt-0.5 size-4 shrink-0" aria-hidden />
              {t("aiSession.preparing")}
            </p>
          ) : (
            <div className="mt-auto flex flex-col gap-3">
              {micBlocked && (
                <p className="flex items-start gap-2 rounded-lg border border-danger-200 bg-danger-50 p-3 text-body text-danger-700" role="alert">
                  <WarningCircle className="mt-0.5 size-4 shrink-0" aria-hidden />
                  {t("aiSession.micBlocked")}
                </p>
              )}
              <div className="flex flex-wrap items-center gap-3">
                <MyButton
                  type="button"
                  buttonType="primary"
                  scale="large"
                  disable={noAttempts || busy}
                  onClick={() => void start(spoken ? "voice" : "text")}
                >
                  {noAttempts ? (
                    t("aiSession.noAttempts")
                  ) : (
                    <span className="inline-flex items-center gap-2">
                      {spoken ? <Microphone className="size-5" weight="fill" aria-hidden /> : <Play className="size-5" weight="fill" aria-hidden />}
                      {hasResult ? t("aiSession.startAgain") : t("aiSession.start")}
                    </span>
                  )}
                </MyButton>
                {spoken && !noAttempts && (
                  <MyButton
                    type="button"
                    buttonType="secondary"
                    scale="large"
                    disable={busy}
                    className={cn(micBlocked && "border-primary-300")}
                    onClick={() => void start("text")}
                  >
                    <span className="inline-flex items-center gap-2">
                      <Keyboard className="size-5" aria-hidden />
                      {t("aiSession.typeInstead")}
                    </span>
                  </MyButton>
                )}
              </div>
              {spoken && !noAttempts && <p className="text-caption text-muted-foreground">{t("aiSession.micNote")}</p>}
            </div>
          )}
        </div>

        {/* Who you will be talking to, and how you did before */}
        <div className="flex flex-col gap-5 border-t border-border bg-primary-50 p-card-lg lg:col-span-2 lg:border-s lg:border-t-0 lg:p-8">
          <div className="flex items-center gap-4 lg:flex-col lg:items-start">
            <span className="relative flex size-16 shrink-0 items-center justify-center rounded-full bg-card text-h2 font-semibold text-primary-500 shadow-sm ring-4 ring-primary-100 lg:size-24 lg:text-h1" aria-hidden>
              {teacher ? teacher.charAt(0).toUpperCase() : <ChalkboardTeacher className="size-8" weight="duotone" />}
              {data.animated_teacher && (
                <span className="absolute -bottom-1 -end-1 flex size-7 items-center justify-center rounded-full bg-primary-500 text-white ring-2 ring-card">
                  <VideoCamera className="size-4" weight="fill" />
                </span>
              )}
            </span>
            <div className="min-w-0">
              <p className="text-caption font-semibold uppercase tracking-wide text-muted-foreground">{t("aiSession.teacher.label")}</p>
              <p dir="auto" className="break-words text-h3 font-semibold text-foreground">{teacher || t("aiSession.teacher.fallback")}</p>
            </div>
          </div>

          <ul className="space-y-2.5">
            <li className="flex items-center gap-2.5 text-body text-foreground">
              <PresenceIcon className="size-4 shrink-0 text-primary-500" aria-hidden />
              {t(`aiSession.teacher.${presence}`)}
            </li>
            {data.language && (
              <li className="flex items-center gap-2.5 text-body text-foreground">
                <Translate className="size-4 shrink-0 text-primary-500" aria-hidden />
                {t("aiSession.teacher.language", { language: languageName(data.language) })}
              </li>
            )}
            {data.steps ? (
              <li className="flex items-center gap-2.5 text-body text-foreground">
                <ListNumbers className="size-4 shrink-0 text-primary-500" aria-hidden />
                {t(`aiSession.teacher.steps.${data.mode === "quiz" || data.mode === "interview" ? "questions" : data.mode === "roleplay" ? "turns" : "parts"}`, { count: data.steps })}
              </li>
            ) : null}
            {data.camera && (
              <li className="flex items-center gap-2.5 text-body text-foreground">
                <Eye className="size-4 shrink-0 text-primary-500" aria-hidden />
                {t("aiSession.teacher.camera")}
              </li>
            )}
          </ul>

          <div className="mt-auto rounded-xl bg-card p-4">
            {hasResult ? (
              <>
                <p className="text-caption font-semibold uppercase tracking-wide text-muted-foreground">{t("aiSession.result.best")}</p>
                <div className="mt-1 flex flex-wrap items-center gap-3">
                  <span className="text-h1 font-semibold tabular-nums text-foreground">{Math.round(data.best_score as number)}%</span>
                  {data.passed ? (
                    <Badge variant="outline" className="border-success-200 bg-success-50 text-success-700">
                      <CheckCircle className="size-3.5" weight="fill" aria-hidden />
                      {t("aiSession.passed")}
                    </Badge>
                  ) : data.scored && data.pass_mark !== null ? (
                    <span className="text-body text-muted-foreground">{t("aiSession.result.toPass", { mark: data.pass_mark })}</span>
                  ) : null}
                </div>
                <p className="mt-1 text-caption text-muted-foreground">{t("aiSession.result.attemptsUsed", { count: data.attempts_used })}</p>
              </>
            ) : (
              <>
                <p className="text-body font-semibold text-foreground">{t("aiSession.result.noneTitle")}</p>
                <p className="mt-1 text-body text-muted-foreground">
                  {t(data.scored ? "aiSession.result.noneScored" : "aiSession.result.nonePractice")}
                </p>
              </>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}
